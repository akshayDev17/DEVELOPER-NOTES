// Command healthdraining simulates a load balancer in front of three
// servers (A, B, C) and shows the two operational features every real
// LB needs: HEALTH CHECKS and GRACEFUL DRAINING.
//
// Health checks:
//
//	Every 3 time units the LB probes each server with a /healthz-style
//	check (here: a pure function of time — the "ground truth"). Server B
//	is scripted to FAIL at t=10 and RECOVER at t=25, but the LB only
//	learns this on its next probe: B leaves rotation at t=12 and is
//	re-admitted at t=27. While B is out, its requests are absorbed by
//	A and C (round robin over the HEALTHY pool only) — a dead node
//	never receives new traffic once its failure is discovered.
//
// Graceful draining:
//
//	At t=30 server A is taken out for a deploy / scale-in. The LB marks
//	it DRAINING: no NEW requests are dispatched to it, but the requests
//	already in flight on A are allowed to run to completion (each request
//	occupies its server for a fixed service time). Only when A's
//	in-flight count reaches 0 is A marked REMOVED. Cutting A immediately
//	would have killed those in-flight responses.
//
// Deterministic: one request arrives per time unit (t=1..40), every
// request has a 4-unit service time, and failure/recovery/deploy times
// are fixed constants — every run prints identical output.
package main

import "fmt"

// svcTime is how long every request occupies its server (in time units).
// With a 4-unit service time, a request dispatched at t finishes at t+4,
// which keeps a couple of requests in flight per server at any moment.
const svcTime = 4

func main() {
	servers := []string{"A", "B", "C"}

	// status is the LB's current view of each server.
	//   ok       -> in rotation
	//   FAIL     -> failed /healthz, out of rotation
	//   DRAINING -> operator taking it out: no new requests, drain in-flight
	//   REMOVED  -> in-flight drained to 0, fully out
	status := map[string]string{"A": "ok", "B": "ok", "C": "ok"}

	// finish tracks, per server, the finish times of its in-flight
	// requests; len(finish[s]) is the live in-flight count.
	finish := map[string][]int{}

	// rr is the round-robin cursor over the currently-healthy pool.
	rr := 0

	// reqID numbers the request stream 1..40 (one request per tick).
	reqID := 0

	// served counts how many requests each server received.
	served := map[string]int{}

	// health is the "ground truth" a /healthz probe would return:
	// server B fails at t=10 and recovers at t=25; A and C never fail.
	health := func(name string, t int) bool {
		if name == "B" {
			return t < 10 || t >= 25
		}
		return true
	}

	fmt.Println("================================================================")
	fmt.Println("HEALTH CHECKS + GRACEFUL DRAINING — LB in front of servers A, B, C")
	fmt.Println("================================================================")
	fmt.Println("Model: 1 request/tick (t=1..40), service time 4 ticks/request.")
	fmt.Println("       /healthz probe every 3 ticks. B fails at t=10, recovers")
	fmt.Println("       at t=25 (LB discovers on next probe). A is deployed out")
	fmt.Println("       (drained) starting t=30.")
	fmt.Println()

	// ------------------------------------------------------------------
	// The main tick loop. Order per tick matters and is: check -> complete
	// -> (operator action) -> dispatch.
	// ------------------------------------------------------------------
	for t := 1; t <= 40; t++ {
		// (a) HEALTH CHECKS: probe every server every 3 time units.
		//     DRAINING/REMOVED is an operator state, not a probe result,
		//     so probes never overwrite it.
		if t%3 == 0 {
			changed := ""
			for _, s := range servers {
				if status[s] == "DRAINING" || status[s] == "REMOVED" {
					continue
				}
				next := "ok"
				if !health(s, t) {
					next = "FAIL"
				}
				if next != status[s] {
					changed += fmt.Sprintf("  [%s %s->%s]", s, status[s], next)
					status[s] = next
				}
			}
			fmt.Printf("t=%-2d CHECK: A=%-4s B=%-4s C=%-4s%s\n", t, status["A"], status["B"], status["C"], changed)
			if t == 12 {
				fmt.Println("         -> B actually failed at t=10, but the LB only learns now (discovery lag):")
				fmt.Println("            request #11 was already routed into the failing node. Real LBs absorb")
				fmt.Println("            this window with retries / 5xx handling.")
			}
			if t == 27 {
				fmt.Println("         -> B recovered at t=25; as of this check it is back in rotation.")
			}
		}

		// (b) COMPLETE: requests whose service time elapsed leave their
		//     server now (in-flight count drops).
		for _, s := range servers {
			kept := finish[s][:0]
			for _, f := range finish[s] {
				if f > t {
					kept = append(kept, f)
				}
			}
			finish[s] = kept
		}

		// (c) OPERATOR ACTION: deploy / scale-in of A at t=30. The LB
		//     marks A DRAINING BEFORE dispatch so no new request lands
		//     on it, but in-flight requests are left to finish.
		if t == 30 {
			status["A"] = "DRAINING"
			fmt.Printf("\nt=%-2d >>> DEPLOY/SCALE-IN: A marked DRAINING (no new requests; %d in-flight request(s) %v allowed to finish)\n",
				t, len(finish["A"]), finish["A"])
		}

		// (d) DISPATCH: round robin over the HEALTHY pool only. FAIL,
		//     DRAINING and REMOVED servers are simply not in the pool.
		pool := []string{}
		for _, s := range servers {
			if status[s] == "ok" {
				pool = append(pool, s)
			}
		}
		reqID++
		pick := pool[rr%len(pool)]
		rr++
		finish[pick] = append(finish[pick], t+svcTime)
		served[pick]++

		// Annotate the line with any server that was skipped this tick.
		skipped := ""
		for _, s := range servers {
			if s != pick && status[s] != "ok" {
				skipped += fmt.Sprintf("  [%s %s — skipped]", s, status[s])
			}
		}
		fmt.Printf("t=%-2d #%-2d -> %s   (in-flight A=%d B=%d C=%d)%s\n",
			t, reqID, pick, len(finish["A"]), len(finish["B"]), len(finish["C"]), skipped)

		// (e) DRAIN TRACE for A: report progress, and the moment the
		//     in-flight count hits 0, flip A to REMOVED.
		if status["A"] == "DRAINING" {
			if len(finish["A"]) == 0 {
				status["A"] = "REMOVED"
				fmt.Printf("         >>> A drained to 0 in-flight -> REMOVED from rotation\n")
			} else {
				fmt.Printf("         (A still DRAINING: %d in-flight, finishes at %v — held until they complete)\n",
					len(finish["A"]), finish["A"])
			}
		}
	}

	// ------------------------------------------------------------------
	// Final routing counts + summary.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("=== ROUTING COUNTS ===")
	fmt.Printf("A: %d requests (then drained out at t=30)\n", served["A"])
	fmt.Printf("B: %d requests (0 received while FAIL, t=12..26)\n", served["B"])
	fmt.Printf("C: %d requests (absorbed B's share during the outage)\n", served["C"])
	fmt.Println()
	fmt.Println("=== SUMMARY ===")
	fmt.Println("Health checks: B failed at t=10 (discovered t=12) -> requests t=12..26")
	fmt.Println("               skipped B and went to A/C; B recovered t=25 (re-admitted t=27).")
	fmt.Println("               A failed/dead node never receives new traffic once discovered.")
	fmt.Println("Graceful draining: A marked DRAINING at t=30 -> no new requests, but the 1")
	fmt.Println("               in-flight request was allowed to finish (t=32) before A was")
	fmt.Println("               marked REMOVED — killing A immediately would have dropped it.")
	fmt.Println("Bottom line: health checks keep traffic away from dead nodes; draining keeps traffic away from departing nodes without killing in-flight work.")
}
