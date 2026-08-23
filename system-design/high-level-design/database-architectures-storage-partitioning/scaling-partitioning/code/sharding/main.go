// Sharding strategies demo — range vs hash vs directory over the SAME key set,
// plus salting a mega-hot key. Deterministic: FNV-1a hashing, a fixed key set,
// and fixed per-key traffic weights (no randomness, no map-order in output).
package main

import (
	"fmt"
	"hash/fnv"
	"strconv"
	"strings"
	"time"
)

const numShards = 3

func fnv1a(s string) uint64 {
	h := fnv.New64a()
	h.Write([]byte(s))
	return h.Sum64()
}

// buildKeys returns 1000 user keys (user:1..user:1000) and 1000 ascending
// timestamp keys (ts:2024-01-01T00:00:00Z .. ts:2024-01-01T16:39:00Z).
func buildKeys() (users, tsKeys []string, tsIndex map[string]int) {
	for i := 1; i <= 1000; i++ {
		users = append(users, fmt.Sprintf("user:%d", i))
	}
	tsIndex = map[string]int{}
	start := time.Date(2024, 1, 1, 0, 0, 0, 0, time.UTC)
	for m := 0; m < 1000; m++ {
		k := "ts:" + start.Add(time.Duration(m)*time.Minute).Format("2006-01-02T15:04:05Z")
		tsKeys = append(tsKeys, k)
		tsIndex[k] = m
	}
	return
}

// weight is the simulated number of queries a key receives:
//   - 10 celebrity users (user:1..user:10) -> 800 each (80% of all traffic);
//   - the 100 NEWEST timestamps -> 15 each (recent-data reads are hot);
//   - everything else -> 1 (cold).
func weight(k string, recentTS map[string]bool) float64 {
	if strings.HasPrefix(k, "user:") {
		if id, err := strconv.Atoi(strings.TrimPrefix(k, "user:")); err == nil && id <= 10 {
			return 800
		}
		return 1
	}
	if recentTS[k] {
		return 15
	}
	return 1
}

type result struct {
	keyCount [numShards]int
	queries  [numShards]float64
}

func summarize(keys []string, recentTS map[string]bool, shardOf func(string) int) result {
	var res result
	for _, k := range keys {
		s := shardOf(k)
		res.keyCount[s]++
		res.queries[s] += weight(k, recentTS)
	}
	return res
}

func printResult(res result) {
	total := 0.0
	for _, q := range res.queries {
		total += q
	}
	avg := total / numShards
	for s := 0; s < numShards; s++ {
		mark := ""
		if res.queries[s] > avg*1.5 {
			mark = "   <-- HOT SHARD"
		}
		fmt.Printf("  shard %d | keys = %4d | queries = %7.0f%s\n", s, res.keyCount[s], res.queries[s], mark)
	}
}

// --- partitioners ---

// rangeShard: users split by id (i.e. by creation-date order), ts keys by time
// window. Both are contiguous ranges over the key's natural sort order.
func rangeShard(k string, tsIndex map[string]int) int {
	if strings.HasPrefix(k, "user:") {
		id, _ := strconv.Atoi(strings.TrimPrefix(k, "user:"))
		return (id*3 - 1) / 1000 // ids 1-333 -> 0, 334-666 -> 1, 667-1000 -> 2
	}
	return tsIndex[k] * 3 / 1000 // minutes 0-333 -> 0, 334-666 -> 1, 667-999 -> 2
}

func hashShard(k string) int {
	return int(fnv1a(k) % numShards)
}

// buildDirectory pre-assigns every key to a shard in a lookup map (initial
// assignment mirrors hash for a balanced start; the directory can later remap
// individual keys without touching any others).
func buildDirectory(keys []string) map[string]int {
	dir := map[string]int{}
	for _, k := range keys {
		dir[k] = hashShard(k)
	}
	return dir
}

func main() {
	users, tsKeys, tsIndex := buildKeys()
	recentTS := map[string]bool{}
	for _, k := range tsKeys[len(tsKeys)-100:] {
		recentTS[k] = true
	}
	// same key set for every strategy; ts keys sort before user keys but each
	// strategy below partitions by its own rule, not by list position.
	allKeys := append(append([]string{}, tsKeys...), users...)

	fmt.Println("===================================================================")
	fmt.Println("SHARDING STRATEGIES — the SAME 2,000-key set, 3 shards, 3 strategies")
	fmt.Println("===================================================================")
	fmt.Printf("keys:    %d user keys (user:1..user:1000) + %d timestamp keys\n", len(users), len(tsKeys))
	fmt.Println("traffic: 10 celebrity users (user:1..user:10) x 800 = 8000 queries (80%)")
	fmt.Println("         newest 100 ts keys x 15 = 1500 queries (recent-data reads)")
	fmt.Println("         remaining keys x 1 each (cold)")
	fmt.Println()

	// ---- 1. RANGE ----
	fmt.Println("--- 1. RANGE-BASED partitioning ------------------------------------")
	fmt.Println("     users by id-range (creation-date order); ts keys by time window.")
	res := summarize(allKeys, recentTS, func(k string) int { return rangeShard(k, tsIndex) })
	printResult(res)
	fmt.Println("     HOT SPOT A: celebrities are the OLDEST users (ids 1..10), so a")
	fmt.Println("     creation-date range piles all ~8000 celebrity queries onto shard 0.")
	fmt.Println("     -> range-by-creation-date is a BAD partition key for skewed access.")
	fmt.Println("     HOT SPOT B: the newest 100 timestamps (hot recent reads) all land")
	fmt.Println("     in shard 2 — 'recent' traffic clusters on the LAST shard.")
	fmt.Println("     Range still wins when you NEED ordered scans (time series, 'give me")
	fmt.Println("     the last hour'), at the price of hot tail shards.")
	fmt.Println()

	// ---- 2. HASH ----
	fmt.Println("--- 2. HASH-BASED partitioning (FNV-1a(key) % 3) -------------------")
	res = summarize(allKeys, recentTS, hashShard)
	printResult(res)
	fmt.Println("     hash(key) spreads the celebrities ~3-4 per shard and the timestamps")
	fmt.Println("     evenly -> user hash is FINE (balanced). Cost: no ordering; range")
	fmt.Println("     scans become scatter-gather across every shard.")
	fmt.Println()

	// ---- 3. DIRECTORY ----
	fmt.Println("--- 3. DIRECTORY-BASED partitioning --------------------------------")
	dir := buildDirectory(allKeys)
	res = summarize(allKeys, recentTS, func(k string) int { return dir[k] })
	printResult(res)
	fmt.Println("     a lookup service maps key -> shard: same balance as hash, but a")
	fmt.Println("     hot key can be moved WITHOUT moving anything else:")
	before := res
	for _, c := range []string{"user:2", "user:5", "user:8"} { // 3 of the 10 celebrities
		dir[c] = (dir[c] + 1) % numShards // deterministic remap to the next shard
	}
	after := summarize(allKeys, recentTS, func(k string) int { return dir[k] })
	fmt.Println("     remapped user:2, user:5, user:8 to the next shard:")
	printResult(after)
	fmt.Printf("     shard 0 queries: %7.0f -> %7.0f  (flexible rebalancing, no global reshuffle)\n",
		before.queries[0], after.queries[0])
	fmt.Println("     cost: an extra lookup hop per request + the directory itself is a")
	fmt.Println("     SPOF (mitigate by replicating it or using a deterministic scheme).")
	fmt.Println()

	// ---- 4. SALTING a mega-hot key ----
	fmt.Println("--- 4. SALTING a mega-hot key (celebrity:42) under hash ------------")
	hot := "celebrity:42"
	base := summarize(allKeys, recentTS, hashShard)
	sBefore := hashShard(hot)
	before = base
	before.queries[sBefore] += 800 // celebrity:42 alone adds 800 queries
	fmt.Printf("     '%s' (800 queries) hashes to shard %d.\n", hot, sBefore)
	fmt.Println("     BEFORE salting:")
	printResult(before)
	fmt.Println()
	fmt.Println("     SALT: split it into 10 parts 'celebrity:42:<0..9>' (80 queries each);")
	fmt.Println("     every read fans out to all 10 parts and merges (scatter-gather).")
	after = base
	parts := make([]int, 10)
	for i := 0; i < 10; i++ {
		s := hashShard(fmt.Sprintf("%s:%d", hot, i))
		parts[i] = s
		after.queries[s] += 80
	}
	fmt.Printf("     part -> shard: %v\n", parts)
	fmt.Println("     AFTER salting:")
	printResult(after)
	fmt.Println("     the 800-query key is now ~267 per shard. Trade-off: reads fan out")
	fmt.Println("     to 10 parts and merge; writes must reach all 10 parts.")
}
