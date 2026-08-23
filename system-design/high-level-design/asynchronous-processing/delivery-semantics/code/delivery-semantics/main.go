// delivery-semantics/main.go
//
// One demo, three scripted scenarios: the three event-delivery semantics on a
// tiny pipeline: producer -> broker (queue) -> consumer (side effect).
// The side effect is "charge a payment", so a delivery mistake shows up as a
// literal double charge. Scenarios:
//
//	A - At-most-once : broker removes the message BEFORE the consumer processes
//	                   it; crash between removal and processing -> LOSS, never
//	                   duplicated.
//	B - At-least-once: broker keeps the message until the consumer ACKs
//	                   (process THEN ack); crash between processing and acking
//	                   -> redelivery -> side effect applied TWICE (double charge).
//	C - Exactly-once : at-least-once delivery + idempotent consumer that dedups
//	                   by message id -> redelivered message skipped -> side
//	                   effect applied exactly once.
//
// Stdlib only, deterministic, finishes instantly. Run: cd code && go build ./... && go run ./delivery-semantics
package main

import "fmt"

// Message is one unit of work (a Kafka/RabbitMQ/SQS record in production);
// here a payment instruction so the side effect is easy to observe.
type Message struct {
	ID   string // stable unique id; doubles as the dedup key in scenario C
	Text string // human-readable payload, e.g. "$20 on card 4242"
}

// Broker is the queue: pollAMO removes up front (at-most-once); pollALO peeks
// until ack (at-least-once).
type Broker struct {
	queue []Message // messages currently held by the broker
}

// publish is what the producer does: drop a message into the queue.
func (b *Broker) publish(m Message) {
	b.queue = append(b.queue, m)
}

// pollAMO (at-most-once) removes the message from the queue up front, keeping
// NO copy: a consumer crash before processing loses it forever.
func (b *Broker) pollAMO() (Message, bool) {
	if len(b.queue) == 0 {
		return Message{}, false
	}
	m := b.queue[0]
	b.queue = b.queue[1:] // removed BEFORE the consumer processes it
	return m, true
}

// pollALO (at-least-once) hands a message to the consumer but KEEPS it in the
// queue (a peek) until the consumer acks; a crash leads to a redelivery.
func (b *Broker) pollALO() (Message, bool) {
	if len(b.queue) == 0 {
		return Message{}, false
	}
	return b.queue[0], true // peek: the message stays in b.queue
}

// ack removes an acknowledged message from the queue (at-least-once mode).
func (b *Broker) ack(id string) {
	for i, m := range b.queue {
		if m.ID == id {
			b.queue = append(b.queue[:i], b.queue[i+1:]...)
			return
		}
	}
}

// pendingIDs reports the ids still in the queue (what the broker can redeliver).
func (b *Broker) pendingIDs() []string {
	ids := make([]string, 0, len(b.queue))
	for _, m := range b.queue {
		ids = append(ids, m.ID)
	}
	return ids
}

// Consumer applies the side effect ("charge the payment"); in scenario C it
// also keeps a dedup set of processed ids, which makes it idempotent.
type Consumer struct {
	charged []string        // every side effect actually applied, in order
	dedup   map[string]bool // processed ids; nil in scenarios A and B
}

// process applies the side effect for m and reports whether one was applied.
// In idempotent mode (dedup != nil) an already-processed id is skipped.
func (c *Consumer) process(m Message) bool {
	if c.dedup != nil {
		if c.dedup[m.ID] { // dedup hit: this message was already charged
			return false
		}
		c.dedup[m.ID] = true // record BEFORE applying the side effect
	}
	c.charged = append(c.charged, m.ID)
	return true
}

// publishDemo publishes the same 3 payment messages in every scenario.
func publishDemo(b *Broker) {
	amounts := []string{"$10", "$20", "$30"}
	for i, amount := range amounts {
		b.publish(Message{ID: fmt.Sprintf("m%d", i+1), Text: amount + " on card 4242"})
	}
	fmt.Printf("Producer published 3 messages -> broker queue: %v\n", b.pendingIDs())
}

// roundTrip performs one normal poll -> process -> ack cycle (at-least-once).
func roundTrip(b *Broker, c *Consumer, step *int) {
	m, _ := b.pollALO()
	fmt.Printf("  [%d] broker -> consumer: %s (broker KEEPS it; queue: %v)\n", *step, m.ID, b.pendingIDs())
	*step++
	if c.process(m) {
		fmt.Printf("  [%d] consumer processes %s -> charge %s\n", *step, m.ID, m.Text)
	} else {
		fmt.Printf("  [%d] consumer finds %s in dedup set -> SKIPS the side effect\n", *step, m.ID)
	}
	*step++
	b.ack(m.ID)
	fmt.Printf("  [%d] consumer ACKs %s -> broker removes it (queue: %v)\n", *step, m.ID, b.pendingIDs())
	*step++
}

// Scenario A - at-most-once: a crash loses a message, never duplicates it.
func scenarioA() {
	fmt.Println("=== Scenario A: At-most-once delivery (fire and forget) ===")
	broker := &Broker{}
	consumer := &Consumer{} // dedup == nil: idempotency not needed here
	publishDemo(broker)

	step := 1
	// m1 and m2: normal round trips (in at-most-once, broker removal IS the ack).
	for i := 0; i < 2; i++ {
		m, _ := broker.pollAMO()
		fmt.Printf("  [%d] broker -> consumer: %s (broker REMOVED it up front; queue: %v)\n", step, m.ID, broker.pendingIDs())
		step++
		fmt.Printf("  [%d] consumer processes %s -> charge %s\n", step, m.ID, m.Text)
		step++
		consumer.process(m)
	}

	// m3: delivered (already removed from the queue) but the consumer CRASHES.
	m3, _ := broker.pollAMO()
	fmt.Printf("  [%d] broker -> consumer: %s (broker REMOVED it up front; queue: %v)\n", step, m3.ID, broker.pendingIDs())
	step++
	fmt.Printf("  [%d] consumer CRASHES (power loss) before processing %s\n", step, m3.ID)
	step++
	fmt.Printf("       broker queue is now empty: %v\n", broker.pendingIDs())
	fmt.Println("       The broker already treated m3 as delivered/acked, so nobody will")
	fmt.Println("       redeliver it: m3 is LOST even though it was never charged.")

	fmt.Printf("\n  Outcome: charged=%v  lost=%s  duplicates=none\n", consumer.charged, m3.ID)
	fmt.Println("  At-most-once guarantees NO duplicates (nothing is ever redelivered),")
	fmt.Println("  but it ACCEPTS loss: a crash between removal and processing means the")
	fmt.Print("  message is gone forever.\n\n")
}

// Scenario B - at-least-once, non-idempotent consumer: redelivery -> double charge.
func scenarioB() {
	fmt.Println("=== Scenario B: At-least-once delivery, non-idempotent consumer ===")
	broker := &Broker{}
	consumer := &Consumer{} // dedup == nil: NOT idempotent
	publishDemo(broker)

	step := 1
	roundTrip(broker, consumer, &step) // m1: normal round trip

	// m2: the consumer processes the message but CRASHES before acking.
	m2, _ := broker.pollALO()
	fmt.Printf("  [%d] broker -> consumer: %s (broker KEEPS it; queue: %v)\n", step, m2.ID, broker.pendingIDs())
	step++
	fmt.Printf("  [%d] consumer processes %s -> charge %s\n", step, m2.ID, m2.Text)
	step++
	consumer.process(m2)
	fmt.Printf("  [%d] consumer CRASHES before ACKing %s!\n", step, m2.ID)
	step++
	fmt.Printf("       broker never got the ack, so %s is STILL in the queue: %v\n", m2.ID, broker.pendingIDs())
	fmt.Print("       consumer restarts...\n\n")

	// m2 redelivery: the broker cannot know the side effect already ran.
	fmt.Printf("  [%d] broker REDELIVERS %s (no ack was ever received)\n", step, m2.ID)
	step++
	fmt.Printf("  [%d] consumer processes %s AGAIN -> charge %s  <-- DUPLICATE!\n", step, m2.ID, m2.Text)
	step++
	consumer.process(m2)
	broker.ack(m2.ID)
	fmt.Printf("  [%d] consumer ACKs %s -> broker removes it (queue: %v)\n", step, m2.ID, broker.pendingIDs())
	step++

	roundTrip(broker, consumer, &step) // m3: normal round trip

	fmt.Printf("\n  Outcome: charged=%v  <- m2 was charged TWICE (double charge!)\n", consumer.charged)
	fmt.Println("  At-least-once guarantees NO LOSS (m2 was redelivered), but a naive")
	fmt.Print("  consumer applies the same side effect once per delivery.\n\n")
}

// Scenario C - at-least-once + idempotent consumer: exactly-once effect.
func scenarioC() {
	fmt.Println("=== Scenario C: At-least-once + idempotent consumer (exactly-once effect) ===")
	broker := &Broker{}
	consumer := &Consumer{dedup: map[string]bool{}} // idempotent: remembers ids
	publishDemo(broker)

	step := 1
	roundTrip(broker, consumer, &step) // m1: normal round trip, m1 lands in dedup

	// m2: processed, then crash before ack - exactly the same failure as B.
	m2, _ := broker.pollALO()
	fmt.Printf("  [%d] broker -> consumer: %s (broker KEEPS it; queue: %v)\n", step, m2.ID, broker.pendingIDs())
	step++
	consumer.process(m2)
	fmt.Printf("  [%d] consumer processes %s -> charge %s (dedup: %v)\n", step, m2.ID, m2.Text, consumer.dedup)
	step++
	fmt.Printf("  [%d] consumer CRASHES before ACKing %s!\n", step, m2.ID)
	step++
	fmt.Printf("       broker still holds %s: %v\n", m2.ID, broker.pendingIDs())
	fmt.Print("       consumer restarts...\n\n")

	// m2 redelivery: this time the dedup set catches the duplicate.
	fmt.Printf("  [%d] broker REDELIVERS %s (no ack was ever received)\n", step, m2.ID)
	step++
	if consumer.process(m2) { // dedup hit -> false: side effect skipped
		fmt.Printf("  [%d] consumer processes %s -> charge %s\n", step, m2.ID, m2.Text)
	} else {
		fmt.Printf("  [%d] consumer finds %s in dedup set -> SKIPS the side effect\n", step, m2.ID)
	}
	step++
	broker.ack(m2.ID)
	fmt.Printf("  [%d] consumer ACKs %s -> broker removes it (queue: %v)\n", step, m2.ID, broker.pendingIDs())
	step++

	roundTrip(broker, consumer, &step) // m3: normal round trip, m3 lands in dedup

	fmt.Printf("\n  Outcome: charged=%v  <- every message charged EXACTLY once\n", consumer.charged)
	fmt.Println("  Delivery is still at-least-once (m2 WAS redelivered), but the")
	fmt.Print("  idempotent consumer makes the net effect exactly-once.\n\n")
}

// Summary: the three semantics side by side, plus the interview takeaway.
func summary() {
	fmt.Println("=== Summary: delivery semantics side by side ===")
	fmt.Printf("%-12s | %-8s | %-12s | %s\n", "semantics", "loss?", "duplicates?", "cost")
	fmt.Println("  ------------+----------+--------------+-------------------------------")
	fmt.Printf("%-12s | %-8s | %-12s | %s\n", "at-most-once", "YES", "never", "cheapest: fire-and-forget, no acks")
	fmt.Printf("%-12s | %-8s | %-12s | %s\n", "at-least-once", "no", "possible", "acks + redelivery; consumer must dedup")
	fmt.Printf("%-12s | %-8s | %-12s | %s\n", "exactly-once", "no", "no", "acks + idempotent consumer (dedup IDs)")
	fmt.Println()
	fmt.Println("  Interview takeaway:")
	fmt.Println("  exactly-once ≈ at-least-once delivery + idempotent consumer (dedup IDs);")
	fmt.Println("  true cross-system exactly-once needs atomicity (e.g., Kafka transactions).")
}

// main runs the three scenarios in a fixed order, then the summary table.
func main() {
	fmt.Print("EVENT DELIVERY SEMANTICS — producer -> broker -> consumer (side effect: charge payment)\n\n")
	scenarioA()
	scenarioB()
	scenarioC()
	summary()
}
