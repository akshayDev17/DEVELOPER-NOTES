// Command lbalgorithms demonstrates five load-balancing algorithms over a
// fixed scripted stream of requests: round robin, weighted round robin,
// least connections, IP hash, and consistent hashing.
//
// The first four distribute a stream of 10 requests across three servers
// (A, B, C); every request carries a client IP (IP-hash stickiness), a
// weight class (weighted RR) and a connection hold time (least connections).
//
// Consistent hashing gets its own section: a ring of 3 servers x 4 virtual
// nodes holds 50 cache keys, and we measure how many keys REMAP when a 4th
// server is ADDED and when server C is REMOVED — naive modulo reshuffles
// most keys (cache misses), the ring moves only the affected ones.
//
// Deterministic: FNV-1a (stdlib "hash/fnv") + avalanche finalizer over fixed
// strings; no RNG, so every run prints identical output.
package main

import (
	"fmt"
	"hash/fnv"
	"sort"
)

// server is one backend node. weight is used by weighted round robin;
// the least-connections simulation keeps its own per-server state.
type server struct {
	name   string
	weight int
}

// req is one scripted request. The different algorithms read different
// fields: RR reads nothing, WRR reads weight, least-connections reads hold
// (connection hold time in time units), IP hash reads client.
type req struct {
	id     int
	client string // client IP for IP-hash stickiness
	weight string // weight class: high | mid | low (only illustrative)
	hold   int    // how long the connection stays open (time units)
}

// fnv32 hashes a string with FNV-1a (stdlib "hash/fnv") plus an avalanche
// finalizer. Plain FNV-1a barely mixes inputs differing only in their last
// byte ("key-0" vs "key-1", "A-vnode-0".."-3"), which would cluster vnodes
// and keys into one tiny ring arc; the fmix32-style mix spreads them evenly.
func fnv32(s string) uint32 {
	h := fnv.New32a()
	h.Write([]byte(s))
	v := h.Sum32()
	v ^= v >> 16
	v *= 0x85ebca6b
	v ^= v >> 13
	v *= 0xc2b2ae35
	v ^= v >> 16
	return v
}

func main() {
	// 0) Shared stream. 10.0.0.1 appears thrice (#1,#4,#8) for IP-hash
	//    stickiness; #6's 6-unit hold shows least-connections skew.
	stream := []req{
		{id: 1, client: "10.0.0.1", weight: "high", hold: 3},
		{id: 2, client: "10.0.0.2", weight: "low", hold: 1},
		{id: 3, client: "10.0.0.3", weight: "mid", hold: 5},
		{id: 4, client: "10.0.0.1", weight: "high", hold: 2},
		{id: 5, client: "10.0.0.4", weight: "low", hold: 1},
		{id: 6, client: "10.0.0.2", weight: "low", hold: 6}, // long hold!
		{id: 7, client: "10.0.0.5", weight: "mid", hold: 2},
		{id: 8, client: "10.0.0.1", weight: "high", hold: 1},
		{id: 9, client: "10.0.0.6", weight: "low", hold: 4},
		{id: 10, client: "10.0.0.3", weight: "mid", hold: 2},
	}

	fmt.Println("================================================================")
	fmt.Println("LOAD-BALANCING ALGORITHMS — same 10-request stream, 3 servers A,B,C")
	fmt.Println("================================================================")
	fmt.Println()
	fmt.Println("Request stream (client / weight class / connection hold):")
	for _, r := range stream {
		fmt.Printf("  #%-2d client=%-9s weight=%-4s hold=%d\n", r.id, r.client, r.weight, r.hold)
	}

	// ------------------------------------------------------------------
	// 1) Round robin: A,B,C,A,B,C... no lookahead, no load awareness.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- 1) ROUND ROBIN ---")
	counts := map[string]int{}
	for i, r := range stream {
		s := "ABC"[i%3 : i%3+1] // deterministic A,B,C,A,B,C,...
		counts[s]++
		fmt.Printf("  #%-2d -> %s\n", r.id, s)
	}
	fmt.Printf("  final counts: A=%d B=%d C=%d (equal share, ignores load & client)\n",
		counts["A"], counts["B"], counts["C"])

	// ------------------------------------------------------------------
	// 2) Weighted round robin: weights A=3,B=1,C=1 -> one scheduling cycle
	//    is A,A,A,B,C, so 10 requests give 6/2/2 (60/20/20).
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- 2) WEIGHTED ROUND ROBIN (A=3, B=1, C=1) ---")
	servers := []server{{name: "A", weight: 3}, {name: "B", weight: 1}, {name: "C", weight: 1}}
	// Build the weighted cycle once ([A A A B C]); walking it yields 3:1:1.
	var cycle []string
	for _, s := range servers {
		for w := 0; w < s.weight; w++ {
			cycle = append(cycle, s.name)
		}
	}
	counts = map[string]int{}
	for i, r := range stream {
		pick := cycle[i%len(cycle)]
		counts[pick]++
		fmt.Printf("  #%-2d (weight=%s) -> %s\n", r.id, r.weight, pick)
	}
	pct := func(n int) float64 { return 100.0 * float64(n) / float64(len(stream)) }
	fmt.Printf("  final counts: A=%d (%.0f%%) B=%d (%.0f%%) C=%d (%.0f%%) — matches weights 3:1:1\n",
		counts["A"], pct(counts["A"]), counts["B"], pct(counts["B"]), counts["C"], pct(counts["C"]))

	// ------------------------------------------------------------------
	// 3) Least connections. One request arrives per time unit (t=0..9);
	//    each server tracks the finish times of its in-flight connections,
	//    and anything with finishTime <= t is completed before dispatch.
	//    The next request goes to the server with the fewest ACTIVE
	//    connections (ties -> first in A,B,C order). A long hold occupies
	//    a server for many ticks, so later requests avoid it — the skew.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- 3) LEAST CONNECTIONS (1 request per time unit, hold = busy time) ---")
	active := map[string][]int{} // server -> finish times of in-flight connections

	// complete drops connections whose service time has elapsed by time t.
	complete := func(t int) {
		for s := range active {
			kept := active[s][:0]
			for _, fin := range active[s] {
				if fin > t {
					kept = append(kept, fin)
				}
			}
			active[s] = kept
		}
	}

	// leastServer picks the fewest ACTIVE connections, ties in A,B,C order.
	leastServer := func() string {
		best := ""
		for _, s := range servers {
			if best == "" || len(active[s.name]) < len(active[best]) {
				best = s.name
			}
		}
		return best
	}

	counts = map[string]int{}
	for i, r := range stream {
		t := i // request i arrives at time i
		complete(t)
		// Snapshot the state the decision is based on (BEFORE adding).
		before := fmt.Sprintf("actives A=%d B=%d C=%d", len(active["A"]), len(active["B"]), len(active["C"]))
		pick := leastServer()
		active[pick] = append(active[pick], t+r.hold) // holds the connection until t+hold
		counts[pick]++
		note := ""
		if r.hold >= 5 {
			note = "  <-- long hold: pins this server for many ticks"
		}
		fmt.Printf("  t=%d #%-2d client=%-9s hold=%-2d %s -> %s%s\n",
			t, r.id, r.client, r.hold, before, pick, note)
	}
	fmt.Printf("  final counts: A=%d B=%d C=%d — request #6 (hold=6) parked on its server\n", counts["A"], counts["B"], counts["C"])
	fmt.Println("  from t=5..11, so the four later requests all steered around it.")

	// ------------------------------------------------------------------
	// 4) IP hash: hash(clientIP) % 3. Same client IP -> same bucket, so
	//    sessions/cache stick to one server (deterministic FNV).
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- 4) IP HASH: hash(clientIP) % 3 ---")
	counts = map[string]int{}
	for _, r := range stream {
		h := fnv32(r.client)
		pick := "ABC"[int(h%3) : int(h%3)+1]
		counts[pick]++
		fmt.Printf("  #%-2d client=%-9s fnv=%#010x %%3=%d -> %s\n", r.id, r.client, h, h%3, pick)
	}
	fmt.Printf("  final counts: A=%d B=%d C=%d\n", counts["A"], counts["B"], counts["C"])
	fmt.Println("  Stickiness proof: client 10.0.0.1 (requests #1, #4, #8) hashes to the same")
	fmt.Println("  value every time -> all three land on one server; its session/cache stays warm.")

	// ------------------------------------------------------------------
	// 5) Consistent hashing. A ring of 3 servers x 4 virtual nodes holds
	//    50 keys; compare remapping on ADD (D) and REMOVE (C) vs modulo.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- 5) CONSISTENT HASHING (FNV ring, 4 virtual nodes per server) ---")

	keys := make([]string, 50)
	for i := range keys {
		keys[i] = fmt.Sprintf("key-%d", i)
	}
	baseServers := []string{"A", "B", "C"}

	ring := newRing(baseServers, 4)
	owners := map[string]string{}
	for _, k := range keys {
		owners[k] = ring.owner(k)
	}
	fmt.Printf("  ring: %d vnodes (%d servers x 4), 50 keys placed.\n", len(ring.keys), len(baseServers))
	dist := map[string]int{}
	for _, k := range keys {
		dist[owners[k]]++
	}
	fmt.Printf("  key distribution: A=%d B=%d C=%d (balanced regardless of server count)\n",
		dist["A"], dist["B"], dist["C"])
	fmt.Printf("  ring (clockwise): ")
	for i, h := range ring.keys {
		if i > 0 {
			fmt.Printf(" -> ")
		}
		fmt.Printf("%s@%#08x", ring.vnodes[h], h)
	}
	fmt.Println()

	// --- ADD a 4th server (D) ---
	fmt.Println()
	fmt.Println("  ADD server D (scale-out): how many of the 50 keys remap?")
	modAdd := 0
	for _, k := range keys {
		if fnv32(k)%4 != fnv32(k)%3 { // naive modulo: bucket set changes shape entirely
			modAdd++
		}
	}
	ringD := newRing(append(append([]string{}, baseServers...), "D"), 4)
	consAdd := 0
	for _, k := range keys {
		if ringD.owner(k) != owners[k] {
			consAdd++
		}
	}
	fmt.Printf("    naive modulo   (hash%%3 -> hash%%4): %2d/50 remapped (%.0f%%)  <-- most keys move, cache thrashes\n",
		modAdd, 100.0*float64(modAdd)/50)
	fmt.Printf("    consistent hash (ring + D):           %2d/50 remapped (%.0f%%)  <-- only keys in D's new arcs move\n",
		consAdd, 100.0*float64(consAdd)/50)

	// --- REMOVE server C ---
	fmt.Println()
	fmt.Println("  REMOVE server C (scale-in / node death): how many of the 50 keys remap?")
	modRemove := 0
	for _, k := range keys {
		if fnv32(k)%2 != fnv32(k)%3 {
			modRemove++
		}
	}
	ringNoC := newRing([]string{"A", "B"}, 4)
	consRemove := 0
	for _, k := range keys {
		if ringNoC.owner(k) != owners[k] {
			consRemove++
		}
	}
	fmt.Printf("    naive modulo   (hash%%3 -> hash%%2): %2d/50 remapped (%.0f%%)  <-- ~all keys that weren't already on A/B move\n",
		modRemove, 100.0*float64(modRemove)/50)
	fmt.Printf("    consistent hash (ring - C):           %2d/50 remapped (%.0f%%)  <-- ONLY keys owned by C's vnodes move\n",
		consRemove, 100.0*float64(consRemove)/50)
	fmt.Println("  Consistent hashing keeps A's and B's keys in place; only the removed")
	fmt.Println("  server's share re-homes. Naive modulo reshuffles almost everything.")

	// 6) Summary.
	fmt.Println()
	fmt.Println("=== SUMMARY: five algorithms ===")
	fmt.Println("Round robin:       A=4 B=3 C=3 — perfectly fair turn-taking, zero awareness of load or client.")
	fmt.Println("Weighted RR:       A=6 B=2 C=2 (60/20/20) — proportional to capacity (3:1:1 weights).")
	fmt.Println("Least connections: A=3 B=4 C=3 — #6's 6-unit hold kept its server busy t=5..11, so later requests avoided it.")
	fmt.Println("IP hash:           same client always -> same server (10.0.0.1 -> one box for #1,#4,#8) — session/cache stickiness.")
	fmt.Printf("Consistent hash:   add D remaps %d/%d (%.0f%%) keys vs modulo %d/%d (%.0f%%); remove C remaps %d/%d (%.0f%%) vs modulo %d/%d (%.0f%%) — far fewer cache misses.\n",
		consAdd, 50, 100.0*float64(consAdd)/50, modAdd, 50, 100.0*float64(modAdd)/50,
		consRemove, 50, 100.0*float64(consRemove)/50, modRemove, 50, 100.0*float64(modRemove)/50)
	fmt.Println("Bottom line: RR for uniform cheap nodes, WRR for mixed capacity, least-conn for variable request cost, IP/consistent hash whenever a client or key must stick to a node.")
}

// ------------------------------------------------------------------------
// hashRing: a minimal consistent-hash ring. Virtual nodes spread a server's
// ownership across the ring, so adding/removing one server only perturbs a
// small fraction of the keys (the arcs its vnodes cover).
// ------------------------------------------------------------------------

// hashRing: vnodes maps a hash position to its owning server; keys is the
// sorted position list for binary search.
type hashRing struct {
	vnodes map[uint32]string
	keys   []uint32
}

// newRing places `vnodes` virtual nodes per server at deterministic FNV
// positions ("A-vnode-0", "A-vnode-1", ...).
func newRing(names []string, vnodes int) *hashRing {
	r := &hashRing{vnodes: map[uint32]string{}}
	for _, n := range names {
		for i := 0; i < vnodes; i++ {
			h := fnv32(fmt.Sprintf("%s-vnode-%d", n, i))
			r.vnodes[h] = n
			r.keys = append(r.keys, h)
		}
	}
	sort.Slice(r.keys, func(i, j int) bool { return r.keys[i] < r.keys[j] })
	return r
}

// owner assigns a key to the first vnode at or after its hash, wrapping
// around the end of the ring ("next server clockwise").
func (r *hashRing) owner(key string) string {
	h := fnv32(key)
	idx := sort.Search(len(r.keys), func(i int) bool { return r.keys[i] >= h })
	if idx == len(r.keys) {
		idx = 0 // wrap: past the last vnode, come back to the first
	}
	return r.vnodes[r.keys[idx]]
}
