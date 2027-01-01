// Command wal demonstrates write-ahead logging for crash recovery —
// the technique that gives B+Tree engines (PostgreSQL, MySQL InnoDB)
// and LSM engines (RocksDB, Cassandra) durability: every committed
// mutation is appended to an append-only log and fsynced BEFORE the
// main store (buffer pool / memtable) is touched. After a crash the
// log is replayed to rebuild lost in-memory state.
//
// Record format on disk: [4-byte payload length][8-byte payload][4-byte crc32]
// The payload is a key + value (4 bytes each).
//
// The demo shows four scenarios:
//
//  1. crash before the memtable flush  -> WAL replay restores everything
//  2. torn tail (partial write)        -> length check detects it, prefix replayed
//  3. checksum corruption (bit rot)    -> crc32 detects it, prefix replayed
//  4. unsynced tail                    -> durability is bounded by the last fsync
//
// The log is written to a temp file (os.CreateTemp) which is removed on
// exit. Output is deterministic.
package main

import (
	"encoding/binary"
	"fmt"
	"hash/crc32"
	"os"
	"sort"
)

const (
	headerLen  = 4                               // big-endian payload length
	payloadLen = 8                               // 4-byte key + 4-byte value
	crcLen     = 4                               // crc32 checksum of the payload
	recordLen  = headerLen + payloadLen + crcLen // 16 bytes per record
)

type record struct {
	key   int
	value int
}

func (r record) payload() []byte {
	b := make([]byte, payloadLen)
	binary.BigEndian.PutUint32(b[0:4], uint32(r.key))
	binary.BigEndian.PutUint32(b[4:8], uint32(r.value))
	return b
}

// wal is an append-only log file. offset counts bytes appended;
// durable is the offset covered by the last fsync.
type wal struct {
	f       *os.File
	offset  int64
	durable int64
}

// append writes one record and returns its end offset.
func (w *wal) append(r record) (int64, error) {
	p := r.payload()
	var hdr [headerLen]byte
	binary.BigEndian.PutUint32(hdr[:], uint32(len(p)))
	if _, err := w.f.Write(hdr[:]); err != nil {
		return 0, err
	}
	if _, err := w.f.Write(p); err != nil {
		return 0, err
	}
	var crc [crcLen]byte
	binary.BigEndian.PutUint32(crc[:], crc32.ChecksumIEEE(p))
	if _, err := w.f.Write(crc[:]); err != nil {
		return 0, err
	}
	w.offset += int64(recordLen)
	return w.offset, nil
}

// fsync flushes the OS page cache to disk; only then is the log durable.
func (w *wal) fsync() error {
	if err := w.f.Sync(); err != nil {
		return err
	}
	w.durable = w.offset
	fmt.Printf("       [FSYNC] durable up to offset %d\n", w.durable)
	return nil
}

type recovery struct {
	records []record
	stopAt  int64
	reason  string // "" => clean end of log
}

// recover replays the log, stopping at the first torn or corrupt
// record. It returns the intact prefix and why it stopped. A torn tail
// is caught by the length check (fewer bytes on disk than the header
// claims); a full-length-but-damaged record is caught by the crc32.
func recover(f *os.File) recovery {
	data, err := os.ReadFile(f.Name())
	if err != nil {
		panic(err)
	}
	off := 0
	var recs []record
	for off+headerLen <= len(data) {
		ln := int(binary.BigEndian.Uint32(data[off : off+headerLen]))
		payloadStart := off + headerLen
		end := payloadStart + ln + crcLen
		if end > len(data) {
			return recovery{recs, int64(off), fmt.Sprintf(
				"TORN TAIL: record header at offset %d claims a %d-byte payload but only %d bytes remain (crash mid-append)",
				off, ln, len(data)-payloadStart)}
		}
		payload := data[payloadStart : payloadStart+ln]
		stored := binary.BigEndian.Uint32(data[payloadStart+ln : end])
		if crc32.ChecksumIEEE(payload) != stored {
			return recovery{recs, int64(off), fmt.Sprintf(
				"CORRUPT: crc32 mismatch at offset %d (payload was damaged after the write)", off)}
		}
		recs = append(recs, record{
			key:   int(binary.BigEndian.Uint32(payload[0:4])),
			value: int(binary.BigEndian.Uint32(payload[4:8])),
		})
		off = end
	}
	if off < len(data) {
		return recovery{recs, int64(off), fmt.Sprintf(
			"TORN TAIL: %d stray bytes after the last complete record", len(data)-off)}
	}
	return recovery{recs, int64(off), ""}
}

// store is the "main store" — an in-memory table whose durability comes
// entirely from the WAL. A real engine's buffer pool / memtable lives in
// memory and is rebuilt from the WAL after a crash.
type store struct {
	data map[int]int
}

func newStore() *store        { return &store{data: map[int]int{}} }
func (s *store) put(k, v int) { s.data[k] = v }
func (s *store) keys() []int {
	ks := make([]int, 0, len(s.data))
	for k := range s.data {
		ks = append(ks, k)
	}
	sort.Ints(ks) // deterministic output
	return ks
}

func keysOf(recs []record) []int {
	ks := make([]int, len(recs))
	for i, r := range recs {
		ks[i] = r.key
	}
	return ks
}

func newWALFile(dir, pattern string) *wal {
	f, err := os.CreateTemp(dir, pattern)
	if err != nil {
		panic(err)
	}
	return &wal{f: f}
}

func scenario1(dir string) {
	fmt.Println("\n--- Scenario 1: crash BEFORE the memtable flush; all records fsynced ---")
	w := newWALFile(dir, "wal-s1-*.log")
	defer os.Remove(w.f.Name())
	defer w.f.Close()

	for k := 1; k <= 5; k++ {
		off, _ := w.append(record{key: k, value: k * 100})
		fmt.Printf("  [WAL] append rec{key=%d,val=%d} -> offset %d\n", k, k*100, off)
	}
	w.fsync()
	fmt.Println("  [NOTE] 5 commits flushed with ONE fsync (group commit): durability at one disk sync per batch")
	fmt.Println("  [CRASH] process died BEFORE flushing the in-memory memtable to the store")

	// restart: fresh store, all in-memory state is gone
	st := newStore()
	res := recover(w.f)
	for _, r := range res.records {
		st.put(r.key, r.value) // replay the WAL
	}
	reason := res.reason
	if reason == "" {
		reason = "clean end of log"
	}
	fmt.Printf("  [RECOVERY] replayed %d record(s) from the WAL into a fresh store (reason: %s)\n",
		len(res.records), reason)
	fmt.Printf("  [RESULT] store holds keys %v — all 5 survive: durability comes from the WAL, not the store\n", st.keys())
}

func scenario2(dir string) {
	fmt.Println("\n--- Scenario 2: torn tail record (crash mid-append, no checksum written) ---")
	w := newWALFile(dir, "wal-s2-*.log")
	defer os.Remove(w.f.Name())
	defer w.f.Close()

	for k := 1; k <= 3; k++ {
		off, _ := w.append(record{key: k, value: k * 100})
		fmt.Printf("  [WAL] append rec{key=%d,val=%d} -> offset %d\n", k, k*100, off)
	}
	w.fsync()

	// simulate a crash mid-append: write a header claiming a 100-byte
	// payload, but only 8 bytes of payload make it to disk, then stop
	// (no checksum at all). No fsync: the bytes are already in the OS
	// page cache, which is all recovery needs to see them.
	hdr := make([]byte, headerLen)
	binary.BigEndian.PutUint32(hdr, 100)
	w.f.Write(hdr)
	w.f.Write(make([]byte, 8)) // partial payload: 8 of the claimed 100 bytes
	fmt.Println("  [CRASH] append of rec{key=4,...} torn: header written, payload cut short, no checksum")

	res := recover(w.f)
	fmt.Printf("  [RECOVERY] %s at offset %d\n", res.reason, res.stopAt)
	fmt.Printf("  [RESULT] replayed %d intact record(s) (keys %v); the torn record is discarded\n",
		len(res.records), keysOf(res.records))
}

func scenario3(dir string) {
	fmt.Println("\n--- Scenario 3: checksum corruption (damaged payload with a valid length) ---")
	w := newWALFile(dir, "wal-s3-*.log")
	defer os.Remove(w.f.Name())
	defer w.f.Close()

	for k := 1; k <= 3; k++ {
		off, _ := w.append(record{key: k, value: k * 100})
		fmt.Printf("  [WAL] append rec{key=%d,val=%d} -> offset %d\n", k, k*100, off)
	}
	w.fsync()

	// flip one byte inside record 3's payload (simulated bit rot).
	// Records are 16 bytes; record 3's payload starts at 2*16 + 4 = 36.
	data, _ := os.ReadFile(w.f.Name())
	data[36+1] ^= 0xFF
	os.WriteFile(w.f.Name(), data, 0o644)
	fmt.Println("  [CORRUPT] one byte of rec{key=3}'s payload flipped on disk (length still valid)")

	res := recover(w.f)
	fmt.Printf("  [RECOVERY] %s at offset %d\n", res.reason, res.stopAt)
	fmt.Printf("  [RESULT] replayed %d intact record(s) (keys %v); the corrupt record is discarded\n",
		len(res.records), keysOf(res.records))
}

func scenario4(dir string) {
	fmt.Println("\n--- Scenario 4: unsynced tail — durability is bounded by the last fsync ---")
	w := newWALFile(dir, "wal-s4-*.log")
	defer os.Remove(w.f.Name())
	defer w.f.Close()

	for k := 1; k <= 3; k++ {
		off, _ := w.append(record{key: k, value: k * 100})
		fmt.Printf("  [WAL] append rec{key=%d,val=%d} -> offset %d\n", k, k*100, off)
	}
	w.fsync()
	off4, _ := w.append(record{key: 4, value: 400})
	fmt.Printf("  [WAL] append rec{key=4,val=400} -> offset %d (NOT fsynced; sits in the OS page cache)\n", off4)
	fmt.Println("  [CRASH] power loss — the page cache may or may not have reached disk")

	// On restart, only bytes up to the last fsync are guaranteed.
	// Simulate the "may be lost" case by truncating at the fsync point.
	data, _ := os.ReadFile(w.f.Name())
	os.WriteFile(w.f.Name(), data[:w.durable], 0o644)
	res := recover(w.f)
	fmt.Printf("  [RECOVERY] replayed only the durable prefix (up to the last fsync, offset %d): %d record(s) (keys %v)\n",
		w.durable, len(res.records), keysOf(res.records))
	fmt.Println("  [RESULT] rec{key=4} may be lost — that is why group commit batches many commits into ONE fsync")
}

func main() {
	fmt.Println("=== WAL demo: write-ahead log crash recovery ===")
	fmt.Println("On-disk record: [4B length][8B payload: key+value][4B crc32] = 16 bytes/record")
	dir, err := os.MkdirTemp("", "wal-demo-")
	if err != nil {
		panic(err)
	}
	defer os.RemoveAll(dir)

	scenario1(dir)
	scenario2(dir)
	scenario3(dir)
	scenario4(dir)

	fmt.Println("\n=== Why a WAL? ===")
	fmt.Println("  * The main store (B+Tree pages / LSM memtable) is mutated lazily and batched,")
	fmt.Println("    so it cannot be fsynced per transaction.")
	fmt.Println("  * The WAL is a cheap sequential append; fsync once per batch (group commit).")
	fmt.Println("  * After a crash: replay the WAL -> lost in-memory state is rebuilt; torn or")
	fmt.Println("    corrupt tail records are detected by length checks + crc32 and skipped.")
}
