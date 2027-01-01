// Consistent hashing demo — mod-N vs hash ring vs virtual nodes vs jump
// consistent hash. Deterministic: FNV-1a hashing over a fixed 1,000-key set
// (key000..key999), no randomness, no map-iteration in printed output.
//
// Hash-input note: FNV-1a's avalanche is weak when inputs differ only in
// trailing bytes ("key000" vs "key001", "node-0" vs "node-1"), which makes
// naive hashing of such names cluster badly on a ring. Real deployments avoid
// this by hashing names with a full-avalanche hash (MD5/SHA-1 in libketama /
// Cassandra); here we append a long constant suffix to every hashed name so
// the differing bytes sit early and the difference propagates through many
// multiplies — deterministic, stdlib-only, and equivalent in spirit.
package main

import (
	"fmt"
	"hash/fnv"
	"math"
	"sort"
	"strings"
)

// pad is appended to every hashed name: a long constant tail that gives FNV-1a
// full avalanche (see package comment).
const pad = "|abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

func fnv1a(s string) uint64 {
	h := fnv.New64a()
	h.Write([]byte(s))
	return h.Sum64()
}

func keyHash(k string) uint64    { return fnv1a(k + pad) }
func nodePos(name string) uint64 { return fnv1a(name + pad) }

// ---------------------------------------------------------------------------
// hash ring
// ---------------------------------------------------------------------------

type node struct {
	name string
	pos  uint64 // position on the ring (0..2^64-1)
}

func buildRing(names []string) []node {
	ns := make([]node, len(names))
	for i, n := range names {
		ns[i] = node{n, nodePos(n)}
	}
	sort.Slice(ns, func(i, j int) bool { return ns[i].pos < ns[j].pos })
	return ns
}

// owner returns the name of the first node clockwise from keyHash (wraps).
func owner(ns []node, keyHash uint64) string {
	for _, n := range ns {
		if keyHash <= n.pos {
			return n.name
		}
	}
	return ns[0].name
}

// physical strips a vnode suffix: "node-2-v034" -> "node-2".
func physical(vname string) string {
	if i := strings.Index(vname, "-v"); i >= 0 {
		return vname[:i]
	}
	return vname
}

// vnodeRing returns a ring with `vnodes` positions per physical node.
func vnodeRing(names []string, vnodes int) []node {
	var all []string
	for _, n := range names {
		for i := 0; i < vnodes; i++ {
			all = append(all, fmt.Sprintf("%s-v%03d", n, i))
		}
	}
	return buildRing(all)
}

// ---------------------------------------------------------------------------
// jump consistent hash (Lamping & Veach 2014) — memoryless, O(log n) per key
// ---------------------------------------------------------------------------

func jump(key uint64, numBuckets int) int32 {
	var b int64 = -1
	var j int64 = 0
	for j < int64(numBuckets) {
		b = j
		key = key*2862933555777941757 + 1
		j = int64(float64(b+1) * (float64(int64(1)<<31) / float64((key>>33)+1)))
	}
	return int32(b)
}

// ---------------------------------------------------------------------------
// helpers
// ---------------------------------------------------------------------------

func countMoved[T comparable](keys []string, before, after func(string) T) int {
	moved := 0
	for _, k := range keys {
		if before(k) != after(k) {
			moved++
		}
	}
	return moved
}

// balanceStats returns per-physical-node key counts plus max/min ratio and
// stddev over those counts.
func balanceStats(keys []string, ns []node) (counts map[string]int, maxMin float64, stddev float64) {
	counts = map[string]int{}
	for _, k := range keys {
		counts[physical(owner(ns, keyHash(k)))]++
	}
	vals := make([]int, 0, len(counts))
	for _, v := range counts {
		vals = append(vals, v)
	}
	sort.Ints(vals)
	maxMin = float64(vals[len(vals)-1]) / float64(vals[0])
	mean := 0.0
	for _, v := range vals {
		mean += float64(v)
	}
	mean /= float64(len(vals))
	sum := 0.0
	for _, v := range vals {
		d := float64(v) - mean
		sum += d * d
	}
	stddev = math.Sqrt(sum / float64(len(vals)))
	return
}

func printCounts(counts map[string]int, n int) {
	for i := 0; i < n; i++ {
		name := fmt.Sprintf("node-%d", i)
		fmt.Printf("      %s: %d keys\n", name, counts[name])
	}
}

func main() {
	keys := make([]string, 1000)
	for i := range keys {
		keys[i] = fmt.Sprintf("key%03d", i)
	}
	base5 := []string{"node-0", "node-1", "node-2", "node-3", "node-4"}
	base6 := append(append([]string{}, base5...), "node-6a") // the added 6th node

	fmt.Println("===================================================================")
	fmt.Println("CONSISTENT HASHING — mod-N vs ring vs vnodes vs jump (1,000 keys)")
	fmt.Println("===================================================================")
	fmt.Println()

	// ---- (a) mod-N ----
	fmt.Println("(a) MOD-N   hash(key) % N  — 5 nodes, then add a 6th")
	modN := func(k string, n int) int { return int(keyHash(k) % uint64(n)) }
	moved := countMoved(keys, func(k string) int { return modN(k, 5) }, func(k string) int { return modN(k, 6) })
	fmt.Printf("    keys moved by adding a node: %d / 1000 (%.1f%%) — nearly ALL keys\n",
		moved, 100*float64(moved)/1000)
	fmt.Println("    (a random key keeps its node with prob 1/6, so ~5/6 ≈ 833 move)")
	fmt.Println()

	// ---- (b) hash ring ----
	fmt.Println("(b) CONSISTENT HASH RING — nodes + keys hashed onto a circle")
	ring5 := buildRing(base5)
	ring6 := buildRing(base6)
	fmt.Printf("    ring positions (5 nodes): ")
	for i, nd := range ring5 {
		if i > 0 {
			fmt.Print(", ")
		}
		fmt.Printf("%s@%d", nd.name, nd.pos)
	}
	fmt.Println()
	moved = countMoved(keys,
		func(k string) string { return owner(ring5, keyHash(k)) },
		func(k string) string { return owner(ring6, keyHash(k)) })
	fmt.Printf("    adding node-6a moves:      %d / 1000 (%.1f%%) — only keys whose\n", moved, 100*float64(moved)/1000)
	fmt.Println("    hash lands in the new node's arc move (expect ~1/6 ≈ 167)")
	ring4 := buildRing([]string{"node-0", "node-1", "node-3", "node-4"})
	moved = countMoved(keys,
		func(k string) string { return owner(ring5, keyHash(k)) },
		func(k string) string { return owner(ring4, keyHash(k)) })
	fmt.Printf("    removing node-2 moves:      %d / 1000 — only the keys it owned\n", moved)
	fmt.Println("    (~1/5 ≈ 200); all other keys stay put.")
	fmt.Println()

	// ---- (c) vnodes ----
	fmt.Println("(c) VIRTUAL NODES — 5 physical nodes x 100 vnode positions")
	c5, mm5, sd5 := balanceStats(keys, ring5)
	cV, mmV, sdV := balanceStats(keys, vnodeRing(base5, 100))
	fmt.Println("    per-node key balance WITHOUT vnodes (5 ring positions):")
	printCounts(c5, 5)
	fmt.Printf("      max/min ratio = %.2f, stddev = %.1f\n", mm5, sd5)
	fmt.Println("    per-node key balance WITH 100 vnodes (500 ring positions):")
	printCounts(cV, 5)
	fmt.Printf("      max/min ratio = %.2f, stddev = %.1f\n", mmV, sdV)
	fmt.Println("    -> vnodes smooth the distribution (and make rebalancing gradual)")
	vr5 := vnodeRing(base5, 100)
	vr6 := vnodeRing(base6, 100)
	moved = countMoved(keys,
		func(k string) string { return physical(owner(vr5, keyHash(k))) },
		func(k string) string { return physical(owner(vr6, keyHash(k))) })
	fmt.Printf("    vnode ring, add node-6a:   %d / 1000 keys move (~1/6 ≈ 167)\n", moved)
	fmt.Println()

	// ---- (d) jump consistent hash ----
	fmt.Println("(d) JUMP CONSISTENT HASH (Lamping & Veach 2014) — memoryless")
	moved = countMoved(keys,
		func(k string) int32 { return jump(keyHash(k), 5) },
		func(k string) int32 { return jump(keyHash(k), 6) })
	fmt.Printf("    keys moved by adding a node: %d / 1000 (%.1f%%) — minimal redistribution\n",
		moved, 100*float64(moved)/1000)
	fmt.Println("    O(log n) time, O(1) memory: no ring stored; ideal when the key set")
	fmt.Println("    fits in memory (each key is hashed on the fly, no lookup table)")
	fmt.Println()

	// ---- comparison table ----
	mMod := countMoved(keys, func(k string) int { return modN(k, 5) }, func(k string) int { return modN(k, 6) })
	mRing := countMoved(keys,
		func(k string) string { return owner(ring5, keyHash(k)) },
		func(k string) string { return owner(ring6, keyHash(k)) })
	mVnode := countMoved(keys,
		func(k string) string { return physical(owner(vr5, keyHash(k))) },
		func(k string) string { return physical(owner(vr6, keyHash(k))) })
	mJump := countMoved(keys,
		func(k string) int32 { return jump(keyHash(k), 5) },
		func(k string) int32 { return jump(keyHash(k), 6) })
	pct := func(n int) float64 { return 100 * float64(n) / 1000 }

	fmt.Println("COMPARISON — 5 nodes -> 6 nodes (1,000 keys):")
	fmt.Printf("  %-34s %6d  %6.1f%%   %s\n", "mod-N (hash % N)", mMod, pct(mMod), "nearly ALL keys move (N-1)/N")
	fmt.Printf("  %-34s %6d  %6.1f%%   %s\n", "consistent-hash ring", mRing, pct(mRing), "only keys in the new node's arc")
	fmt.Printf("  %-34s %6d  %6.1f%%   %s\n", "ring + 100 vnodes/node", mVnode, pct(mVnode), "same ~1/6 + smooth balance")
	fmt.Printf("  %-34s %6d  %6.1f%%   %s\n", "jump consistent hash", mJump, pct(mJump), "minimal redistribution, O(1) memory")
}
