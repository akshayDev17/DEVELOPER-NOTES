// commit-log simulates Apache Kafka's model: a "dumb broker" that keeps an
// append-only commit log, and "smart consumers" that manage their own offsets.
//
// KEY IDEAS DEMONSTRATED:
//  1. The broker ONLY appends. It never deletes a message when someone reads
//     it, and it has no idea what "consumed" means. Reading is like reading a
//     file: it does not remove the bytes.
//  2. Offsets are per-partition. Parallelism in a consumer group is bounded
//     by the number of partitions: one partition is read by exactly one
//     consumer at a time (a 2-partition topic can serve at most 2 consumers).
//  3. Because the log is never destroyed by reading, ANY consumer can REPLAY
//     the entire history from offset 0. This is how Kafka enables reprocessing
//     (fix a bug, replay, re-derive state) that queue brokers cannot offer.
//
// Run: go run ./commit-log
package main

import "fmt"

// ---------------------------------------------------------------------------
// The "dumb broker": an append-only commit log for a topic with N partitions.
// ---------------------------------------------------------------------------

// Message is one record in the log. It is immutable once appended.
type Message struct {
	Partition int    // which partition this record was appended to
	Offset    int    // per-partition sequence number, assigned by the broker
	Body      string // the payload (in Kafka: the record's value)
}

// Log is the append-only distributed commit log for one topic.
// A real Kafka topic with N partitions is N independent logs; here we model
// each partition as its own slice. Nothing is ever removed from these slices.
type Log struct {
	Topic      string
	Partitions int
	// partition -> ordered messages. This is the ONLY state the broker has:
	// it is append-only and fully replayable.
	segments [][]Message
	// next offset to assign per partition (monotonic counters).
	nextOffsets []int
}

// NewLog creates an empty commit log for a topic with n partitions.
func NewLog(topic string, n int) *Log {
	return &Log{
		Topic:       topic,
		Partitions:  n,
		segments:    make([][]Message, n),
		nextOffsets: make([]int, n),
	}
}

// Append writes one message to the given partition and returns its offset.
// This is the ONLY write operation the broker exposes. It never mutates or
// deletes existing records — it strictly appends and bumps the offset counter.
func (l *Log) Append(partition int, body string) int {
	offset := l.nextOffsets[partition]
	l.segments[partition] = append(l.segments[partition], Message{
		Partition: partition,
		Offset:    offset,
		Body:      body,
	})
	l.nextOffsets[partition]++
	return offset
}

// Read returns the message at (partition, offset) WITHOUT removing it.
// A real consumer does this via the fetch API; the record stays in the log.
func (l *Log) Read(partition, offset int) (Message, bool) {
	if partition < 0 || partition >= l.Partitions {
		return Message{}, false
	}
	if offset < 0 || offset >= len(l.segments[partition]) {
		return Message{}, false
	}
	return l.segments[partition][offset], true
}

// PartitionLen returns how many messages are currently in a partition.
// This is what the broker reports as "end offset" — it only ever grows.
func (l *Log) PartitionLen(partition int) int {
	return len(l.segments[partition])
}

// Dump prints the full contents of the log. Because the log is append-only,
// this output is identical before and after any consumer reads — reading
// never destroys data. This is the heart of the Kafka model.
func (l *Log) Dump() {
	fmt.Printf("Commit log for topic %q (%d partitions), current contents:\n", l.Topic, l.Partitions)
	for p := 0; p < l.Partitions; p++ {
		fmt.Printf("  partition %d [%d records]:\n", p, len(l.segments[p]))
		for _, m := range l.segments[p] {
			fmt.Printf("    (partition=%d, offset=%d) %q\n", m.Partition, m.Offset, m.Body)
		}
	}
}

// ---------------------------------------------------------------------------
// The "smart consumer": a consumer in a group. It is the consumer's job to
// remember which offset it has read up to — the broker stores nothing about
// consumer progress. This is the opposite of RabbitMQ, where the broker
// tracks delivery state per message.
// ---------------------------------------------------------------------------

// Consumer belongs to a group. It owns (is assigned) one partition and keeps
// its OWN read position in that partition.
type Consumer struct {
	Name      string // e.g. "consumer-1"
	Partition int    // the single partition assigned to it (group assignment)
	Offset    int    // its OWN next offset to read — consumer-side state!
	ReadCount int    // how many messages it has read (for the summary)
}

// NewConsumer creates a consumer that the group has assigned to one partition.
func NewConsumer(name string, partition int) *Consumer {
	return &Consumer{Name: name, Partition: partition}
}

// ReadNext fetches the next message from its assigned partition and advances
// its own offset. The message REMAINS in the log (no broker-side deletion).
// In real Kafka this would be a fetch request followed by the consumer
// committing its new offset to the group coordinator — still consumer-driven.
func (c *Consumer) ReadNext(l *Log) (Message, bool) {
	m, ok := l.Read(c.Partition, c.Offset)
	if !ok {
		return Message{}, false // caught up: nothing more in this partition
	}
	c.Offset++    // smart consumer: it advances its own position
	c.ReadCount++ // only this consumer knows how far it has gotten
	return m, true
}

// CatchUp reads everything the consumer's partition contains so far.
// Used by the original group to drain the log, and by the late joiner to
// REPLAY the entire history from offset 0.
func (c *Consumer) CatchUp(l *Log) {
	for {
		m, ok := c.ReadNext(l)
		if !ok {
			break
		}
		fmt.Printf("    %s read (partition=%d, offset=%d): %q\n",
			c.Name, m.Partition, m.Offset, m.Body)
	}
	fmt.Printf("    %s is now caught up; its own offset is at %d (end of partition %d).\n",
		c.Name, c.Offset, c.Partition)
}

// ---------------------------------------------------------------------------
// Demo
// ---------------------------------------------------------------------------

func main() {
	// 1. Producers append to a 2-partition topic. Only the broker appends;
	//    nothing here can ever delete or overwrite a record.
	log := NewLog("orders", 2)

	log.Append(0, "order-1: created")          // offset 0 in partition 0
	log.Append(1, "order-2: created")          // offset 0 in partition 1
	log.Append(0, "order-1: payment captured") // offset 1 in partition 0
	log.Append(1, "order-2: payment captured") // offset 1 in partition 1
	log.Append(0, "order-1: shipped")          // offset 2 in partition 0
	log.Append(1, "order-2: cancelled")        // offset 2 in partition 1
	log.Append(0, "order-3: created")          // offset 3 in partition 0

	fmt.Println("== KAFKA MODEL: dumb broker (append-only commit log) + smart consumers ==")
	fmt.Println()
	log.Dump()
	fmt.Println()

	// 2. A consumer group of 2 consumers joins. Partition assignment gives
	//    each consumer exactly one partition (round-robin). Parallelism in a
	//    group == number of partitions: 2 consumers, 2 partitions, full fan-out.
	fmt.Println("Consumer group 'order-service' (2 consumers) joins; partition assignment:")
	group := []*Consumer{
		NewConsumer("consumer-1", 0),
		NewConsumer("consumer-2", 1),
	}
	for _, c := range group {
		fmt.Printf("  %s -> partition %d (starts at its own offset %d)\n",
			c.Name, c.Partition, c.Offset)
	}
	fmt.Println()

	// Each consumer drains ITS partition. Note that no message is deleted:
	// the broker never observed a "consume"; it only ever served fetches.
	fmt.Println("Consumers drain their assigned partitions (each tracks its own offset):")
	for _, c := range group {
		c.CatchUp(log)
	}
	fmt.Println()

	// 3. REPLAYABILITY. The broker is just a log — reading changed nothing.
	//    A brand-new consumer joins the group later (maybe after a bug fix)
	//    and replays the ENTIRE log from offset 0. A queue broker (RabbitMQ)
	//    cannot do this: its messages were deleted upon delivery.
	fmt.Println("A brand-new consumer joins LATER and replays the ENTIRE log from offset 0:")
	late := NewConsumer("consumer-3 (late joiner)", 0)
	late.CatchUp(log)
	fmt.Println("  consumer-3 then re-reads partition 1 too (a replay is just a fetch):")
	late.Partition = 1
	late.Offset = 0
	late.CatchUp(log)
	fmt.Println()

	// 4. Summary — the "dumb broker, smart consumer" trade-off in one screen.
	fmt.Println("--- SUMMARY: dumb broker, smart consumer (Kafka's commit-log model) ---")
	fmt.Printf("  * Broker is DUMB: it only appends (%d records appended, none deleted).\n",
		log.PartitionLen(0)+log.PartitionLen(1))
	fmt.Println("  * Broker stores NO consumer state: it never knows who consumed what.")
	fmt.Println("  * Consumers are SMART: each tracks its own offset, so a consumer can")
	fmt.Println("    rewind and REPLAY any prefix of the log — full replayability.")
	fmt.Printf("  * Parallelism in a group = number of partitions (%d), because one\n",
		log.Partitions)
	fmt.Println("    partition is read by at most one consumer at a time.")
	fmt.Println("  * Downside: replaying means re-processing, so consumers must be")
	fmt.Println("    idempotent — at-least-once is the default guarantee.")
	fmt.Println()
	fmt.Println("FINAL: Kafka trades per-message broker-side bookkeeping for an append-only, replayable log; the consumer pays with offset bookkeeping, and gains replay + partition-scaled parallelism.")
}
