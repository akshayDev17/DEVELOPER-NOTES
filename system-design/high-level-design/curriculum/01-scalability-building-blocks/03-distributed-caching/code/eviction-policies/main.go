// Command eviction-policies implements four cache eviction policies — LRU,
// LFU, FIFO and TTL-based — each with a capacity of 4, and runs the SAME
// scripted access sequence on all of them so the results are comparable.
//
// Every access is printed with its outcome (hit/miss), any eviction decision
// (WHICH key was evicted and WHY), and the resulting cache contents. The
// sequence is fixed, so the run is fully deterministic: no randomness, no
// wall-clock dependence.
package main

import (
	"fmt"
	"sort"
	"strings"
)

// ---------------------------------------------------------------------------
// Shared helpers
// ---------------------------------------------------------------------------

// remove returns s with the FIRST occurrence of k deleted (keeps order).
// Used to move a key to the back of a recency/insertion list on access.
func remove(s []string, k string) []string {
	for i, v := range s {
		if v == k {
			return append(s[:i], s[i+1:]...)
		}
	}
	return s
}

// accessSequence is the scripted workload: 17 accesses over 8 distinct keys
// with repeats. 'a' and 'b' are the "hot" keys (accessed early and often),
// which is exactly the pattern where LFU shines and FIFO fails.
var accessSequence = []string{
	"a", "b", "c", "d", // cold start: fill the cache
	"a", "b", // early hits
	"e", "a", "f", "g", // new keys force evictions
	"a", "c", "d", "b", // more new keys + the hot key again
	"a", "e", "f", // hot key keeps coming back
}

// ---------------------------------------------------------------------------
// Policy 1: LRU — evict the LEAST RECENTLY USED entry.
//
// Keep a recency list: front = least recently used, back = most recently
// used. Every access (hit or miss) moves the key to the back. When full,
// evict the front. Locality-friendly: recently used data is likely to be
// used again.
// ---------------------------------------------------------------------------
func runLRU(seq []string, cap int) (hits, evictions int, final string) {
	cache := map[string]bool{}
	var order []string           // recency list, least -> most recent
	lastUsed := map[string]int{} // when each key was last accessed (for the log)

	for i, k := range seq {
		hit := cache[k]
		if hit {
			hits++
			lastUsed[k] = i
			order = remove(order, k) // touched -> move to the back
			order = append(order, k)
		} else if len(cache) >= cap {
			// Full and key missing -> evict the least recently used entry.
			victim := order[0] // front of the recency list
			usedAt := lastUsed[victim]
			delete(cache, victim)
			delete(lastUsed, victim)
			order = order[1:]
			evictions++
			fmt.Printf("      evict %q -> LRU: least recently used (last used at step %d)\n", victim, usedAt)
		}
		if !hit {
			cache[k] = true
			lastUsed[k] = i
			order = append(order, k) // newly inserted = most recently used
		}
		fmt.Printf("  step %2d: access %q -> %-4s cache=[%s]\n", i+1, k, map[bool]string{true: "HIT", false: "MISS"}[hit], strings.Join(order, ","))
	}

	final = strings.Join(order, ",")
	fmt.Printf("  RESULT: %d hits, %d evictions, final cache=[%s]\n\n", hits, evictions, final)
	return hits, evictions, final
}

// ---------------------------------------------------------------------------
// Policy 2: LFU — evict the LEAST FREQUENTLY USED entry; on a frequency
// tie, evict the least recently used of the tied keys.
//
// Each key keeps a use counter incremented on every access. When full, scan
// for the lowest frequency, then pick the earliest (least recent) key in the
// recency order among those. Frequency resets to 1 if a key is evicted and
// re-inserted (production systems often decay counters instead — see Redis
// LFU); the reset keeps the demo simple and still shows the core idea.
// ---------------------------------------------------------------------------
func runLFU(seq []string, cap int) (hits, evictions int, final string) {
	cache := map[string]bool{}
	freq := map[string]int{}
	var order []string // recency list, least -> most recent (tie-breaker)
	lastUsed := map[string]int{}

	for i, k := range seq {
		hit := cache[k]
		if hit {
			hits++
			freq[k]++
			lastUsed[k] = i
			order = remove(order, k)
			order = append(order, k)
		} else if len(cache) >= cap {
			// Find the smallest frequency among cached keys ...
			minF := int(^uint(0) >> 1) // max int
			for key := range cache {
				if freq[key] < minF {
					minF = freq[key]
				}
			}
			// ... then, of the keys at that frequency, the least recently
			// used (earliest in the recency list) is the victim.
			var victim string
			for _, key := range order {
				if freq[key] == minF {
					victim = key
					break
				}
			}
			usedAt := lastUsed[victim] // capture before deleting
			delete(cache, victim)
			delete(freq, victim)
			delete(lastUsed, victim)
			order = remove(order, victim)
			evictions++
			fmt.Printf("      evict %q -> LFU: frequency %d (tie-break: least recently used, last used at step %d)\n",
				victim, minF, usedAt)
		}
		if !hit {
			cache[k] = true
			freq[k] = 1 // first access counts as frequency 1
			lastUsed[k] = i
			order = append(order, k)
		}
		fmt.Printf("  step %2d: access %q -> %-4s cache=[%s]\n", i+1, k, map[bool]string{true: "HIT", false: "MISS"}[hit], strings.Join(order, ","))
	}

	final = strings.Join(order, ",")
	fmt.Printf("  RESULT: %d hits, %d evictions, final cache=[%s]\n\n", hits, evictions, final)
	return hits, evictions, final
}

// ---------------------------------------------------------------------------
// Policy 3: FIFO — evict the OLDEST INSERTED entry.
//
// A plain queue of unique keys in insertion order; evicting pops the head.
// Accessing a key does NOT change its position (unlike LRU). Simple and
// O(1), but blind: a hot key inserted early gets evicted even if it is
// accessed constantly.
// ---------------------------------------------------------------------------
func runFIFO(seq []string, cap int) (hits, evictions int, final string) {
	cache := map[string]bool{}
	var queue []string // insertion order, oldest -> newest
	insertedAt := map[string]int{}

	for i, k := range seq {
		hit := cache[k]
		if hit {
			hits++
			// Note: nothing moves in a FIFO — position is insertion order.
		} else if len(cache) >= cap {
			victim := queue[0] // head of the queue = oldest insertion
			inserted := insertedAt[victim]
			queue = queue[1:]
			delete(cache, victim)
			delete(insertedAt, victim)
			evictions++
			fmt.Printf("      evict %q -> FIFO: oldest inserted (inserted at step %d)\n", victim, inserted)
		}
		if !hit {
			cache[k] = true
			insertedAt[k] = i + 1
			queue = append(queue, k)
		}
		fmt.Printf("  step %2d: access %q -> %-4s cache=[%s]\n", i+1, k, map[bool]string{true: "HIT", false: "MISS"}[hit], strings.Join(queue, ","))
	}

	final = strings.Join(queue, ",")
	fmt.Printf("  RESULT: %d hits, %d evictions, final cache=[%s]\n\n", hits, evictions, final)
	return hits, evictions, final
}

// ---------------------------------------------------------------------------
// Policy 4: TTL — entries EXPIRE after a fixed lifetime; time is simulated
// by advancing a clock 2 units per access, and expired entries are swept
// lazily on every access.
//
// On a miss when the cache is full but nothing has expired yet, we evict the
// entry closest to expiry (the "stalest" one) — a freshness-based fallback,
// so the capacity bound still holds.
// ---------------------------------------------------------------------------

// ttlEntry is one TTL cache entry: exp is the virtual-clock time at which the
// entry dies. Declared at package level so both runTTL and the display helper
// can name it (a helper can't refer to a type declared inside a function).
type ttlEntry struct{ exp int }

func runTTL(seq []string, cap int) (hits, evictions int, final string) {
	const (
		ttl      = 12 // entries live 12 clock units
		stepCost = 2  // each access advances the clock by 2 units
	)
	cache := map[string]ttlEntry{}

	clock := 0
	for i, k := range seq {
		clock += stepCost

		// Lazy sweep: every expired entry is evicted on access.
		for key, e := range cache {
			if clock >= e.exp {
				delete(cache, key)
				evictions++
				fmt.Printf("      evict %q -> TTL expired (inserted at t=%d, ttl=%d, now t=%d)\n", key, e.exp-ttl, ttl, clock)
			}
		}

		hit := false
		if e, ok := cache[k]; ok && clock < e.exp {
			hit = true
			hits++
		} else if !ok && len(cache) >= cap {
			// Full with no expired entry -> evict the soonest to expire.
			var victim string
			minExp := int(^uint(0) >> 1)
			for key, e := range cache {
				if e.exp < minExp {
					minExp = e.exp
					victim = key
				}
			}
			remaining := minExp - clock
			delete(cache, victim)
			evictions++
			fmt.Printf("      evict %q -> TTL: full & nothing expired; soonest to expire (ttl remaining %d)\n", victim, remaining)
		}
		if !hit {
			cache[k] = ttlEntry{exp: clock + ttl}
		}

		// Display contents deterministically: soonest-expiring key first.
		keys := make([]string, 0, len(cache))
		for key := range cache {
			keys = append(keys, key)
		}
		sort.Slice(keys, func(x, y int) bool {
			if cache[keys[x]].exp != cache[keys[y]].exp {
				return cache[keys[x]].exp < cache[keys[y]].exp
			}
			return keys[x] < keys[y]
		})
		fmt.Printf("  step %2d (t=%3d): access %q -> %-4s cache=[%s]\n",
			i+1, clock, k, map[bool]string{true: "HIT", false: "MISS"}[hit], strings.Join(keys, ","))
	}

	final = strings.Join(keysSorted(cache), ",")
	fmt.Printf("  RESULT: %d hits, %d evictions, final cache=[%s]\n\n", hits, evictions, final)
	return hits, evictions, final
}

// keysSorted sorts the TTL cache keys by expiry time (then by key) so the
// final-contents print is deterministic despite Go's random map iteration.
func keysSorted(cache map[string]ttlEntry) []string {
	keys := make([]string, 0, len(cache))
	for key := range cache {
		keys = append(keys, key)
	}
	sort.Slice(keys, func(x, y int) bool {
		if cache[keys[x]].exp != cache[keys[y]].exp {
			return cache[keys[x]].exp < cache[keys[y]].exp
		}
		return keys[x] < keys[y]
	})
	return keys
}

// ---------------------------------------------------------------------------
// Main: run every policy on the same sequence and compare.
// ---------------------------------------------------------------------------
func main() {
	const capacity = 4
	fmt.Println("EVICTION POLICIES — same access sequence on 4 caches, capacity", capacity)
	fmt.Printf("Sequence: %s\n\n", strings.Join(accessSequence, " "))

	lruH, lruE, lruF := runLRU(accessSequence, capacity)
	lfuH, lfuE, lfuF := runLFU(accessSequence, capacity)
	fifoH, fifoE, fifoF := runFIFO(accessSequence, capacity)
	ttlH, ttlE, ttlF := runTTL(accessSequence, capacity)

	// --- comparison table ---
	fmt.Println("=== SUMMARY: recency vs frequency vs insertion order vs freshness ===")
	fmt.Printf("%-6s | %-11s | %-4s | %-42s | %-44s | %s\n",
		"POLICY", "BASIS", "HITS", "STRENGTH", "WEAKNESS", "FITS WHEN")
	fmt.Println(strings.Repeat("-", 6+3+11+3+4+3+42+3+44+3+34))
	rows := []struct {
		name, basis string
		hits        int
		strength    string
		weakness    string
		fits        string
	}{
		{"LRU", "recency", lruH, "adapts to access locality; one list, cheap to maintain",
			"a key scanned once long ago is evicted even if still valuable; no notion of cost", "general-purpose web/API caching (most common)"},
		{"LFU", "frequency", lfuH, "keeps the truly hot keys; resists one-off scans",
			"needs counters; old hot keys linger after popularity shifts (no decay in this demo)", "stable, skewed access patterns (e.g. trending items)"},
		{"FIFO", "insertion", fifoH, "trivial O(1), zero bookkeeping on access",
			"blind to usage: evicts hot keys that were inserted early", "ring buffers, caches with uniform lifetimes"},
		{"TTL", "freshness", ttlH, "guarantees data is never older than TTL",
			"expiry wastes capacity on cold items; hit rate drops as entries die", "session data, cache-control headers, any data with a shelf life"},
	}
	fmt.Printf("%-6s | %-11s | %-4d | %-42s | %-44s | %s\n",
		"LRU", "recency", lruH, rows[0].strength, rows[0].weakness, rows[0].fits)
	fmt.Printf("%-6s | %-11s | %-4d | %-42s | %-44s | %s\n",
		"LFU", "frequency", lfuH, rows[1].strength, rows[1].weakness, rows[1].fits)
	fmt.Printf("%-6s | %-11s | %-4d | %-42s | %-44s | %s\n",
		"FIFO", "insertion", fifoH, rows[2].strength, rows[2].weakness, rows[2].fits)
	fmt.Printf("%-6s | %-11s | %-4d | %-42s | %-44s | %s\n",
		"TTL", "freshness", ttlH, rows[3].strength, rows[3].weakness, rows[3].fits)

	fmt.Printf("\nFinal contents — LRU=[%s] (%d evictions) LFU=[%s] (%d evictions) FIFO=[%s] (%d evictions) TTL=[%s] (%d evictions)\n",
		lruF, lruE, lfuF, lfuE, fifoF, fifoE, ttlF, ttlE)
	fmt.Println("FINAL SUMMARY: with 'a' as the hot key, LFU wins the hit race (keeps 'a' longest); LRU is close behind because 'a' is also recently used; FIFO and TTL both evict 'a' early — FIFO because it ignores usage, TTL because age, not value, ends its life. In production you almost never choose one: pair a recency/frequency policy with a TTL so freshness is guaranteed AND space is used well.")
}
