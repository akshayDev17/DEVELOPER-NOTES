// Command: go run ./cdc
//
// Change Data Capture (CDC), simulated on a database write-ahead log.
//
// The idea: instead of an application writing to BOTH the database and the
// search index (dual writes — fragile, easy to desync), the database itself
// emits an authoritative, ordered stream of every change.  Here the
// "database" appends every mutation to an in-memory WAL (write-ahead log)
// as it applies it.  A Debezium-style connector TAILS the WAL — reads new
// entries in order, from a remembered offset — and publishes change events
// {op, key, before, after}.  A downstream consumer applies those events to
// a denormalized search index, so the index stays in sync with the database
// WITHOUT dual writes and WITHOUT polling the tables.
package main

import (
	"fmt"
	"sort"
)

// Product is one row in the database table we are watching.
type Product struct {
	ID    string
	Name  string
	Price int
}

// describe renders a product payload for printing ("-" when nil).
func describe(p *Product) string {
	if p == nil {
		return "-"
	}
	return fmt.Sprintf("{id:%s name:%q price:%d}", p.ID, p.Name, p.Price)
}

// ---------------------------------------------------------------------------
// 1. The database: applies mutations AND records them in the WAL
// ---------------------------------------------------------------------------

// WalEntry is one record in the write-ahead log: the mutation, its primary
// key, and the before/after row payloads.  The WAL is append-only and
// strictly ordered by Seq — this models the transaction log that real
// databases (PostgreSQL, MySQL, MongoDB, ...) maintain on disk.
type WalEntry struct {
	Seq    int      // global, strictly increasing order
	Op     string   // "INSERT" | "UPDATE" | "DELETE"
	Key    string   // primary key of the touched row
	Before *Product // row image before the change (nil for INSERT)
	After  *Product // row image after  the change (nil for DELETE)
}

// Database owns a small "products" table plus its WAL.  Every mutation is
// written to the WAL FIRST (hence "write-ahead"), then applied to the table.
type Database struct {
	Products map[string]Product
	WAL      []WalEntry
	seq      int // next WAL sequence number
}

func newDatabase() *Database {
	return &Database{Products: map[string]Product{}}
}

// appendWal records the mutation in the WAL with the next sequence number.
func (db *Database) appendWal(entry WalEntry) {
	entry.Seq = db.seq
	db.seq++
	db.WAL = append(db.WAL, entry)
}

// Insert adds a new row (after image only — there is no before).
func (db *Database) insert(p Product) {
	db.appendWal(WalEntry{Op: "INSERT", Key: p.ID, After: &p})
	db.Products[p.ID] = p
}

// Update replaces an existing row, capturing the before image from the table
// so the WAL record carries both the old and the new payload.
func (db *Database) update(p Product) {
	before := db.Products[p.ID] // (demo rows always exist before an update)
	db.appendWal(WalEntry{Op: "UPDATE", Key: p.ID, Before: &before, After: &p})
	db.Products[p.ID] = p
}

// Delete removes a row, capturing its before image for the WAL.
func (db *Database) delete(id string) {
	before := db.Products[id]
	db.appendWal(WalEntry{Op: "DELETE", Key: id, Before: &before})
	delete(db.Products, id)
}

// ---------------------------------------------------------------------------
// 2. Debezium-style connector: tails the WAL, publishes change events
// ---------------------------------------------------------------------------

// ChangeEvent is the CDC record published to the downstream.  In real life
// this becomes one message on a Kafka topic per WAL entry, in order.
type ChangeEvent struct {
	Op     string
	Key    string
	Before *Product
	After  *Product
}

// CDCConnector tails the WAL.  It remembers the offset of the last entry it
// published (like Debezium's committed LSN/binlog position), so it only
// ever reads NEW entries, in order, and can resume without re-reading.
type CDCConnector struct {
	db     *Database
	offset int // index of the next unread WAL entry
}

// Next returns the next unpublished change event, or nil when caught up.
// In production this call would BLOCK until a new entry lands; here the
// demo drives it explicitly after each batch of mutations.
func (c *CDCConnector) Next() *ChangeEvent {
	if c.offset >= len(c.db.WAL) {
		return nil // caught up
	}
	entry := c.db.WAL[c.offset]
	c.offset++
	return &ChangeEvent{Op: entry.Op, Key: entry.Key, Before: entry.Before, After: entry.After}
}

// ---------------------------------------------------------------------------
// 3. Downstream consumer: applies change events to a search index
// ---------------------------------------------------------------------------

// SearchIndex is a denormalized document store (think Elasticsearch) built
// exclusively from CDC events: INSERT adds a doc, UPDATE replaces it,
// DELETE removes it.
type SearchIndex struct {
	Docs map[string]Product
}

func newSearchIndex() *SearchIndex {
	return &SearchIndex{Docs: map[string]Product{}}
}

// apply folds one change event into the index.
func (idx *SearchIndex) apply(ev ChangeEvent) {
	switch ev.Op {
	case "INSERT", "UPDATE":
		idx.Docs[ev.Key] = *ev.After // upsert the after image
	case "DELETE":
		delete(idx.Docs, ev.Key)
	}
}

// drain pulls every pending event from the connector, prints it and applies
// it to the index; returns how many events were emitted.
func drain(c *CDCConnector, idx *SearchIndex) int {
	n := 0
	for {
		ev := c.Next()
		if ev == nil {
			break
		}
		fmt.Printf("  change {op:%-6s key:%-2s before:%-30s after:%s}\n",
			ev.Op, ev.Key, describe(ev.Before), describe(ev.After))
		idx.apply(*ev)
		n++
	}
	return n
}

// ---------------------------------------------------------------------------
// 4. The demo
// ---------------------------------------------------------------------------

func main() {
	fmt.Println("=== Change Data Capture (CDC): WAL -> connector -> search index ===")

	// Run a few row mutations on the "products" table.
	db := newDatabase()
	fmt.Println("\n--- Database mutations ---")
	db.insert(Product{ID: "p1", Name: "Laptop", Price: 999})
	fmt.Println("  INSERT p1 Laptop $999")
	db.insert(Product{ID: "p2", Name: "Mouse", Price: 25})
	fmt.Println("  INSERT p2 Mouse  $25")
	db.update(Product{ID: "p1", Name: "Laptop", Price: 899})
	fmt.Println("  UPDATE p1 Laptop price 999 -> 899")
	db.delete("p2")
	fmt.Println("  DELETE p2 Mouse")

	// Show the WAL: every mutation, in order, with before/after payloads.
	fmt.Println("\n--- Write-ahead log (WAL) ---")
	for _, w := range db.WAL {
		fmt.Printf("  [%d] %-6s key=%-2s before=%s after=%s\n",
			w.Seq, w.Op, w.Key, describe(w.Before), describe(w.After))
	}

	// The connector tails the WAL from position 0 and emits every entry in
	// order; the consumer applies each event to the search index.
	connector := &CDCConnector{db: db}
	index := newSearchIndex()

	fmt.Println("\n--- CDC connector tails the WAL (emits all 4 entries in order) ---")
	n := drain(connector, index)
	fmt.Printf("  emitted %d change events, offset now %d (caught up)\n", n, connector.offset)

	// Demonstrate the TAIL: start a second connector AFTER the mutations.
	// Its offset begins at the current WAL position, so a new mutation is
	// picked up as a fresh event without re-reading the old ones.
	fmt.Println("\n--- The tail: a connector started late sees only NEW entries ---")
	lateConnector := &CDCConnector{db: db, offset: len(db.WAL)} // start at the tail
	db.insert(Product{ID: "p3", Name: "Keyboard", Price: 45})
	fmt.Println("  (db) INSERT p3 Keyboard $45")
	n = drain(lateConnector, index)
	fmt.Printf("  late connector emitted %d event(s): only the new INSERT\n", n)

	// Final state of the denormalized index (sorted for deterministic output).
	fmt.Println("\n--- Final search index (built only from CDC events) ---")
	keys := make([]string, 0, len(index.Docs))
	for k := range index.Docs {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	for _, k := range keys {
		doc := index.Docs[k] // map values are not addressable — copy first
		fmt.Printf("  %s\n", describe(&doc))
	}
	fmt.Printf("  (%d doc(s); in sync with the database — no dual writes, no polling)\n",
		len(index.Docs))

	// Summary of the pattern.
	fmt.Println("\n=== Summary ===")
	fmt.Println("CDC: the database WAL is the authoritative, ordered change stream.")
	fmt.Println("A Debezium-style connector tails it and publishes {op,key,before,after} events.")
	fmt.Println("Downstreams (search indexes, caches, data lakes) consume those events and")
	fmt.Println("stay in sync WITHOUT dual writes and WITHOUT polling the tables.")
	fmt.Println("Debezium is the standard open-source tool: it turns database transaction")
	fmt.Println("logs into Kafka topics that any consumer can replay.")
	fmt.Println("FINAL LINE: capture the change once from the WAL, and every downstream")
	fmt.Println("replays the same ordered stream.")
}
