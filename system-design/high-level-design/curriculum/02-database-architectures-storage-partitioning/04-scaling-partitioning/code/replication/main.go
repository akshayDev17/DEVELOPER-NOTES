// Replication demos (deterministic, stdlib only):
//
//	Section A — single-leader (master–slave) replication with async lag:
//	  read-your-writes, monotonic reads, and the "read from the leader" fix.
//	Section B — quorum reads/writes (R + W > N) on N = 3 replicas:
//	  why overlapping write/read sets guarantee a read sees the latest write.
//
// There is no randomness and no clock: the timeline is scripted by integer
// "ticks" and follower lag is a fixed number of ticks.
package main

import "fmt"

// entry is the value a replica holds for a key, tagged with the tick it was
// written (so we can tell which version a replica has).
type entry struct {
	tick  int
	value string
}

type replica struct {
	name  string
	store map[string]entry
}

func newReplica(name string) *replica {
	return &replica{name: name, store: map[string]entry{}}
}

func (r *replica) read(key string) (entry, bool) {
	e, ok := r.store[key]
	return e, ok
}

// ---------------------------------------------------------------------------
// Section A — single-leader replication lag
// ---------------------------------------------------------------------------

type logWrite struct {
	tick  int
	key   string
	value string
}

func sectionA() {
	fmt.Println("===================================================================")
	fmt.Println("SECTION A — SINGLE-LEADER (MASTER–SLAVE) REPLICATION WITH ASYNC LAG")
	fmt.Println("===================================================================")
	fmt.Println()
	fmt.Println("Topology: leader + 2 followers. ALL writes go to the leader.")
	fmt.Println("Followers apply the same ops asynchronously, a fixed lag behind:")
	fmt.Println("  follower-f0 lag = 1 tick   (applies writes accepted >= 1 tick ago)")
	fmt.Println("  follower-f1 lag = 2 ticks  (applies writes accepted >= 2 ticks ago)")
	fmt.Println()

	leader := newReplica("leader")
	f0 := newReplica("follower-f0")
	f1 := newReplica("follower-f1")
	const lag0, lag1 = 1, 2

	var log []logWrite // the replication log the followers replay

	apply := func(now int) {
		for _, w := range log {
			if w.tick+lag0 <= now {
				f0.store[w.key] = entry{w.tick, w.value}
			}
			if w.tick+lag1 <= now {
				f1.store[w.key] = entry{w.tick, w.value}
			}
		}
	}

	write := func(now int, key, value string) {
		leader.store[key] = entry{now, value}
		log = append(log, logWrite{now, key, value})
		fmt.Printf("t=%d  WRITE %s=%q            -> leader (followers lag behind)\n", now, key, value)
	}

	read := func(now int, r *replica, key, note string) {
		if e, ok := r.read(key); ok {
			fmt.Printf("t=%d  READ  %s from %-10s -> %q    %s\n", now, key, r.name, e.value, note)
		} else {
			fmt.Printf("t=%d  READ  %s from %-10s -> <missing>  %s\n", now, key, r.name, note)
		}
	}

	// --- deterministic timeline ---
	write(0, "x", "v1")
	read(0, leader, "x", "(read-your-writes OK on the leader)")
	read(0, f0, "x", "(STALE — user's own write is invisible: read-your-writes violation)")
	read(0, f1, "x", "(STALE)")

	fmt.Println()
	fmt.Println("  ... t=1: follower-f0 (lag 1) catches up with x=v1 ...")
	apply(1)
	read(1, f0, "x", "(f0 is now consistent)")

	fmt.Println()
	write(2, "x", "v2")
	read(2, leader, "x", "(read-your-writes OK on the leader)")
	read(2, f0, "x", "(STALE — still v1)")
	read(2, f1, "x", "(STALE — still v1)")

	fmt.Println()
	fmt.Println("  ... t=3: follower-f0 catches up with v2; follower-f1 is still on v1 ...")
	apply(3)
	read(3, f0, "x", "(newest value v2)")
	read(3, f1, "x", "(MONOTONIC-READS VIOLATION — user saw v2 on f0, now v1 on f1)")
	read(3, leader, "x", "(FIX — read from the leader: always the latest)")

	fmt.Println()
	fmt.Println("  ... t=4: follower-f1 finally catches up ...")
	apply(4)
	read(4, f1, "x", "(eventually consistent)")

	fmt.Println()
	fmt.Println("Takeaways:")
	fmt.Println("  - async replication = low write latency, but followers may serve stale reads.")
	fmt.Println("  - the three classic lag problems: read-your-writes, monotonic reads,")
	fmt.Println("    consistent-prefix (causal) reads.")
	fmt.Println("  - fixes: route the user's reads to the leader, wait for catch-up,")
	fmt.Println("    version pinning (read a replica at >= a given version), Lamport clocks /")
	fmt.Println("    version vectors for causal dependencies.")
	fmt.Println()
}

// ---------------------------------------------------------------------------
// Section B — quorum reads/writes (R + W > N)
// ---------------------------------------------------------------------------

func contains(set []int, v int) bool {
	for _, x := range set {
		if x == v {
			return true
		}
	}
	return false
}

func intersect(a, b []int) []int {
	var out []int
	for _, x := range a {
		if contains(b, x) {
			out = append(out, x)
		}
	}
	return out
}

func setStr(set []int) string {
	s := ""
	for i, v := range set {
		if i > 0 {
			s += ","
		}
		s += fmt.Sprintf("r%d", v)
	}
	return "{" + s + "}"
}

func sectionB() {
	fmt.Println("===================================================================")
	fmt.Println("SECTION B — QUORUM READS/WRITES (R + W > N) ON N = 3 REPLICAS")
	fmt.Println("===================================================================")
	fmt.Println()
	fmt.Println("Replicas r0, r1, r2. r1 is DOWN for the whole demo.")
	fmt.Println("A write is applied on the W replicas that ack it; a read consults R")
	fmt.Println("replicas and returns the highest version it sees.")
	fmt.Println("R + W > N forces write set ∩ read set != ∅ on at least one replica,")
	fmt.Println("so every read is guaranteed to see the latest acknowledged write.")
	fmt.Println()

	// applied[r] = highest write version replica r currently holds.
	applied := map[int]int{0: 0, 1: 0, 2: 0}
	latest := 0

	apply := func(version int, to []int) {
		for _, r := range to {
			applied[r] = version
		}
	}

	read := func(consult, writeSet []int, desc string) {
		maxV := 0
		for _, ri := range consult {
			if applied[ri] > maxV {
				maxV = applied[ri]
			}
		}
		overlap := intersect(writeSet, consult)
		status := "sees latest write  OK"
		if maxV != latest {
			status = "MISSES latest write  <-- STALE"
		}
		fmt.Printf("  %-34s R=%d consult %-9s write %-9s ∩ read %-9s = %-9s -> v%d  %s\n",
			desc, len(consult), setStr(consult), setStr(writeSet), setStr(consult), setStr(overlap), maxV, status)
	}

	// --- Scenario 1: W = 2, R = 2 (write needs 2 acks; r1 is down) ---
	fmt.Println("--- Scenario 1: W = 2, R = 2  (write needs 2 acks; r1 is down) ---")
	latest++
	apply(latest, []int{0, 2})
	fmt.Printf("  write #%d applied on %s  (W=2 acked — r1 never acked)\n", latest, setStr([]int{0, 2}))
	read([]int{0, 1}, []int{0, 2}, "read #1 consults the down r1")
	read([]int{1, 2}, []int{0, 2}, "read #2 consults the down r1")
	fmt.Println("  -> every R=2 read set intersects the write set {r0,r2}, so the read")
	fmt.Println("     sees the latest write even though one consulted replica is down.")
	fmt.Println()

	// --- Scenario 2: W = 1, R = 1 (fast but unsafe) ---
	fmt.Println("--- Scenario 2: W = 1, R = 1  (fast, low latency, but unsafe) ---")
	latest++
	apply(latest, []int{0})
	fmt.Printf("  write #%d applied on %s  (W=1 acked)\n", latest, setStr([]int{0}))
	read([]int{1}, []int{0}, "read #1 consults only r1")
	read([]int{1, 2}, []int{0}, "read #2 consults r1,r2")
	read([]int{0, 2}, []int{0}, "read #3 consults r0,r2")
	fmt.Println("  -> when the write touched ONLY r0, reads that do not include r0 have")
	fmt.Println("     write ∩ read = ∅ and return stale data. Only R + W > N guarantees")
	fmt.Println("     the intersection is non-empty.")
	fmt.Println()

	fmt.Println("Summary (N = 3):")
	fmt.Println("  W=2 R=2 (= N/2+1 each): read always sees the latest write; tolerates 1 failure.")
	fmt.Println("  W=1 R=1:               lowest latency, but reads can miss the latest write.")
	fmt.Println("  Tuning W/R trades consistency vs latency; background repair (read repair,")
	fmt.Println("  hinted handoff, anti-entropy / Merkle trees) eventually brings stale")
	fmt.Println("  replicas back in sync.")
}

func main() {
	sectionA()
	sectionB()
}
