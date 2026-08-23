// Dead Letter Queue demo — bounded retries, then quarantine.
//
// Why it matters: a consumer that keeps failing on the same message blocks the
// main queue (head-of-line) or silently drops data. The DLQ pattern: retry a
// bounded number of times, then move the unprocessable ("poison") message to a
// dead letter queue where an operator can inspect and fix it, or a replay job
// can push it back — the main queue keeps flowing either way. (Pattern: Dead
// Letter Channel, "Enterprise Integration Patterns", Hohpe & Woolf, 2003.)
//
// Deterministic: a single consumer pulls messages FIFO from a buffered channel
// and processes them in order; retries are bounded to 3 attempts.
package main

import (
	"errors"
	"fmt"
	"strings"
	"sync"
)

const maxAttempts = 3

var errMalformed = errors.New("ErrMalformed")

type message struct {
	id      int
	payload string
}

// dlqEntry is what an operator sees when inspecting the dead letter queue:
// the original message, why it died, and how many attempts were made.
type dlqEntry struct {
	msg      message
	reason   string
	attempts int
}

// dlq is the dead letter queue (mutex-protected so the consumer can push while
// the inspector reads — belt and suspenders for a single-consumer demo).
type dlq struct {
	mu      sync.Mutex
	entries []dlqEntry
}

func (d *dlq) push(msg message, reason string, attempts int) {
	d.mu.Lock()
	d.entries = append(d.entries, dlqEntry{msg: msg, reason: reason, attempts: attempts})
	d.mu.Unlock()
}

// process simulates the consumer's handler.
//   - anything containing "poison" is malformed and can NEVER succeed;
//   - a "flaky" payload fails on attempts 1-2 and succeeds on attempt 3, to
//     show that bounded retries actually work for transient failures.
func process(msg message, attempt int) error {
	if strings.Contains(msg.payload, "poison") {
		return fmt.Errorf("%w: payload %q contains 'poison'", errMalformed, msg.payload)
	}
	if strings.HasPrefix(msg.payload, "flaky") && attempt < 3 {
		return errors.New("transient downstream failure")
	}
	return nil
}

func main() {
	jobs := make(chan message, 4) // the main queue: producer fills, consumer drains
	dead := &dlq{}

	var wg sync.WaitGroup

	// Producer: enqueue 2 good messages, 1 flaky, 1 poison; then close the queue.
	wg.Add(1)
	go func() {
		defer wg.Done()
		for _, m := range []message{
			{id: 1, payload: "order-123 created"},
			{id: 2, payload: "flaky-notification-42"},
			{id: 3, payload: "poison: {{{bad-json"},
			{id: 4, payload: "payment-456 confirmed"},
		} {
			jobs <- m
		}
		close(jobs)
	}()

	// Consumer: retry each message up to maxAttempts; on exhaustion move it to
	// the DLQ instead of blocking the queue or dropping it.
	wg.Add(1)
	go func() {
		defer wg.Done()
		processed, retried, poisoned := 0, 0, 0
		for msg := range jobs {
			var lastErr error
			succeeded := false
			for attempt := 1; attempt <= maxAttempts; attempt++ {
				lastErr = process(msg, attempt)
				if lastErr == nil {
					fmt.Printf("msg %d  %-26q processed OK (attempt %d)\n", msg.id, msg.payload, attempt)
					processed++
					if attempt > 1 {
						retried++
					}
					succeeded = true
					break
				}
				fmt.Printf("msg %d  %-26q attempt %d FAILED: %v\n", msg.id, msg.payload, attempt, lastErr)
			}
			if !succeeded {
				reason := fmt.Sprintf("poison after %d attempts: %v", maxAttempts, lastErr)
				dead.push(msg, reason, maxAttempts)
				fmt.Printf("msg %d  %-26q -> moved to DEAD LETTER QUEUE (%s)\n", msg.id, msg.payload, reason)
				poisoned++
			}
		}
		fmt.Printf("\nconsumer summary: processed=%d (retried=%d), poisoned->DLQ=%d\n", processed, retried, poisoned)
	}()

	wg.Wait() // join producer and consumer before inspecting the DLQ

	// Inspect the DLQ — what an operator / replay job would do.
	fmt.Println("\n=== inspect DLQ ===")
	dead.mu.Lock()
	if len(dead.entries) == 0 {
		fmt.Println("  (empty)")
	}
	for _, e := range dead.entries {
		fmt.Printf("  msg %d %-22q attempts=%d reason=%s\n", e.msg.id, e.msg.payload, e.attempts, e.reason)
	}
	dead.mu.Unlock()

	fmt.Println("\n--- summary ---")
	fmt.Println("good messages:   processed on attempt 1.")
	fmt.Println("flaky message:   failed twice, retried, processed on attempt 3 -> retries WORK.")
	fmt.Println("poison message:  3 attempts exhausted -> quarantined in the DLQ.")
	fmt.Println("DLQ value:       the main queue keeps flowing; the poison message is not lost,")
	fmt.Println("                 it waits for manual inspection/replay instead of blocking the")
	fmt.Println("                 queue or being silently dropped.")
}
