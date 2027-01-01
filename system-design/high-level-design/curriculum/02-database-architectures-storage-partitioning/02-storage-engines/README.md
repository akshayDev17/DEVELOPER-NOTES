# Storage Engines Under the Hood (B+ Trees vs LSM-Trees)

> **Objective**: Understand the byte-level layer under SQL/NoSQL query engines — page-based B+Tree indexes vs log-structured LSM-trees, write-ahead logging for crash safety, and the read/write/space amplification trade-offs that decide which engine fits which workload.

🔙 [Back to Phase 2](../README.md)

---

## Why storage engines matter

- The storage engine is the layer **under** the SQL/NoSQL query layer: it owns *how* rows/keys are laid out on disk, how they are found, and how they survive crashes. A SQL query is parsed and optimized above; the engine decides whether a lookup costs 1 page read or 10 file reads.
- Engine choice (not just SQL-vs-NoSQL) determines write throughput, point-lookup and range-scan cost, disk-space behavior, and compaction background load.
- **B+Tree-family** engines: PostgreSQL (heap + B-tree indexes), MySQL InnoDB (clustered B+Tree). Read-optimized.
- **LSM-family** engines: Cassandra, RocksDB, HBase, ScyllaDB, LevelDB (memtable + SSTables). Write-optimized.
- Interview framing: *"write-heavy ingest / append-heavy logs → LSM; read-heavy OLTP with range queries → B+Tree"* — and then justify it with amplification numbers.

---

<a name="b_tree"></a>## B-Tree / B+Tree (page-based, in-place updates)

**Structure**

- One **root** page → **internal** (branch) pages → **leaf** pages; every page holds **sorted keys**.
- **Branching factor / fanout** = max children per node (e.g., 4 KiB page ÷ ~32-byte entries ≈ 100+ fanout in practice; our demo uses order 4 to make splits visible).
- **B+Tree vs B-Tree**: in a B+Tree **data lives only in leaf pages**; internal pages hold only keys (separators). This maximizes fanout (more keys per page → shallower tree) and keeps internal pages pure routing.
- Leaf pages are chained into a **sorted doubly-linked list** → range scans and ORDER BY walk the leaf chain with no backtracking.

**High fanout → shallow tree**

- With fanout ~100, one level holds ~100 keys, two levels ~10⁴, three ~10⁶, four ~10⁸ → **millions of keys live at depth 3–4**.
- A point lookup is a root→leaf descent: **~height page reads** (3–4 disk reads for millions of rows), each a binary search within the page.
- Range scan cost ≈ descent + number of leaf pages touched (not proportional to the whole table).

**In-place updates**

- Inserts/updates **overwrite existing pages on disk**: read page → modify → write back (page is the I/O unit).
- Full leaf page → **split** into two half-full pages, **propagate the median key up** to the parent (parent may split recursively; root split grows the tree by one level — the tree grows *upward*).
- Underflow after deletes → **borrow** from a sibling, else **merge** two pages (demote a separator key down).
- Always balanced: every leaf sits at the same depth; tree height only changes at the root.

**Crash safety**

- Because pages are **mutated in place**, a torn page write would corrupt the tree → every committed change is first appended to a **write-ahead log (WAL / redo log)** and fsynced, *then* the page is dirtied.
- `fsync` ordering: WAL record hits disk **before** the commit is acknowledged; pages may be written back lazily.
- **Group commit**: batch N commits into one fsync → durability at ~1 disk sync per batch instead of per transaction.

**Index types**

<a name="clustered_index"></a>- **Clustered index** (InnoDB): table rows *are* the leaf pages of the primary-key B+Tree → PK lookup = 1 tree descent, no extra hop.
- **Secondary index**: leaf pages store (key → PK), so a secondary lookup is 2 descents (secondary → PK → row).
- **Covering index**: the index itself contains all columns the query needs → reads never touch the table heap at all.
- Optimized for **fast reads & range queries** (PostgreSQL B-tree, MySQL InnoDB). Read amp ≈ tree height; write amp comes from page splits + WAL writes.

### Analogy

A B+Tree is like a **phone book with a table of contents**: pages of sorted entries, an index page that tells you which block holds which range, and page-to-page links so you can flip forward through a section. Adding a new entry means occasionally splitting a page and updating the contents page; the book always stays sorted and balanced, and finding any name costs a fixed few page turns. An LSM, by contrast, is the "write a new note, sort the pile on the weekend" system below.

---

<a name="bloom_filter"></a>## LSM-Tree (Log-Structured Merge-Tree)

**Append-only philosophy**

- **Never overwrite** existing data. A write goes: **WAL first** (durability) → **memtable** (in-memory sorted structure — skiplist or red-black tree) → eventually flushed as an immutable **SSTable** (sorted string table).
- Writes are **sequential appends** → cheap, high-throughput, SSD-friendly (no random page I/O, no in-place page splits).
- **Updates** = write a *newer version* of the key; **deletes** = write a **tombstone** (delete marker) that shadows older versions. Old bytes stay on disk until compaction reclaims them.

**SSTable anatomy** — one immutable, sorted, ~64 KB–1 MB file:

```text
┌──────────────────────────────────────────────────┐
│ data block 0:  sorted (key, value) pairs         │
│ data block 1:  sorted (key, value) pairs         │
│ ...                                              │
│ index block:   [last key of block -> block offset]│  → binary search the index, read 1 block
│ Bloom filter:  bitset of the keys in this file   │  → "key may exist?" before any block read
│ footer:        pointers to index + bloom filter  │
└──────────────────────────────────────────────────┘
```

- A read is: check the **Bloom filter** (probabilistic: false positives possible, **never false negatives**) → if "may exist", binary-search the block index → read the one block.
- Immutable files are **always consistent** on disk: no torn-page problem; crash recovery never needs to repair an SSTable.

**Compaction**

- Background **merging of sorted runs** (k-way merge), newest version of each key wins; superseded versions and tombstones are dropped when safe.
- **Leveled** (RocksDB/LevelDB): fixed-size levels, run sizes grow 10× per level, files are continually merged upward → low write amp (~1–2× typical), more read amp (multiple levels) — better for reads/space.
- **Size-tiered** (Cassandra default): group similar-sized SSTables, merge when a tier fills → fewer files, higher write amp (re-writes more), better for write bursts.
- Compaction also **drops tombstones and obsolete versions** — this is what reclaims space; until then, space amp > 1.
- Trade-off knob: more aggressive compaction → less space/read amp but more write amp (and background I/O stealing from foreground).

**Read path**

- Check **memtable → L0 files (newest) → deeper levels (older)**, merging results; first (newest) hit wins.
- **Bloom filters skip most file reads** — a point read often touches 1 file instead of N.
- Reads are the weak spot: many runs → more files to check (read amp) unless Bloom filters and compaction keep the file count low.

- Optimized for **high-throughput append writes** (Cassandra, RocksDB, ScyllaDB, HBase, LevelDB).

### Analogy

An LSM is a **journalist's workflow**: write every note into a pocket notebook (memtable) as fast as it happens; when the notebook fills, file the pages into a folder (SSTable); every weekend, merge all folders into one master folder, keeping only the latest version of each story and shredding the deleted ones (compaction). Writing is instant; *finding* an old story may mean checking several folders — unless you keep a sticky-note index (Bloom filter) on each folder saying which names it definitely doesn't contain.

---

## The Three Amplifications

**Write amplification** — *bytes written to storage per byte of new user data*.

- LSM pays it via **compaction re-writing** merged runs (plus WAL + memtable flush writes); size-tiered pays more than leveled.
- B+Tree pays it via **page splits** (copying half a page's keys) + **WAL writes** for every commit.
- Intuition: 1 logical byte in → how many physical bytes hit disk over its lifetime?

**Read amplification** — *number of storage reads (files/pages) per logical read*.

- LSM pays it via **checking multiple files/levels** for one key (mitigated by Bloom filters); a naive engine scans every run.
- B+Tree pays **~tree height** page reads (3–4) per point lookup; range scans touch only the needed leaf pages.

**Space amplification** — *extra storage occupied vs logical data size*.

- LSM pays it via **obsolete versions + tombstones** sitting on disk until compaction; worst just before a major compaction.
- B+Tree pays it via **page fragmentation / under-filled pages** (~50% fill at steady state after splits and merges).

**The fundamental trade-off** — you **cannot minimize all three at once**; they trade against each other (more compaction cuts space/read amp but raises write amp; fewer files cuts read amp but raises write amp):

- **Write-heavy** workload (ingest, logs, metrics, queue-ish) → **LSM** (cheap appends; accept write amp).
- **Read-heavy + range scans** workload (OLTP, user-facing queries) → **B+Tree** (low read amp; accept write amp).
- Interview power move: quote the three amps and say *"it's a triangle — pick the workload, then pick which corner to sacrifice."*

### Analogy

The amplifications are the **three taxes** every engine pays: write amp is the *rent* (bytes you pay to store and re-store), read amp is the *search time* (steps to find something), space amp is the *storage of clutter* (old versions you haven't cleaned out). B+Tree keeps the room tidy and alphabetized (low space/read tax) but pays a movers' fee on every write; LSM writes a post-it and cleans up later (cheap writes, low rent on append) but pays the search-and-cleanup tax in reads and clutter. There is no engine with all three taxes at zero.

---

## Crash Recovery

**The WAL is the durability source for both designs**

- Rule: **WAL first, then mutate** — every committed change is appended to the log and fsynced before the main store (buffer pool page / memtable) is touched or the commit is acknowledged.
- After a crash, **replay the WAL** to rebuild in-memory state; recovery stops at the first torn/corrupt record (length check + per-record checksum, e.g., crc32) and replays only the intact prefix.
- Record format sketch (used by the `wal` demo): `[4B length][payload][4B crc32]`.

**LSM specifics**

- A crash loses **only the (replayable) memtable** — the WAL is replayed into a fresh memtable; nothing else is lost.
- **SSTables are immutable → always consistent**: no in-place corruption, no fsync needed per SSTable beyond the initial append.
- LSM crash recovery is therefore simple and fast.

**B+Tree specifics**

- Pages are mutated in place → a crash mid-write can tear a page; the **redo log (WAL)** replays committed changes and the engine may need to **redo/undo** (ARIES-style: log records with LSNs, write-ahead rule, restart recovery redoes committed and undoes uncommitted transactions).

**fsync semantics — durability vs throughput**

- `fsync` forces the OS page cache to disk; without it, an acknowledged write can vanish on power loss.
- Cost: a disk sync is ~milliseconds — far more expensive than the write itself → engines **batch** (group commit: N commits, one fsync) and use **durability knobs** (e.g., `synchronous_commit=off`, RocksDB WAL sync modes) to trade safety for throughput.
- The main store stays append-friendly/batched *because* the WAL already guarantees durability — the store is free to flush lazily.

### Analogy

The WAL is the **ship's logbook**: the captain writes every order into the log and signs it (fsync) *before* executing it. If the ship sinks and the crew's memory is lost, the logbook is replayed to reconstruct exactly what happened. A torn last page (crash mid-append) is detected by the checksum and ignored — you trust only the complete entries. The B+Tree mutates the ship's charts in place (dangerous mid-stroke), so the logbook is the only thing that can be trusted after a crash; the LSM's filed folders (SSTables) are written once and never edited, so only the notebook (memtable) ever needs rebuilding.

---

## Code Demos

All demos are Go stdlib-only (zero dependencies), deterministic (fixed seed data, sorted output, no time-of-day), and runnable from `code/`:

```bash
cd code
go run ./btree   # B+Tree: in-place page updates, splits, range scan
go run ./lsm     # LSM: memtable -> SSTables -> compaction + amplification counters
go run ./wal     # WAL: crash recovery, torn-record detection
```

- **`btree`** — a minimal in-memory B+Tree (order 4, max 3 keys/page). Seeds 30 keys in a fixed order and prints every **page split** (which key is promoted, `[GROW]` when the root splits), the full level-by-level tree structure with the sorted **leaf chain**, point lookups with their root→leaf **paths** (3–4 page reads), a `RangeScan(8,20)` that walks the leaf linked list, and an in-place `Update` contrasted with what an LSM would do (append a new version). Comments explain in-place semantics vs append-only.
- **`lsm`** — simulates the LSM write path: sorted memtable with auto-flush, immutable SSTables with simulated **Bloom filters**, **tombstones** for deletes, and a background **compaction** merging the two smallest runs (dropping superseded versions and retiring tombstones whose older values are all merged away). Instruments and prints **write / read / space amplification** for a fixed workload (40 inserts, 10 updates, 5 deletes, 15 reads, one compaction, 3 post-compaction reads), with and without Bloom filters, plus before/after space usage.
- **`wal`** — writes an append-only log (`os.CreateTemp`, auto-cleanup) of length-prefixed records with crc32 checksums, then demonstrates crash recovery: (1) crash before the memtable flush → WAL replay restores all 5 records; (2) **torn tail** (header claims 100 bytes, only 8 written) → detected, prefix replayed; (3) **checksum corruption** (bit flip with valid length) → detected by crc32, prefix replayed; (4) unsynced tail → durability bounded by the last fsync, motivating group commit.

---

# Appendix

- **Kleppmann, Martin** (2017). *Designing Data-Intensive Applications* — Chapter 3, "Storage and Retrieval" (B-Trees, LSM-trees, SSTables, the three amplifications). https://dataintensive.net/
- **Facebook RocksDB Wiki** (n.d.). *Write Amplification*. https://github.com/facebook/rocksdb/wiki/Write-Amplification
- **Facebook RocksDB Wiki** (n.d.). *Compaction*. https://github.com/facebook/rocksdb/wiki/Compaction
- **The PostgreSQL Global Development Group** (2025). *PostgreSQL Documentation: B-Tree Indexes*. https://www.postgresql.org/docs/current/btree.html
- **Oracle** (2024). *MySQL 8.0 Reference Manual: The InnoDB Storage Engine*. https://dev.mysql.com/doc/refman/8.0/en/innodb-storage-engine.html
- **Nasser, Hussein** (2019). *B-Trees vs LSM Trees* [video]. https://www.youtube.com/watch?v=UNpIZr2_3dM
- **O'Neil, Patrick; Cheng, Edward; Gawlick, Dieter; O'Neil, Elizabeth** (1996). *The Log-Structured Merge-Tree (LSM-tree)*. Acta Informatica 33, 351–385. https://www.cs.umb.edu/~poneil/lsmtree.pdf
- **Mohan, C.; Haderle, D.; Lindsay, B.; Pirahesh, H.; Schwarz, P.** (1992). *ARIES: A Transaction Recovery Method Supporting Fine-Granularity Locking and Partial Rollbacks Using Write-Ahead Logging*. ACM Transactions on Database Systems 17(1). https://dl.acm.org/doi/10.1145/128765.128770
- **Apache Software Foundation** (2025). *Apache Cassandra Documentation* — Storage engine & compaction architecture. https://cassandra.apache.org/doc/latest/
