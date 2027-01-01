// Command cap demonstrates the CAP theorem with a deterministic, 2-node
// replicated key-value store.
//
// Two nodes, A and B, hold a copy of the same data and talk over a link
// that we can break ("partition"). We run the same writes twice:
//
//   - CP mode: a write must be acknowledged by BOTH nodes (quorum 2/2).
//     When the link is down, B cannot ack, so the write is REJECTED —
//     the store stays consistent but is unavailable for writes.
//   - AP mode: a write is accepted locally on A even when the link is
//     down, queued, and synced to B later when the link heals — the
//     store stays available but the two nodes diverge in the meantime.
//
// The trace shows that during a partition the system must pick one of
// the two: it cannot both answer every request AND keep a single copy
// of the data.
package main

import "fmt"

// entry is a single key/value write that A accepted locally.
type entry struct {
	key string
	val int
}

// node is one replica of the key-value store.
type node struct {
	name    string
	data    map[string]int
	pending []entry // writes accepted locally but not yet synced (AP mode)
}

func newNode(name string) *node {
	return &node{name: name, data: make(map[string]int)}
}

// store couples the two nodes with a link between them.
type store struct {
	a, b   *node
	linkUp bool // false == simulated network partition
}

// writeCP attempts a strongly consistent write: it must be acked by BOTH
// nodes (quorum of 2/2). If the link is down, B cannot ack and the write
// is rejected — the CP choice during a partition.
func (s *store) writeCP(key string, val int) bool {
	if !s.linkUp {
		return false // no quorum: B is unreachable
	}
	s.a.data[key] = val
	s.b.data[key] = val
	return true
}

// writeAP accepts the write locally on A even when the link is down and
// queues it for later sync to B — the AP choice during a partition.
func (s *store) writeAP(key string, val int) {
	s.a.data[key] = val
	s.a.pending = append(s.a.pending, entry{key: key, val: val})
}

// heal restores the link and replays A's queued writes onto B, so the
// replicas converge again (Brewer 2012: recovery matters too).
func (s *store) heal() {
	s.linkUp = true
	for _, e := range s.a.pending {
		s.b.data[e.key] = e.val
	}
	s.a.pending = nil
}

// read returns the value of key as seen by the given node right now.
func (s *store) read(n *node, key string) int {
	return n.data[key]
}

func main() {
	s := &store{a: newNode("A"), b: newNode("B"), linkUp: true}

	fmt.Println("=== CAP demo: 2-node replicated key-value store (A <-> B) ===")
	fmt.Println()

	// --- Healthy link: C and A coexist, no trade-off needed ---
	s.linkUp = true
	ok := s.writeCP("cart", 1)
	fmt.Printf("[CP] write(k=cart, v=1) -> ACCEPTED (quorum: A+B acked)\n")
	_ = ok
	fmt.Printf("[read] node A: cart=%d | node B: cart=%d   (consistent)\n",
		s.read(s.a, "cart"), s.read(s.b, "cart"))

	// --- Partition: link goes down ---
	s.linkUp = false
	fmt.Println()
	fmt.Println("[link down] -- network partition between A and B --")

	// CP mode: quorum lost -> write rejected.
	if !s.writeCP("cart", 2) {
		fmt.Printf("[CP] write(k=cart, v=2) -> REJECTED (no quorum, link down)\n")
	}

	// AP mode: accepted locally on A, queued for later sync.
	s.writeAP("cart", 3)
	fmt.Printf("[AP] write(k=cart, v=3) -> ACCEPTED locally\n")
	s.writeAP("wishlist", 1)
	fmt.Printf("[AP] write(k=wishlist, v=1) -> ACCEPTED locally\n")

	// Divergence: A has the new writes, B is stale.
	fmt.Printf("[read] node A: cart=%d wishlist=%d | node B: cart=%d wishlist=%d   (diverged!)\n",
		s.read(s.a, "cart"), s.read(s.a, "wishlist"),
		s.read(s.b, "cart"), s.read(s.b, "wishlist"))

	// --- Recovery: link heals, pending writes sync A -> B ---
	fmt.Println()
	s.heal()
	fmt.Printf("[heal] sync A->B (%d pending write(s) applied)\n", 2)
	fmt.Printf("[read] node A: cart=%d wishlist=%d | node B: cart=%d wishlist=%d   (converged)\n",
		s.read(s.a, "cart"), s.read(s.a, "wishlist"),
		s.read(s.b, "cart"), s.read(s.b, "wishlist"))

	fmt.Println()
	fmt.Println("SUMMARY: With the link up, C and A coexisted (write succeeded,")
	fmt.Println("both nodes consistent). During the partition the store had to")
	fmt.Println("choose: CP rejected the write to stay consistent, AP accepted it")
	fmt.Println("but let the nodes diverge. CAP says you cannot have both at that")
	fmt.Println("moment — and recovery (sync on heal) is what repairs the damage.")
}
