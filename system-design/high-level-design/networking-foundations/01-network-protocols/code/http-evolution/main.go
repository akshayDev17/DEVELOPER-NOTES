// Command http-evolution simulates delivering the SAME six HTTP requests over
// one connection under three protocol models, to illustrate why HTTP evolved:
//
//   - HTTP/1.1 — requests are SERIAL on a keep-alive connection. Total time is
//     the sum of all request times; one slow request delays everything behind
//     it (application-level head-of-line blocking).
//   - HTTP/2   — requests run CONCURRENTLY as multiplexed streams (binary
//     framing + HPACK header compression) over ONE TCP connection. But a
//     transport-level packet loss still stalls the whole TCP pipe, so the slow
//     request delays the others (transport-level HOL). Total ≈ slowest request.
//   - HTTP/3   — QUIC runs INDEPENDENT streams over UDP; a loss on one stream
//     does not block the others, so the slow request only delays itself
//     (no transport HOL). Total ≈ slowest request, but everyone else finishes
//     at their own speed.
//
// Request 2 is SLOW (5 time units) because a transport packet carrying it is
// lost and must be retransmitted. Everything is deterministic, stdlib only,
// no real I/O: 1 time unit = 1 abstract tick (nothing actually sleeps).
package main

import "fmt"

// Request timing model shared by all three protocol runs.
const (
	nReq     = 6 // the same 6 requests in every run
	normal   = 1 // time a normal request needs
	slowIdx  = 2 // the request that hits a transport loss
	slowTime = 5 // its total time: 1 normal + 4 extra (lost packet + retransmit)
)

// requestDur returns the service time of request i. Request slowIdx is slow
// because one of its packets is lost at the transport layer and retransmitted;
// the other five requests are quick.
func requestDur(i int) int {
	if i == slowIdx {
		return slowTime
	}
	return normal
}

// req is one request's timeline: when it started, when it finished, and how
// long it needed.
type req struct {
	id     int
	start  int
	finish int
	dur    int
}

// render prints a completion timeline for one protocol and computes the
// wall-clock total plus the mean completion time (when requests actually
// finished, on average — the lower the better).
func render(name string, reqs []req) {
	fmt.Printf("%s — completion timeline (time units):\n", name)
	total, sum := 0, 0
	for _, r := range reqs {
		tag := ""
		if r.id == slowIdx {
			tag = "  <-- SLOW: lost packet + retransmission"
		}
		fmt.Printf("  req %d: start t=%-2d  finish t=%-2d  (%d unit%s)%s\n",
			r.id, r.start, r.finish, r.dur, plural(r.dur), tag)
		if r.finish > total {
			total = r.finish
		}
		sum += r.finish
	}
	fmt.Printf("  total wall-clock time = %d units; mean completion time = %.2f units\n",
		total, float64(sum)/float64(nReq))
}

// plural returns "s" unless n == 1 (tiny helper for tidy output).
func plural(n int) string {
	if n == 1 {
		return ""
	}
	return "s"
}

// ---------------------------------------------------------------------------
// HTTP/1.1: one request at a time on a keep-alive connection.
// ---------------------------------------------------------------------------

func runHTTP11() {
	fmt.Println("=== HTTP/1.1: serial requests on one keep-alive connection ===")
	fmt.Println("// keep-alive reuses the TCP connection BETWEEN requests, but the")
	fmt.Println("// protocol is strictly one-request-at-a-time: request i+1 cannot")
	fmt.Println("// even be SENT until request i's full response has been received.")
	var reqs []req
	now := 0
	for i := 0; i < nReq; i++ {
		d := requestDur(i)
		reqs = append(reqs, req{id: i, start: now, finish: now + d, dur: d})
		now += d
	}
	render("HTTP/1.1", reqs)
	fmt.Printf("  total = sum of all request times = %d units (1+1+5+1+1+1)\n", now)
	fmt.Println("  verdict: APPLICATION-level HOL blocking — while req 2 is slow, the")
	fmt.Println("           connection sits idle and reqs 3, 4, 5 each wait an extra")
	fmt.Println("           4 units behind it. Reqs delayed by ANOTHER request's loss: 3.")
}

// ---------------------------------------------------------------------------
// HTTP/2: multiplexed streams, but ONE shared TCP connection underneath.
// ---------------------------------------------------------------------------

func runHTTP2() {
	fmt.Println("=== HTTP/2: multiplexed streams over ONE TCP connection ===")
	fmt.Println("// Binary framing + HPACK header compression + a single TCP")
	fmt.Println("// connection. All 6 requests start at t=0 as concurrent streams,")
	fmt.Println("// but every stream shares the same TCP pipe (and its reliability).")
	// Transport story: at t=1 a packet belonging to stream 2 is lost. TCP
	// retransmits it, but the loss FREEZES the entire connection until the
	// retransmission lands at t=5. Streams 0 and 1 delivered their last bytes
	// at t=1 and escape; streams 2-5 are still active when the freeze hits, so
	// they are all blocked until t=5 — transport-level HOL blocking.
	escaped := map[int]bool{0: true, 1: true} // finished before the freeze
	var reqs []req
	for i := 0; i < nReq; i++ {
		finish := slowTime // default: frozen until the retransmission lands at t=5
		switch {
		case i == slowIdx:
			// its own loss + retransmission defines the freeze window
		case escaped[i]:
			finish = normal // done at t=1 before the freeze
		}
		reqs = append(reqs, req{id: i, start: 0, finish: finish, dur: requestDur(i)})
	}
	render("HTTP/2", reqs)
	fmt.Println("  total = 5 units ≈ slowest request (vs 10 for HTTP/1.1): concurrency helps")
	fmt.Println("  verdict: TRANSPORT-level HOL blocking — stream 2's packet loss freezes the")
	fmt.Println("           shared TCP connection, so reqs 3, 4, 5 finish at t=5 instead of t=1.")
	fmt.Println("           Reqs delayed by ANOTHER request's loss: 3 (reqs 3, 4, 5).")
}

// ---------------------------------------------------------------------------
// HTTP/3: QUIC over UDP — every stream is independent.
// ---------------------------------------------------------------------------

func runHTTP3() {
	fmt.Println("=== HTTP/3: QUIC over UDP — independent streams ===")
	fmt.Println("// QUIC gives EACH stream its own reliability and ordering inside one")
	fmt.Println("// connection over UDP. A lost packet on stream 2 is retransmitted on")
	fmt.Println("// stream 2 only — the other streams never see it, so there is no")
	fmt.Println("// transport-level HOL blocking at all.")
	var reqs []req
	for i := 0; i < nReq; i++ {
		d := requestDur(i)
		reqs = append(reqs, req{id: i, start: 0, finish: d, dur: d}) // each stream runs alone
	}
	render("HTTP/3", reqs)
	fmt.Println("  total = 5 units (same wall-clock as HTTP/2, but look at the shape:")
	fmt.Println("           5 of 6 requests finish at t=1 — only the slow one is slow)")
	fmt.Println("  verdict: NO transport HOL — stream 2's loss delays stream 2 only.")
	fmt.Println("           Reqs delayed by ANOTHER request's loss: 0.")
}

// ---------------------------------------------------------------------------
// The evolution summary.
// ---------------------------------------------------------------------------

func main() {
	fmt.Println("Simulating the SAME 6 requests (req 2 is SLOW: 5 units = 1 lost packet +")
	fmt.Println("retransmission at the transport layer) under three protocol models on one connection.")
	fmt.Println()
	runHTTP11()
	fmt.Println()
	runHTTP2()
	fmt.Println()
	runHTTP3()
	summary()
}

// summary ties the three runs into the exam-ready evolution story.
func summary() {
	fmt.Println()
	fmt.Println("=== EVOLUTION SUMMARY (same 6 requests, one slow) ===")
	fmt.Println("  HTTP/1.1  keep-alive reuse, strictly serial requests")
	fmt.Println("            → total 10u; slow req delays all later reqs (application HOL)")
	fmt.Println("  HTTP/2    multiplexed streams + binary framing + HPACK header compression")
	fmt.Println("            on ONE TCP connection → total 5u; transport loss stalls the")
	fmt.Println("            whole pipe (transport HOL), but far better than 1.1")
	fmt.Println("  HTTP/3    QUIC: independent streams over UDP, each with its own")
	fmt.Println("            reliability → total 5u; NO transport HOL (only the slow")
	fmt.Println("            request is slow: 5 of 6 finish at t=1)")
	fmt.Println()
	fmt.Println("FINAL SUMMARY: HTTP/1.1 serializes requests (HOL at the application layer);")
	fmt.Println("HTTP/2 multiplexes them but inherits TCP's HOL when a packet is lost; HTTP/3")
	fmt.Println("uses QUIC streams over UDP so one slow/lost stream never blocks the others —")
	fmt.Println("each evolution step removes one layer of head-of-line blocking.")
}
