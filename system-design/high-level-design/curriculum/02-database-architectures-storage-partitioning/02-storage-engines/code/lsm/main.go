// Command lsm simulates the LSM-tree write path used by Cassandra,
// RocksDB, ScyllaDB, HBase and LevelDB:
//
//	write path:  memtable (sorted in memory) -> flush -> immutable SSTables
//	background:  compaction merges sorted runs, drops superseded versions
//	deletes:     tombstone markers that shadow older values
//
// It instruments the three amplifications:
//
//	writeAmplification: bytes written to disk (flushes + compaction) per
//	                    byte of user writes
//	readAmplification:  runs consulted per point read (Bloom filters skip
//	                    files that cannot contain the key)
//	spaceAmplification: stored bytes / live bytes
//
// The workload is fixed (40 inserts, 10 updates, 5 deletes, 15 reads,
// one compaction, 3 post-compaction reads) and the output is
// deterministic.
package main

import (
	"fmt"
	"sort"
)

// recordBytes is the simulated on-disk size of one record:
// 4-byte length prefix + 8-byte key + 8-byte value + 1-byte tombstone flag.
const recordBytes = 21

type entry struct {
	key       int
	value     int
	tombstone bool // delete marker: shadows older versions
}

// sstable is one immutable sorted run plus a simulated Bloom filter
// (here a perfect set of contained keys; a real Bloom filter is
// probabilistic — false positives possible, never false negatives).
type sstable struct {
	id      int
	entries []entry
	bytes   int
	bloom   map[int]bool
}

// lsm holds the memtable and the sorted runs (newest first, index 0,
// like LSM level 0). It also accumulates the amplification counters.
type lsm struct {
	memtable []entry    // sorted by key; one entry per key (latest version)
	limit    int        // memtable size threshold (entries) triggering auto-flush
	runs     []*sstable // newest first
	nextID   int

	userWrites           int // insert/update/delete operations
	flushBytes           int // bytes written by memtable flushes
	compactionBytes      int // bytes written by compaction output
	reads                int
	runsConsulted        int // with Bloom filters
	runsConsultedNoBloom int // naive: scan every run until the key is found
}

func newLSM(limit int) *lsm { return &lsm{limit: limit} }

// memtableIndex returns the memtable slot for key, or -1.
func (l *lsm) memtableIndex(key int) int {
	i := sort.Search(len(l.memtable), func(i int) bool { return l.memtable[i].key >= key })
	if i < len(l.memtable) && l.memtable[i].key == key {
		return i
	}
	return -1
}

// runIndex returns the slot of key in run r, or -1 (binary search).
func (l *lsm) runIndex(r *sstable, key int) int {
	i := sort.Search(len(r.entries), func(i int) bool { return r.entries[i].key >= key })
	if i < len(r.entries) && r.entries[i].key == key {
		return i
	}
	return -1
}

// put upserts key into the memtable (in-memory overwrite: the memtable
// holds one version per key), auto-flushing when the memtable fills.
func (l *lsm) put(key, value int, tombstone bool) {
	l.userWrites++
	i := sort.Search(len(l.memtable), func(i int) bool { return l.memtable[i].key >= key })
	if i < len(l.memtable) && l.memtable[i].key == key {
		l.memtable[i].value = value
		l.memtable[i].tombstone = tombstone
	} else {
		l.memtable = append(l.memtable, entry{})
		copy(l.memtable[i+1:], l.memtable[i:])
		l.memtable[i] = entry{key: key, value: value, tombstone: tombstone}
	}
	if len(l.memtable) >= l.limit {
		l.flush()
	}
}

func (l *lsm) delete(key int) { l.put(key, 0, true) }

// flush freezes the memtable into an immutable SSTable (sorted run).
// Runs are never modified afterwards — LSM writes are sequential
// appends at the file level.
func (l *lsm) flush() {
	if len(l.memtable) == 0 {
		return
	}
	r := &sstable{
		id:      l.nextID,
		entries: append([]entry(nil), l.memtable...),
		bytes:   len(l.memtable) * recordBytes,
		bloom:   make(map[int]bool, len(l.memtable)),
	}
	l.nextID++
	for _, e := range r.entries {
		r.bloom[e.key] = true
	}
	l.runs = append([]*sstable{r}, l.runs...) // newest first
	l.flushBytes += r.bytes
	fmt.Printf("  [FLUSH] memtable (%d entries, %d B) -> SSTable #%d (runs: %d)\n",
		len(r.entries), r.bytes, r.id, len(l.runs))
	l.memtable = nil
}

// get consults the memtable, then the runs newest-first; a Bloom
// filter skips files that cannot contain the key. A tombstone read
// means "deleted" (not found). Returns the value, found flag and how
// many runs were consulted.
func (l *lsm) get(key int) (int, bool, int) {
	l.reads++
	consulted, consultedNoBloom := 1, 1 // the memtable is always consulted
	finish := func(v int, ok bool) (int, bool, int) {
		l.runsConsulted += consulted
		l.runsConsultedNoBloom += consultedNoBloom
		return v, ok, consulted
	}
	if i := l.memtableIndex(key); i >= 0 {
		e := l.memtable[i]
		if e.tombstone {
			return finish(0, false)
		}
		return finish(e.value, true)
	}
	for _, r := range l.runs {
		consultedNoBloom++
		if !r.bloom[key] { // Bloom: "definitely absent" -> skip the file read
			continue
		}
		consulted++
		if j := l.runIndex(r, key); j >= 0 {
			e := r.entries[j]
			if e.tombstone {
				return finish(0, false)
			}
			return finish(e.value, true)
		}
	}
	return finish(0, false)
}

// describe labels a failed read: deleted (tombstone) or never existed.
func (l *lsm) describe(key int) string {
	e, _ := l.newestVersion(key)
	if e.tombstone {
		return "deleted (tombstone)"
	}
	return "not found"
}

// compact merges the two smallest runs (ties: oldest id first) into
// one sorted run. The merged run becomes the newest (it contains the
// newest data of both inputs — a size-tiered simplification).
func (l *lsm) compact() {
	if len(l.runs) < 2 {
		return
	}
	a := l.smallestRun(-1)
	b := l.smallestRun(a)
	merged, retired, keptTombstones := l.merge(l.runs[a], l.runs[b])
	l.compactionBytes += merged.bytes
	inBytes := l.runs[a].bytes + l.runs[b].bytes
	fmt.Printf("  [COMPACT] SSTable #%d (%d B) + SSTable #%d (%d B) -> SSTable #%d (%d B) [%d B reclaimed]: %d key(s) retired, %d tombstone(s) kept\n",
		l.runs[a].id, l.runs[a].bytes, l.runs[b].id, l.runs[b].bytes,
		merged.id, merged.bytes, inBytes-merged.bytes, retired, keptTombstones)
	// remove a and b (drop the larger index first), then prepend merged
	if a > b {
		a, b = b, a
	}
	l.runs = append(l.runs[:a], l.runs[a+1:]...)
	l.runs = append(l.runs[:b-1], l.runs[b:]...)
	l.runs = append([]*sstable{merged}, l.runs...)
}

// smallestRun returns the index of the run with the fewest bytes
// (ties: older id first), skipping skip (-1 = skip nothing).
func (l *lsm) smallestRun(skip int) int {
	best := -1
	for i, r := range l.runs {
		if i == skip {
			continue
		}
		if best == -1 || r.bytes < l.runs[best].bytes ||
			(r.bytes == l.runs[best].bytes && r.id < l.runs[best].id) {
			best = i
		}
	}
	return best
}

// merge combines two runs into one sorted run. Per key:
//   - if the newest version overall lives OUTSIDE the merged pair, drop
//     the key (the newer run shadows it — keeping it here would shadow
//     the newer version, since the merged run is placed newest);
//   - else if the newest version is a tombstone: keep the tombstone
//     only if an older live value exists outside the pair (otherwise
//     the old value would resurface on reads); if not, retire the key
//     entirely;
//   - else keep the newest version of the pair.
func (l *lsm) merge(a, b *sstable) (*sstable, int, int) {
	retired, kept := 0, 0
	var out []entry
	i, j := 0, 0
	for i < len(a.entries) || j < len(b.entries) {
		var e entry
		switch {
		case j >= len(b.entries) || (i < len(a.entries) && a.entries[i].key < b.entries[j].key):
			e = a.entries[i]
			i++
		case i >= len(a.entries) || b.entries[j].key < a.entries[i].key:
			e = b.entries[j]
			j++
		default: // same key in both runs: the newer run wins
			if a.id > b.id {
				e = a.entries[i]
			} else {
				e = b.entries[j]
			}
			i++
			j++
		}
		newest, where := l.newestVersion(e.key)
		if where != a.id && where != b.id {
			continue // a newer version lives outside the merge: drop the key
		}
		if newest.tombstone {
			if l.hasLiveOutside(e.key, a, b) {
				out = append(out, entry{key: e.key, tombstone: true})
				kept++
			} else {
				retired++ // tombstone + all older versions gone: key fully retired
			}
			continue
		}
		out = append(out, e)
	}
	r := &sstable{
		id:      l.nextID,
		entries: out,
		bytes:   len(out) * recordBytes,
		bloom:   make(map[int]bool, len(out)),
	}
	l.nextID++
	for _, e := range out {
		r.bloom[e.key] = true
	}
	return r, retired, kept
}

// newestVersion returns the newest entry for key and the id of the run
// holding it (0 = memtable), scanning newest-first.
func (l *lsm) newestVersion(key int) (entry, int) {
	if i := l.memtableIndex(key); i >= 0 {
		return l.memtable[i], 0
	}
	for _, r := range l.runs {
		if j := l.runIndex(r, key); j >= 0 {
			return r.entries[j], r.id
		}
	}
	return entry{}, -1
}

// hasLiveOutside reports whether a non-tombstone entry for key exists
// in the memtable or in a run other than a and b.
func (l *lsm) hasLiveOutside(key int, a, b *sstable) bool {
	if i := l.memtableIndex(key); i >= 0 && !l.memtable[i].tombstone {
		return true
	}
	for _, r := range l.runs {
		if r == a || r == b {
			continue
		}
		if j := l.runIndex(r, key); j >= 0 && !r.entries[j].tombstone {
			return true
		}
	}
	return false
}

func (l *lsm) storedBytes() int {
	n := 0
	for _, r := range l.runs {
		n += r.bytes
	}
	n += len(l.memtable) * recordBytes
	return n
}

// liveBytes counts one record per key whose newest version is live.
func (l *lsm) liveBytes() int {
	seen := map[int]bool{}
	live := 0
	mark := func(e entry) {
		if seen[e.key] {
			return
		}
		seen[e.key] = true
		if !e.tombstone {
			live++
		}
	}
	for _, e := range l.memtable {
		mark(e)
	}
	for _, r := range l.runs { // newest first
		for _, e := range r.entries {
			mark(e)
		}
	}
	return live * recordBytes
}

func main() {
	fmt.Println("=== LSM-tree demo: memtable -> SSTables -> compaction ===")
	l := newLSM(8) // auto-flush every 8 entries

	fmt.Println("\n-- Phase 1: 40 inserts (keys 0..39, value = key*10) --")
	for k := 0; k < 40; k++ {
		l.put(k, k*10, false)
	}

	fmt.Println("\n-- Phase 2: 10 updates (value = key*10 + 1) --")
	for _, k := range []int{0, 10, 20, 30, 2, 12, 22, 32, 4, 14} {
		l.put(k, k*10+1, false)
	}

	fmt.Println("\n-- Phase 3: 5 deletes (tombstones) --")
	for _, k := range []int{3, 7, 11, 15, 19} {
		l.delete(k)
	}
	l.flush() // push the tombstones into an SSTable so compaction can see them

	fmt.Println("\n-- Phase 4: 15 point reads (before compaction) --")
	for _, k := range []int{5, 15, 25, 35, 39, 0, 12, 32, 4, 14, 3, 11, 19, 40, 41} {
		v, ok, consulted := l.get(k)
		if ok {
			fmt.Printf("  Get(%d) -> %d   (%d run(s) consulted)\n", k, v, consulted)
		} else {
			fmt.Printf("  Get(%d) -> %s   (%d run(s) consulted)\n", k, l.describe(k), consulted)
		}
	}
	preReads, preConsulted, preNoBloom := l.reads, l.runsConsulted, l.runsConsultedNoBloom

	fmt.Println("\n-- Phase 5: compaction (merge the two smallest runs) --")
	before, beforeLive := l.storedBytes(), l.liveBytes()
	l.compact()
	after, afterLive := l.storedBytes(), l.liveBytes()
	fmt.Printf("  space: %d B stored / %d B live (%.2fx) before -> %d B stored / %d B live (%.2fx) after\n",
		before, beforeLive, float64(before)/float64(beforeLive),
		after, afterLive, float64(after)/float64(afterLive))

	fmt.Println("\n-- Phase 6: 3 point reads (after compaction) --")
	for _, k := range []int{3, 0, 7} {
		v, ok, consulted := l.get(k)
		if ok {
			fmt.Printf("  Get(%d) -> %d   (%d run(s) consulted)\n", k, v, consulted)
		} else {
			fmt.Printf("  Get(%d) -> %s   (%d run(s) consulted)\n", k, l.describe(k), consulted)
		}
	}

	fmt.Println("\n=== Amplification summary ===")
	userBytes := l.userWrites * recordBytes
	totalWritten := l.flushBytes + l.compactionBytes
	postReads := l.reads - preReads
	postConsulted := l.runsConsulted - preConsulted
	fmt.Printf("  user writes : %d records (%d B)\n", l.userWrites, userBytes)
	fmt.Printf("  disk writes : %d B flushes + %d B compaction = %d B total\n",
		l.flushBytes, l.compactionBytes, totalWritten)
	fmt.Printf("  %-34s %6.2fx  %s\n", "Write amplification",
		float64(totalWritten)/float64(userBytes),
		"compaction re-writes data; buys cheap sequential appends (write-heavy log: LSM pays write amp)")
	fmt.Printf("  %-34s %6.2fx  %s\n", "Read amplification (pre-compaction)",
		float64(preConsulted)/float64(preReads),
		"avg runs consulted per read; Bloom filters skip files that cannot contain the key")
	fmt.Printf("  %-34s %6.2fx  %s\n", "Read amplification (post-compaction)",
		float64(postConsulted)/float64(postReads),
		"fewer runs -> cheaper reads after merging")
	fmt.Printf("  %-34s %6.2fx  %s\n", "Read amplification (no Bloom, pre)",
		float64(preNoBloom)/float64(preReads),
		"naive engine scans every run until the key is found")
	fmt.Printf("  %-34s %6.2fx  %s\n", "Space amplification (post-compaction)",
		float64(after)/float64(afterLive),
		"obsolete versions + surviving tombstones await a later (major) compaction")
}
