// amqp-queue simulates RabbitMQ's model: a "smart broker" with per-message
// delivery state and a "dumb consumer" that just receives and acknowledges.
//
// KEY IDEAS DEMONSTRATED:
//  1. Smart broker: an exchange routes each published message to bound queues,
//     and the broker KEEPS per-message state (READY -> IN-FLIGHT -> ACKED).
//     An acked message is DELETED from the queue — consumed means gone.
//  2. Direct exchange: key K routes only to queues bound with exactly K.
//  3. At-least-once: until acked the broker keeps the message; a NACK or a
//     crash makes it REDELIVER. The consumer is dumb: no offsets, no replay.
//
// Run: go run ./amqp-queue
package main

import "fmt"

// --- smart broker: queues with per-message delivery state + direct exchange ---

// DeliveryState is the broker-side lifecycle of one message. The broker
// tracks this, not the consumer — the opposite of Kafka's broker.
type DeliveryState int

const (
	Ready    DeliveryState = iota // waiting to be handed to a consumer
	InFlight                      // handed out, waiting for ack/nack
	Acked                         // consumer confirmed -> DELETED from queue
)

// Message is one item in a queue; its lifecycle lives entirely in the broker.
type Message struct {
	ID    int    // broker-assigned, unique within the queue
	Body  string // the payload
	State DeliveryState
}

// Queue is a FIFO buffer with ack semantics: deliver -> (ack | nack -> retry).
type Queue struct {
	Name         string
	Messages     []*Message // pending + in-flight (acked ones are removed)
	NextID       int        // message id counter
	Deliveries   int        // total deliveries handed out (for the summary)
	Redeliveries int        // times a message was re-handed after a nack
}

// NewQueue creates an empty queue.
func NewQueue(name string) *Queue { return &Queue{Name: name} }

// Enqueue adds a message in Ready state (this is what exchange routing does).
func (q *Queue) Enqueue(body string) {
	q.Messages = append(q.Messages, &Message{ID: q.NextID, Body: body, State: Ready})
	q.NextID++
}

// Deliver hands the next Ready message to a consumer and marks it InFlight
// (RabbitMQ's basic.deliver). Not deleted yet — the smart broker holds state.
func (q *Queue) Deliver() (*Message, bool) {
	for _, m := range q.Messages {
		if m.State == Ready {
			m.State = InFlight
			q.Deliveries++
			return m, true
		}
	}
	return nil, false // nothing ready (all in-flight or already acked)
}

// Ack confirms processing; the broker DELETES the message — gone forever,
// never redeliverable or replayable (Kafka could replay it).
func (q *Queue) Ack(msgID int) {
	for _, m := range q.Messages {
		if m.ID == msgID {
			m.State = Acked
		}
	}
	q.compact()
}

// Nack rejects a message (or simulates a crash: requeue-on-unacked-timeout).
// Back to Ready, so the NEXT Deliver() hands it out again — at-least-once.
func (q *Queue) Nack(msgID int) {
	for _, m := range q.Messages {
		if m.ID == msgID {
			fmt.Printf("      -> broker: message %d was NACKed, requeuing for REDELIVERY\n", msgID)
			m.State = Ready
			q.Redeliveries++
		}
	}
}

// compact drops acked messages, mirroring RabbitMQ deleting acknowledged ones.
func (q *Queue) compact() {
	kept := q.Messages[:0]
	for _, m := range q.Messages {
		if m.State != Acked {
			kept = append(kept, m)
		}
	}
	q.Messages = kept
}

// Dump shows the broker-side view of a queue. Consumers never see this.
func (q *Queue) Dump() {
	if len(q.Messages) == 0 {
		fmt.Printf("  queue %q: EMPTY (all messages delivered and acked/deleted)\n", q.Name)
		return
	}
	fmt.Printf("  queue %q: %d message(s) still tracked by the broker:\n", q.Name, len(q.Messages))
	for _, m := range q.Messages {
		state := map[DeliveryState]string{Ready: "READY", InFlight: "IN-FLIGHT", Acked: "ACKED"}[m.State]
		fmt.Printf("    [id=%d state=%s] %q\n", m.ID, state, m.Body)
	}
}

// --- smart broker routing: the direct exchange ---

// Exchange routes each published message to every queue bound with the exact
// matching routing key (direct exchange).
type Exchange struct {
	// routing key -> queues bound with that key
	bindings map[string][]*Queue
}

// NewDirectExchange creates a direct exchange with no bindings yet.
func NewDirectExchange() *Exchange {
	return &Exchange{bindings: map[string][]*Queue{}}
}

// QueueBind binds a queue to a key: messages with that exact key route here.
func (x *Exchange) QueueBind(queue *Queue, key string) {
	x.bindings[key] = append(x.bindings[key], queue)
}

// Publish routes a message by key — the ONLY way messages enter a queue.
func (x *Exchange) Publish(key, body string) {
	fmt.Printf("publish: routing key %q -> %q\n", key, body)
	bound := x.bindings[key]
	if len(bound) == 0 {
		fmt.Printf("  (no queue bound to %q — message dropped by the broker)\n", key)
		return
	}
	for _, q := range bound {
		fmt.Printf("  route: %q matched queue %q\n", key, q.Name)
		q.Enqueue(body)
	}
}

// --- the dumb consumer: receive, then ack or nack ---

// Consumer is deliberately dumb: no offsets, no replay — just deliver -> ack.
type Consumer struct {
	Name string
}

// Work performs ONE sweep, delivering exactly the messages that were Ready at
// the start. A NACKed message returns to Ready, so it is REDELIVERED on the
// next Work() pass (like RabbitMQ requeuing) — finite and deterministic.
// nackIDs = ids this consumer "fails" on this pass.
func (c *Consumer) Work(q *Queue, nackIDs map[int]bool) {
	ready := 0 // snapshot of how many messages are ready at the start
	for _, m := range q.Messages {
		if m.State == Ready {
			ready++
		}
	}
	for i := 0; i < ready; i++ {
		m, ok := q.Deliver()
		if !ok {
			break // safety net (shouldn't happen given the count above)
		}
		fmt.Printf("  %s received [id=%d] %q (now IN-FLIGHT)\n", c.Name, m.ID, m.Body)
		if nackIDs[m.ID] {
			q.Nack(m.ID) // consumer "fails" -> broker redelivers in a later pass
		} else {
			q.Ack(m.ID) // consumer succeeds -> broker deletes the message
			fmt.Printf("      -> %s ACKed [id=%d]; broker DELETES it from the queue\n", c.Name, m.ID)
		}
	}
}

// --- demo ---

func main() {
	fmt.Println("== RABBITMQ MODEL: smart broker (direct exchange + ack semantics) + dumb consumer ==")
	fmt.Println()

	// 1. Topology: a direct exchange, two queues, two routing-key bindings.
	exchange := NewDirectExchange()
	orders := NewQueue("orders")
	cancellations := NewQueue("cancellations")
	exchange.QueueBind(orders, "order.created")          // only order.created -> orders
	exchange.QueueBind(cancellations, "order.cancelled") // only order.cancelled -> cancellations

	// 2. Publish with routing keys: each message goes ONLY to queues bound with its exact key.
	fmt.Println("Publishing through the direct exchange (routing by key):")
	exchange.Publish("order.created", "order-100 created")
	exchange.Publish("order.cancelled", "order-100 cancelled")
	exchange.Publish("order.created", "order-101 created")
	fmt.Println("Broker-side state right after publish (queues hold READY messages):")
	orders.Dump()
	cancellations.Dump()
	fmt.Println()

	// 3. Consume with ack semantics — consumer-A NACKs id=1 on purpose.
	fmt.Println("Consumers drain their queues (deliver -> ack/nack):")
	consumerA := Consumer{Name: "consumer-A (orders)"}
	consumerB := Consumer{Name: "consumer-B (cancellations)"}
	fmt.Println("  -- first pass --")
	consumerA.Work(orders, map[int]bool{1: true}) // nack id=1
	consumerB.Work(cancellations, nil)
	fmt.Println("  -- redelivery pass: the NACKed message comes back --")
	consumerA.Work(orders, nil) // this time everything gets acked
	fmt.Println()

	// 4. After all acks the queues are EMPTY: acked messages are DELETED — no replay.
	fmt.Println("Broker-side state after all messages acked (acked = deleted):")
	orders.Dump()
	cancellations.Dump()
	fmt.Println()

	// 5. Summary — the contrast with Kafka's commit-log model.
	fmt.Println("--- SUMMARY: smart broker, dumb consumer (RabbitMQ's queue model) ---")
	fmt.Println("  * Broker is SMART: it routes by key, tracks each message's state (READY -> IN-FLIGHT -> ACKED) and DELETES acked messages.")
	fmt.Printf("  * Queue %q: %d deliveries; redelivery count = %d (at-least-once after NACK).\n",
		orders.Name, orders.Deliveries, orders.Redeliveries)
	fmt.Println("  * Consumers are DUMB: no offsets, no replay — once acked, a message is gone; a late joiner cannot re-read past messages.")
	fmt.Println("  * A NACK/crash triggers broker-side REDELIVERY (requeue), which is how RabbitMQ guarantees at-least-once without consumer bookkeeping.")
	fmt.Println("  * Trade-off: per-message bookkeeping costs broker memory, and there is no replayability — unlike Kafka's append-only, replayable log.")
	fmt.Println()
	fmt.Println("FINAL: RabbitMQ's smart broker deletes a message once acked and redelivers on nack (at-least-once); Kafka's dumb broker never deletes, so consumers can replay history — that is the core contrast.")
}
