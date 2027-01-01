// Command websockets-vs-polling simulates delivering a scripted stream of live
// events (a chat + live-score feed) under four real-time paradigms:
//
//  1. Short polling — client asks "anything new?" every 5 time units; each
//     poll is modelled as a brand-new connection (the worst case: persistent
//     connections can be reused, RFC 6202 section 2.2), so latency can reach
//     one interval.
//  2. Long polling — client sends ONE request, the server holds it open and
//     answers when an event arrives (or after a 30-unit timeout); the client
//     immediately re-requests. Zero latency in this model (no network delay,
//     no re-request gap), one held connection.
//  3. SSE (Server-Sent Events) — one long-lived connection; the server pushes
//     each event the instant it happens. One-way only (server -> client).
//  4. WebSocket — one long-lived, full-duplex connection; the server pushes
//     events AND the client can push back on the same connection — the
//     reverse direction only WebSocket (of these four) supports.
//
// Everything runs on a simulated integer clock over scripted event times, so
// the output is 100% deterministic: no randomness, no real network, stdlib
// only. Each paradigm reports, per event, the delivery latency (event time ->
// client-receives time) plus the connection count the server maintained.
package main

import "fmt"

// sampleStep is how often the open-connection count is sampled for the
// per-paradigm "connection count over time" timeline.
const sampleStep = 5

// event is one scripted live event: it occurs at simulated time `at`.
type event struct {
	at   int    // simulated clock time the event happens server-side
	text string // human-readable payload ("GOAL! ..." / "CHAT alice: ...")
}

// script is the fixed event stream every paradigm must deliver.
var script = []event{
	{at: 2, text: "GOAL! Team A scores (1-0)"},
	{at: 7, text: "GOAL! Team B scores (1-1)"},
	{at: 11, text: "CHAT alice: what a save!"},
	{at: 14, text: "GOAL! Team A scores (2-1)"},
	{at: 23, text: "CHAT bob: incredible finish"},
	{at: 27, text: "FINAL WHISTLE (2-1)"},
}

// delivery records when the client actually received one event.
type delivery struct {
	eventIdx int // index into script
	at       int // simulated time the client received it
	latency  int // at - script[eventIdx].at
}

// simResult collects everything one paradigm run produced so main can render
// a uniform per-paradigm table and the final comparison.
type simResult struct {
	name          string
	direction     string // what the paradigm supports on the wire
	deliveries    []delivery
	notes         []string // paradigm-specific observations (timeouts, reverse push...)
	connsOpened   int      // total connections the server had to accept
	maxConcurrent int      // most connections open at any instant
	timeline      []int    // open connections sampled every sampleStep units
}

// --- paradigm 1: short polling ---------------------------------------------
// Client polls every pollEvery units; each poll is a fresh connection. The
// server answers instantly with whatever events happened since the last poll.
func simulateShortPolling(events []event, pollEvery, endT int) simResult {
	r := simResult{name: "Short polling", direction: "client pulls; modelled as one new connection per poll"}
	delivered := make([]bool, len(events))
	emptyPolls := 0

	// Walk the clock in poll intervals.
	for t := 0; t <= endT; t += pollEvery {
		r.connsOpened++ // modelled worst case: connect -> GET -> disconnect
		r.maxConcurrent = 1
		found := 0
		for i := range events {
			if !delivered[i] && events[i].at <= t {
				delivered[i] = true
				found++
				r.deliveries = append(r.deliveries, delivery{eventIdx: i, at: t, latency: t - events[i].at})
			}
		}
		if found == 0 {
			emptyPolls++
		}
	}

	// Timeline: a connection exists only during each instantaneous poll, which
	// fires exactly at the sample instants t=0,5,10,...; between polls the
	// connection is already closed (count 0) — bursts, not one stable link.
	for t := 0; t <= endT; t += sampleStep {
		r.timeline = append(r.timeline, 1)
	}
	r.notes = append(r.notes,
		fmt.Sprintf("%d of %d polls returned zero new events (fixed-interval polling wastes requests)", emptyPolls, r.connsOpened),
		"timeline samples land on poll instants (count=1); between polls the",
		"connection is closed (count=0): the model's worst case, no reuse.",
	)
	return r
}

// --- paradigm 2: long polling ----------------------------------------------
// The client sends one request and the server holds it open. It answers with
// the next event the moment it arrives, or with an empty body after the
// timeout; the client then immediately sends a fresh request.
func simulateLongPolling(events []event, timeout int) simResult {
	r := simResult{name: "Long polling", direction: "client holds ONE request; server replies on event or timeout"}
	reqAt := 0 // when the client's currently held request was issued
	next := 0  // index of the next undelivered event

	for {
		if next >= len(events) {
			// No events left: the final held request can only end via timeout.
			r.connsOpened++
			r.maxConcurrent = 1
			r.timeline = append(r.timeline, 1)
			r.notes = append(r.notes, fmt.Sprintf(
				"final request held from t=%d hits the %d-unit timeout at t=%d (no event -> empty response, client retries)",
				reqAt, timeout, reqAt+timeout))
			break
		}
		e := events[next]
		if e.at <= reqAt+timeout {
			// The server holds the connection from reqAt until the event
			// arrives; the response carries it immediately -> zero latency.
			r.connsOpened++ // one held connection per request cycle
			r.maxConcurrent = 1
			r.timeline = append(r.timeline, 1)
			r.deliveries = append(r.deliveries, delivery{eventIdx: next, at: e.at, latency: 0})
			reqAt = e.at // client re-requests right away
			next++
		} else {
			// Timeout path: no event within the hold window. Not triggered by
			// this script (events are dense), shown for completeness.
			r.connsOpened++
			r.maxConcurrent = 1
			r.timeline = append(r.timeline, 1)
			reqAt += timeout
		}
	}
	return r
}

// --- paradigm 3: SSE --------------------------------------------------------
// One long-lived HTTP connection (text/event-stream); the server pushes each
// event the instant it occurs. Zero latency by construction, one connection.
func simulateSSE(events []event, endT int) simResult {
	r := simResult{name: "SSE", direction: "server pushes (one-way, over one long-lived HTTP connection)"}
	r.connsOpened = 1
	r.maxConcurrent = 1
	for i, e := range events {
		r.deliveries = append(r.deliveries, delivery{eventIdx: i, at: e.at, latency: 0})
	}
	// The single connection is open from t=0 to the end of the session.
	for t := 0; t <= endT; t += sampleStep {
		r.timeline = append(r.timeline, 1)
	}
	r.notes = append(r.notes,
		"SSE is plain HTTP (text/event-stream), no upgrade handshake; browsers",
		"auto-reconnect, but proxies may time out idle streams and it is strictly",
		"one-way: the client can only receive, never push back on this channel.",
	)
	return r
}

// --- paradigm 4: WebSocket --------------------------------------------------
// One long-lived, full-duplex connection. The server pushes events AND the
// client can push messages the other way on the same connection — of these
// four only WebSocket supports that, demonstrated at t=9 with a client chat
// message.
func simulateWebSocket(events []event, endT int) simResult {
	r := simResult{name: "WebSocket", direction: "full-duplex (client <-> server), one long-lived connection"}
	r.connsOpened = 1
	r.maxConcurrent = 1
	for i, e := range events {
		r.deliveries = append(r.deliveries, delivery{eventIdx: i, at: e.at, latency: 0})
	}
	for t := 0; t <= endT; t += sampleStep {
		r.timeline = append(r.timeline, 1)
	}
	r.notes = append(r.notes,
		`t=9 client->server: "CHAT alice: nice save!" (received instantly)`,
		"of these four, only WebSocket sends client->server on its connection.",
	)
	return r
}

// printSection renders one paradigm's event-delivery table, notes and the
// connection-count timeline.
func printSection(r simResult, events []event) {
	fmt.Printf("--- %s ---\n", r.name)
	fmt.Printf("direction: %s\n", r.direction)
	for _, d := range r.deliveries {
		e := events[d.eventIdx]
		fmt.Printf("  event #%d (t=%-2d %-28s) delivered at t=%-2d  latency %d\n",
			d.eventIdx, e.at, e.text, d.at, d.latency)
	}
	for _, n := range r.notes {
		fmt.Printf("  note: %s\n", n)
	}
	fmt.Printf("connections: opened=%d max-concurrent=%d  | open-conn timeline (every %d units): %v\n\n",
		r.connsOpened, r.maxConcurrent, sampleStep, r.timeline)
}

// printComparison renders the side-by-side table: avg latency, connections
// consumed and supported direction for each paradigm.
func printComparison(results []simResult) {
	fmt.Println("============================= Comparison =============================")
	fmt.Printf("%-16s | %12s | %12s | %s\n", "Paradigm", "avg latency", "conns opened", "direction")
	fmt.Println("-----------------|--------------|--------------|-------------------------------------------")
	for _, r := range results {
		avg := 0.0
		for _, d := range r.deliveries {
			avg += float64(d.latency)
		}
		avg /= float64(len(r.deliveries))
		fmt.Printf("%-16s | %9.2f u  | %12d | %s\n", r.name, avg, r.connsOpened, r.direction)
	}
}

func main() {
	const (
		pollEvery   = 5  // short-polling interval
		holdTimeout = 30 // long-polling server hold timeout
		endT        = 35 // clock horizon for the always-connected paradigms
	)

	fmt.Println("Scripted live event stream (server-side times):")
	for i, e := range script {
		fmt.Printf("  #%d t=%-2d %s\n", i, e.at, e.text)
	}
	fmt.Println()

	// Run all four paradigms over the SAME scripted stream.
	short := simulateShortPolling(script, pollEvery, endT)
	long := simulateLongPolling(script, holdTimeout)
	sse := simulateSSE(script, endT)
	ws := simulateWebSocket(script, endT)

	printSection(short, script)
	printSection(long, script)
	printSection(sse, script)
	printSection(ws, script)

	printComparison([]simResult{short, long, sse, ws})

	fmt.Println()
	fmt.Println("== Summary ==")
	fmt.Println("Latency: short polling pays up to one poll interval (2.67 u avg here);")
	fmt.Println("long polling, SSE and WebSocket show 0 u in this model (no network delay,")
	fmt.Println("instant re-request; real long polling pays 1 to 3 network transits).")
	fmt.Println("Connections: short polling is modelled as one TCP+HTTP cycle per poll (8")
	fmt.Println("here, 3 empty); long polling holds one request per client; SSE and")
	fmt.Println("WebSocket use a single long-lived connection per client.")
	fmt.Println("Complexity / direction: short polling is the simplest to build (any HTTP")
	fmt.Println("server); long polling adds server-side hold + timeout logic; SSE adds a")
	fmt.Println("push channel but stays one-way; WebSocket adds full duplex and a binary")
	fmt.Println("frame protocol but needs real server support (e.g. proxy config).")
	fmt.Println("When to use: short polling for coarse, rare checks; long polling for")
	fmt.Println("near-real-time without persistent connections; SSE for one-way server")
	fmt.Println("feeds (tickers, notifications); WebSocket for chat, gaming, and anything")
	fmt.Println("needing client->server push.")
}
