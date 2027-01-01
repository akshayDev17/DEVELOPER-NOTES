// Command kv is a minimal Redis-like in-memory key-value store.
//
// It demonstrates the two ideas that define the key-value database family:
//
//  1. O(1) point lookups. A hash map answers Get/Set by hashing the key and
//     probing one bucket: the cost is constant no matter how many keys are
//     stored (10 keys or 10 million keys, same work per operation). That is
//     why KV stores win at "give me exactly this one thing by its exact key"
//     workloads — and lose at everything else (no JOINs, no range scans by
//     default, no queries inside the value).
//
//  2. LRU eviction built from a hash map + doubly-linked list. This is the
//     classic Phase-1 caching pitfall tie-in: an unbounded cache grows until
//     it thrashes the OS page cache / garbage collector, and a naive
//     "evict something random" policy can evict the hottest keys. LRU keeps
//     every key in an ordered list (most-recently-used at the head,
//     least-recently-used at the tail) plus a hash map from key -> list node,
//     so promote-on-access, remove, and evict-the-tail are all O(1).
//
// The demo seeds 12 session keys into a store with capacity 10, forces
// evictions, touches two keys to promote their recency, and shows the
// touched ("hot") keys survive while untouched ones are evicted first. It
// then runs a 100k-iteration point-lookup loop and prints why "give me all
// users in city X" is impossible without a full scan.
package main

import (
	"fmt"
	"sort"
)

// lruNode is one node in the doubly-linked LRU list. It stores the key only;
// the value lives in the data map, so the two structures stay in sync by key.
type lruNode struct {
	key        string
	prev, next *lruNode
}

// KVStore is a bounded-capacity key-value store with LRU eviction.
type KVStore struct {
	data     map[string]string   // the actual store: O(1) point lookup by key
	index    map[string]*lruNode // key -> LRU list node: O(1) promote / remove
	head     *lruNode            // most recently used
	tail     *lruNode            // least recently used (the eviction candidate)
	capacity int
	evicted  []string // eviction order, recorded for the demo output
}

// NewKVStore creates a store that holds at most capacity keys.
func NewKVStore(capacity int) *KVStore {
	return &KVStore{
		data:     make(map[string]string),
		index:    make(map[string]*lruNode),
		capacity: capacity,
	}
}

// removeNode unlinks n from the doubly-linked list. O(1).
func (s *KVStore) removeNode(n *lruNode) {
	if n.prev != nil {
		n.prev.next = n.next
	} else {
		s.head = n.next
	}
	if n.next != nil {
		n.next.prev = n.prev
	} else {
		s.tail = n.prev
	}
	n.prev, n.next = nil, nil
}

// pushFront inserts n at the head of the list (most recently used). O(1).
func (s *KVStore) pushFront(n *lruNode) {
	n.prev = nil
	n.next = s.head
	if s.head != nil {
		s.head.prev = n
	}
	s.head = n
	if s.tail == nil {
		s.tail = n
	}
}

// touch moves an existing key to the front of the LRU list. O(1) thanks to
// the index map: we find the list node directly instead of scanning the list.
func (s *KVStore) touch(key string) {
	if n, ok := s.index[key]; ok {
		s.removeNode(n)
		s.pushFront(n)
	}
}

// evictLRU removes the least-recently-used key (the tail of the list). O(1).
func (s *KVStore) evictLRU() {
	if s.tail == nil {
		return
	}
	key := s.tail.key
	s.removeNode(s.tail)
	delete(s.data, key)
	delete(s.index, key)
	s.evicted = append(s.evicted, key)
}

// Set inserts or updates key. If the store is already at capacity, the
// least-recently-used key is evicted first. O(1) amortized.
func (s *KVStore) Set(key, value string) {
	if _, ok := s.data[key]; ok {
		s.data[key] = value
		s.touch(key)
		return
	}
	if len(s.data) >= s.capacity {
		s.evictLRU()
	}
	s.data[key] = value
	n := &lruNode{key: key}
	s.index[key] = n
	s.pushFront(n)
}

// Get returns the value for key (ok=false on a miss) and promotes the key to
// most-recently-used. O(1).
func (s *KVStore) Get(key string) (string, bool) {
	v, ok := s.data[key]
	if ok {
		s.touch(key)
	}
	return v, ok
}

// Delete removes key if present. O(1).
func (s *KVStore) Delete(key string) {
	if n, ok := s.index[key]; ok {
		s.removeNode(n)
		delete(s.index, key)
		delete(s.data, key)
	}
}

// sortedKeys returns the current contents in sorted order so printed output
// never depends on Go's randomized map iteration order.
func (s *KVStore) sortedKeys() []string {
	ks := make([]string, 0, len(s.data))
	for k := range s.data {
		ks = append(ks, k)
	}
	sort.Strings(ks)
	return ks
}

// lruOrder returns the list head -> tail (most -> least recently used).
func (s *KVStore) lruOrder() []string {
	var order []string
	for n := s.head; n != nil; n = n.next {
		order = append(order, n.key)
	}
	return order
}

func main() {
	const capacity = 10
	store := NewKVStore(capacity)

	fmt.Println("== Redis-like KV store: O(1) point lookups + LRU eviction ==")
	fmt.Println()
	fmt.Printf("Capacity: %d keys. Seeding session:user:1 .. session:user:12 (12 keys)\n\n", capacity)
	for i := 1; i <= 12; i++ {
		store.Set(fmt.Sprintf("session:user:%d", i), fmt.Sprintf("token-%d", i))
	}
	fmt.Printf("After seeding 12 keys into a capacity-%d store, %d keys were evicted:\n", capacity, len(store.evicted))
	fmt.Printf("  eviction order: %v\n", store.evicted)
	fmt.Printf("  surviving keys: %v\n", store.sortedKeys())

	// Touch two keys so they become recently used and therefore survive the
	// next round of evictions. A Get is a read *and* a recency promotion.
	store.Get("session:user:8")
	store.Get("session:user:3")
	fmt.Println("\nTouched (Get) session:user:8 and session:user:3 -> both promoted to MRU")

	// Fill past capacity again: keys 4, 5, 6 must go before the touched
	// keys 3 and 8, even though they were inserted later than 1 and 2.
	for i := 13; i <= 15; i++ {
		store.Set(fmt.Sprintf("session:user:%d", i), fmt.Sprintf("token-%d", i))
	}
	fmt.Println("\nInserted session:user:13 .. session:user:15 (3 more keys, 3 more evictions)")
	fmt.Printf("  full eviction order: %v\n", store.evicted)
	fmt.Printf("  surviving keys: %v\n", store.sortedKeys())
	_, ok8 := store.Get("session:user:8")
	_, ok3 := store.Get("session:user:3")
	fmt.Printf("  hot keys still present? session:user:8=%v session:user:3=%v  (LRU protected the hot keys)\n", ok8, ok3)
	fmt.Printf("  LRU list head -> tail: %v\n", store.lruOrder())

	// (a) Point-lookup micro-benchmark: 100k Gets. We report the *count* of
	// operations rather than wall-clock time so the output is deterministic.
	// Each Get is one hash-map lookup: O(1) regardless of store size.
	const iterations = 100_000
	hits := 0
	for i := 0; i < iterations; i++ {
		if _, ok := store.Get("session:user:8"); ok {
			hits++
		}
	}
	fmt.Printf("\nPoint-lookup benchmark: %d Gets on session:user:8 -> %d hits\n", iterations, hits)
	fmt.Println("  (each Get = 1 hash-map lookup + 1 LRU list splice: O(1), independent of store size)")

	// (b) Commentary: why a KV store cannot answer "all users in city X".
	fmt.Println("\nWhy a KV store can't answer: \"give me all users in city X\"")
	fmt.Println("  A KV store indexes by key, and the key here is a session id, not a city.")
	fmt.Println("  There is no secondary index on city, so the only way to find users in a city")
	fmt.Println("  is a FULL SCAN of every key (here, every session:user:*):")
	scan := 0
	for _, k := range store.sortedKeys() {
		scan++
		_ = k // pretend to inspect the value's city field
	}
	fmt.Printf("  a naive scan touches all %d keys O(N) — exactly what Redis keys/SCAN does,\n", scan)
	fmt.Println("  and what you avoid with a relational secondary index or a document-store query.")
	fmt.Println()
	fmt.Println("Moral: KV gives O(1) point lookups by trading away query expressiveness.")
}
