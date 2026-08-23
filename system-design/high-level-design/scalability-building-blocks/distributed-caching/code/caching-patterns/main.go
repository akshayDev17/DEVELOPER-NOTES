// Command caching-patterns demonstrates the four classic cache access
// patterns — CACHE-ASIDE, WRITE-THROUGH, WRITE-BEHIND and REFRESH-AHEAD —
// by running the SAME scripted read/write workload against a simulated
// key-value DB + cache under each pattern, then comparing the numbers.
//
// Everything is deterministic: "time" is a virtual clock advanced by fixed
// simulated costs (cache hit = 1 unit, DB read = +5, DB write = +10), so
// every run produces identical output. There are no real goroutines here;
// the concurrency story (async drain, background refresh) is simulated by
// queueing work and explaining it in comments.
package main

import (
	"fmt"
	"strings"
)

// ---------------------------------------------------------------------------
// Simulated infrastructure
// ---------------------------------------------------------------------------

// db is a pretend key-value database. It tracks how many reads and writes
// actually reached it — the whole point of a cache is to keep db.reads low.
type db struct {
	data   map[string]string
	reads  int // DB read count (each costs 5 clock units)
	writes int // DB write count (each costs 10 clock units)
}

func newDB() *db {
	d := &db{data: map[string]string{}}
	// Seed keys a..h so reads of those keys have something to find.
	for _, k := range []string{"a", "b", "c", "d", "e", "f", "g", "h"} {
		d.data[k] = "v" + k // e.g. a -> "va", b -> "vb", ...
	}
	return d
}

// get simulates a database read: it costs 5 clock units (disk/network).
func (d *db) get(clk *clock, key string) string {
	d.reads++
	clk.tick(dbReadCost)
	return d.data[key]
}

// set simulates a database write: it costs 10 clock units (more than a read).
func (d *db) set(clk *clock, key, val string) {
	d.writes++
	clk.tick(dbWriteCost)
	d.data[key] = val
}

// cacheEntry is one key in the cache. exp is the virtual-clock time at which
// the entry expires (0 = never expires — used by write-through/write-behind,
// where the cache is always in sync with the DB for written keys).
type cacheEntry struct {
	val string
	exp int // 0 means "no expiry"
}

// cache is a tiny in-memory cache. useTTL decides whether entries expire.
type cache struct {
	entries map[string]cacheEntry
	ttl     int
	useTTL  bool
}

func newCache(useTTL bool, ttl int) *cache {
	return &cache{entries: map[string]cacheEntry{}, ttl: ttl, useTTL: useTTL}
}

// has reports whether key is cached AND (if TTL is on) not yet expired.
// The caller then knows whether to serve from cache or go to the DB.
func (c *cache) has(key string, now int) bool {
	e, ok := c.entries[key]
	if !ok {
		return false
	}
	if c.useTTL && now >= e.exp {
		delete(c.entries, key) // lazy expiry: drop it on access
		return false
	}
	return true
}

// put stores key with a fresh TTL window starting at `now`.
func (c *cache) put(key, val string, now int) {
	exp := 0
	if c.useTTL {
		exp = now + c.ttl
	}
	c.entries[key] = cacheEntry{val: val, exp: exp}
}

// invalidate removes a key (cache-aside writes do this so the next read
// fetches fresh data from the DB).
func (c *cache) invalidate(key string) { delete(c.entries, key) }

// remaining returns how many clock units are left before key expires.
// Only meaningful when TTL is on; used by refresh-ahead.
func (c *cache) remaining(key string, now int) int {
	e, ok := c.entries[key]
	if !ok {
		return 0
	}
	return e.exp - now
}

// clock is the deterministic virtual clock. Every simulated operation costs a
// fixed number of units, so the whole run is reproducible bit-for-bit.
type clock struct{ now int }

func (c *clock) tick(n int) { c.now += n }

// Simulated operation costs (in clock units).
const (
	hitCost      = 1  // serving a cache hit is nearly free
	dbReadCost   = 5  // a DB read (disk seek / network round trip)
	dbWriteCost  = 10 // a DB write (WAL fsync etc.) — the expensive one
	cacheWrCost  = 1  // writing only to the in-memory cache
	ttl          = 50 // entries expire 50 clock units after insertion
	refreshAhead = 15 // refresh when fewer than 15 units remain
)

// ---------------------------------------------------------------------------
// Scripted workload — identical for every pattern so the comparison is fair.
// ---------------------------------------------------------------------------

// op is one workload step: either a read of `key` or a write of `key=val`.
type op struct {
	kind string // "read" | "write"
	key  string
	val  string
}

// workload returns 19 deterministic steps: 16 reads of a..h (some repeated —
// 'a' is the "hot key") and 3 writes. The same slice is fed to all four
// pattern runners.
func workload() []op {
	ops := []op{
		{kind: "read", key: "a"}, {kind: "read", key: "b"}, {kind: "read", key: "c"},
		{kind: "write", key: "b", val: "new-b"}, // write: cache-aside invalidates
		{kind: "read", key: "a"}, {kind: "read", key: "d"}, {kind: "read", key: "e"},
		{kind: "write", key: "f", val: "new-f"}, // write: cache-aside invalidates
		{kind: "read", key: "a"}, {kind: "read", key: "f"}, {kind: "read", key: "g"},
		{kind: "read", key: "h"}, {kind: "write", key: "c", val: "new-c"},
		{kind: "read", key: "a"}, {kind: "read", key: "b"}, {kind: "read", key: "a"},
		{kind: "read", key: "e"}, {kind: "read", key: "a"}, {kind: "read", key: "g"},
	}
	return ops
}

// ---------------------------------------------------------------------------
// Per-pattern bookkeeping
// ---------------------------------------------------------------------------

// patternStats collects the numbers we compare at the end.
type patternStats struct {
	name         string
	hits         int // reads served from cache
	misses       int // reads that had to go to the DB
	dbReads      int
	dbWrites     int
	writeLatency int // total simulated units the CLIENT waits during writes
	expiryMisses int // misses caused purely by TTL expiry (not cold/invalidate)
}

// hitRate returns hits / (hits+misses) as a percentage string.
func (s patternStats) hitRate() string {
	total := s.hits + s.misses
	if total == 0 {
		return "n/a"
	}
	return fmt.Sprintf("%.1f%% (%d/%d)", 100*float64(s.hits)/float64(total), s.hits, total)
}

// ---------------------------------------------------------------------------
// Pattern 1: CACHE-ASIDE (lazy loading): read -> hit? serve : miss -> read DB
// + populate; write -> DB write + INVALIDATE cache. Pros: simple, cache holds
// only hot data. Cons: first read of a key pays a miss; stale window between
// DB write and the next read.
// ---------------------------------------------------------------------------
func runCacheAside(d *db, c *cache, ops []op, clk *clock) patternStats {
	st := patternStats{name: "cache-aside"}
	for i, op := range ops {
		if op.kind == "read" {
			// Snapshot presence BEFORE has(): has() lazily deletes expired
			// entries, so afterwards we could no longer tell an expiry miss
			// apart from a cold miss.
			_, wasPresent := c.entries[op.key]
			if c.has(op.key, clk.now) {
				st.hits++
				clk.tick(hitCost)
				fmt.Printf("  op%02d READ  %-2s HIT   cache[%s]=%q\n", i+1, op.key, op.key, c.entries[op.key].val)
			} else {
				// Miss. Was it there but expired? (expiry miss = avoidable spike)
				st.misses++
				if wasPresent {
					st.expiryMisses++
				}
				val := d.get(clk, op.key) // +5 units: this is the "spike" cost
				c.put(op.key, val, clk.now)
				clk.tick(hitCost) // base cost of serving the op
				fmt.Printf("  op%02d READ  %-2s MISS  db-read %q -> cache[%s], clock=%d\n", i+1, op.key, val, op.key, clk.now)
			}
			continue
		}
		// write: DB first, then invalidate the cache (next read repopulates).
		d.set(clk, op.key, op.val)
		c.invalidate(op.key)
		clk.tick(hitCost)
		st.writeLatency += dbWriteCost // client waited for the DB write
		fmt.Printf("  op%02d WRITE %-2s DB-write %q, invalidate cache[%s], clock=%d\n", i+1, op.key, op.val, op.key, clk.now)
	}
	st.dbReads, st.dbWrites = d.reads, d.writes
	return st
}

// ---------------------------------------------------------------------------
// Pattern 2: WRITE-THROUGH: write -> cache AND DB synchronously (client pays
// both); read -> always from cache (no TTL: cache never goes stale). Pros:
// strong consistency, no invalidation/expiry misses. Cons: every write pays
// full DB latency — highest write latency of all patterns.
// ---------------------------------------------------------------------------
func runWriteThrough(d *db, c *cache, ops []op, clk *clock) patternStats {
	st := patternStats{name: "write-through"}
	for i, op := range ops {
		if op.kind == "read" {
			if c.has(op.key, clk.now) { // no TTL -> never expires here
				st.hits++
				clk.tick(hitCost)
				fmt.Printf("  op%02d READ  %-2s HIT   cache[%s]=%q\n", i+1, op.key, op.key, c.entries[op.key].val)
			} else {
				st.misses++
				val := d.get(clk, op.key)
				c.put(op.key, val, clk.now)
				clk.tick(hitCost)
				fmt.Printf("  op%02d READ  %-2s MISS  db-read %q -> cache[%s], clock=%d\n", i+1, op.key, val, op.key, clk.now)
			}
			continue
		}
		// write: BOTH stores synchronously — the client blocks on the DB.
		c.put(op.key, op.val, clk.now) // cache first (cheap) ...
		clk.tick(cacheWrCost)
		d.set(clk, op.key, op.val) // ... then DB (expensive, synchronous)
		clk.tick(hitCost)
		st.writeLatency += cacheWrCost + dbWriteCost // client waited for both
		fmt.Printf("  op%02d WRITE %-2s cache+db-write %q (sync), clock=%d\n", i+1, op.key, op.val, clk.now)
	}
	st.dbReads, st.dbWrites = d.reads, d.writes
	return st
}

// ---------------------------------------------------------------------------
// Pattern 3: WRITE-BEHIND (write-back): write -> cache ONLY, queue the DB
// write, drain asynchronously; read -> from cache (same as write-through).
// Pros: lowest write latency; DB writes COALESCE into batches. Cons:
// eventual consistency (DB lags); queued writes lost on crash.
// ---------------------------------------------------------------------------
func runWriteBehind(d *db, c *cache, ops []op, clk *clock) patternStats {
	st := patternStats{name: "write-behind"}

	// queue of pending DB writes: {key, val, enqueuedAt} — drained at the end.
	type pending struct {
		key, val string
		enqueued int
	}
	var queue []pending

	for i, op := range ops {
		if op.kind == "read" {
			if c.has(op.key, clk.now) {
				st.hits++
				clk.tick(hitCost)
				fmt.Printf("  op%02d READ  %-2s HIT   cache[%s]=%q\n", i+1, op.key, op.key, c.entries[op.key].val)
			} else {
				st.misses++
				val := d.get(clk, op.key)
				c.put(op.key, val, clk.now)
				clk.tick(hitCost)
				fmt.Printf("  op%02d READ  %-2s MISS  db-read %q -> cache[%s], clock=%d\n", i+1, op.key, val, op.key, clk.now)
			}
			continue
		}
		// write: cache only — the client is done almost instantly.
		c.put(op.key, op.val, clk.now)
		clk.tick(cacheWrCost + hitCost)
		st.writeLatency += cacheWrCost // client waited only for the cache write
		queue = append(queue, pending{op.key, op.val, clk.now})
		fmt.Printf("  op%02d WRITE %-2s cache-write %q, QUEUED for db, clock=%d\n", i+1, op.key, op.val, clk.now)
	}

	// --- asynchronous drain: one batch at the end (real systems drain on a
	// timer or when the queue is full; "lag" = how long a write sat queued).
	// The client saw none of this — that is the whole point of write-behind.
	fmt.Println("  DRAIN: flushing queued DB writes as one batch ...")
	for _, p := range queue {
		d.set(clk, p.key, p.val)
		fmt.Printf("    flush %q=%q  (lag %d units: enqueued at %d, drained at %d)\n",
			p.key, p.val, clk.now-p.enqueued, p.enqueued, clk.now)
	}
	fmt.Printf("  DRAIN done: %d DB writes in 1 batch\n", len(queue))
	st.dbReads, st.dbWrites = d.reads, d.writes
	return st
}

// ---------------------------------------------------------------------------
// Pattern 4: REFRESH-AHEAD (proactive refresh): reads like cache-aside, BUT
// when an entry is close to expiry (remaining TTL <= refreshAhead) the cache
// reloads it from the DB and extends the TTL, so hot keys never actually
// expire; writes stay cache-aside (DB + invalidate). Pros: no expiry
// miss-spike on hot keys. Cons: extra background DB reads; only helps keys
// read often enough to trigger a refresh near expiry.
// ---------------------------------------------------------------------------
func runRefreshAhead(d *db, c *cache, ops []op, clk *clock) patternStats {
	st := patternStats{name: "refresh-ahead"}
	for i, op := range ops {
		if op.kind == "read" {
			// Same presence snapshot before has() (see runCacheAside).
			_, wasPresent := c.entries[op.key]
			if c.has(op.key, clk.now) {
				// Present and alive — but is it about to expire? If so,
				// refresh NOW (proactively) instead of letting it die.
				if rem := c.remaining(op.key, clk.now); rem <= refreshAhead {
					st.hits++                 // still served from cache (value is valid)
					val := d.get(clk, op.key) // background-style reload: +5 units
					c.put(op.key, val, clk.now)
					clk.tick(hitCost)
					fmt.Printf("  op%02d READ  %-2s HIT  +REFRESH (remaining %d<=%d) db-reload %q, ttl reset, clock=%d\n",
						i+1, op.key, rem, refreshAhead, val, clk.now)
				} else {
					st.hits++
					clk.tick(hitCost)
					fmt.Printf("  op%02d READ  %-2s HIT   cache[%s]=%q (remaining %d)\n",
						i+1, op.key, op.key, c.entries[op.key].val, c.remaining(op.key, clk.now))
				}
			} else {
				// Truly gone (cold start, invalidated, or never refreshed in
				// time — e.g. key read only once per TTL). Normal miss path.
				st.misses++
				if wasPresent {
					st.expiryMisses++
				}
				val := d.get(clk, op.key)
				c.put(op.key, val, clk.now)
				clk.tick(hitCost)
				fmt.Printf("  op%02d READ  %-2s MISS  db-read %q -> cache[%s], clock=%d\n", i+1, op.key, val, op.key, clk.now)
			}
			continue
		}
		// write: cache-aside style (DB + invalidate keeps refresh-ahead safe:
		// the DB is always authoritative for writes).
		d.set(clk, op.key, op.val)
		c.invalidate(op.key)
		clk.tick(hitCost)
		st.writeLatency += dbWriteCost
		fmt.Printf("  op%02d WRITE %-2s DB-write %q, invalidate cache[%s], clock=%d\n", i+1, op.key, op.val, op.key, clk.now)
	}
	st.dbReads, st.dbWrites = d.reads, d.writes
	return st
}

// ---------------------------------------------------------------------------
// Main: run all four patterns on fresh infrastructure + the same workload.
// ---------------------------------------------------------------------------
func main() {
	ops := workload()
	fmt.Println("CACHING PATTERNS — scripted workload:", len(ops), "ops",
		"(16 reads of a..h with repeats + 3 writes), TTL =", ttl, "clock units, refresh threshold =", refreshAhead)
	fmt.Println("Simulated costs: cache hit =", hitCost, "| DB read =", dbReadCost, "| DB write =", dbWriteCost, "| cache write =", cacheWrCost)
	fmt.Println()

	var results []patternStats

	for _, p := range []struct {
		name string
		ttl  bool // write-through/write-behind keep the cache in sync -> no TTL
		run  func(*db, *cache, []op, *clock) patternStats
	}{
		{"CACHE-ASIDE", true, runCacheAside},
		{"WRITE-THROUGH", false, runWriteThrough},
		{"WRITE-BEHIND", false, runWriteBehind},
		{"REFRESH-AHEAD", true, runRefreshAhead},
	} {
		d, c := newDB(), newCache(p.ttl, ttl)
		clk := &clock{}
		fmt.Printf("=== %s ===\n", p.name)
		st := p.run(d, c, ops, clk)
		fmt.Printf("  -> hit rate %s | DB reads %d | DB writes %d | expiry misses %d | write latency %d units\n\n",
			st.hitRate(), st.dbReads, st.dbWrites, st.expiryMisses, st.writeLatency)
		results = append(results, st)
	}

	// --- comparison table: read performance vs write latency vs
	// consistency vs staleness ---
	fmt.Println("=== SUMMARY TABLE ===")
	rows := []struct {
		pattern, readPerf, writeLat, consistency, staleness string
	}{
		{"cache-aside", "first read of each key misses; expiry spikes on hot keys", "slow (sync DB write)", "eventual (invalidate on write)", "none after invalidate"},
		{"write-through", "no expiry/invalidate misses; all reads from cache", "slowest (cache+DB sync)", "strong (both stores in lockstep)", "none"},
		{"write-behind", "same reads as write-through (all from cache)", "fastest (cache only)", "eventual (DB lags behind cache)", "yes: DB lag, loss on crash"},
		{"refresh-ahead", "hot keys have NO expiry miss-spike", "slow (sync DB write)", "eventual (background refresh)", "brief window before refresh"},
	}
	fmt.Printf("%-14s | %-42s | %-18s | %-38s | %s\n", "PATTERN", "READ PERFORMANCE", "WRITE LATENCY", "CONSISTENCY", "STALENESS")
	fmt.Println(strings.Repeat("-", 14+3+42+3+18+3+38+3+40))
	for i, r := range rows {
		got := results[i]
		fmt.Printf("%-14s | %-42s | %-18s | %-38s | %s\n", r.pattern, r.readPerf, r.writeLat, r.consistency, r.staleness)
		fmt.Printf("%-14s | hits %-5s dbReads %-3d dbWrites %-3d expiryMiss %d | %-18s | %-38s | %s\n",
			"", got.hitRate(), got.dbReads, got.dbWrites, got.expiryMisses, "", "", "")
	}
	fmt.Println()
	fmt.Println("FINAL SUMMARY: cache-aside is the simple default (fast reads, slow first-access, invalidate on write); write-through trades write latency for strong consistency; write-behind gives the lowest write latency at the cost of eventual consistency and crash-loss risk; refresh-ahead pays extra background DB reads to keep hot keys from ever hitting the expiry miss-spike.")
}
