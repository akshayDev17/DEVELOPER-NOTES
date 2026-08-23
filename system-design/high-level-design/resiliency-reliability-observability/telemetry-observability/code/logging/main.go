// Command logging contrasts unstructured (free-text) logs with structured
// (JSON) logs, then simulates a centralized log store: events from two
// services are ingested as JSON lines (like Logstash -> Elasticsearch) and
// queried the way you would in Kibana — filter by service, filter by level,
// aggregate error counts per service, and correlate every event that shares a
// request_id.
package main

import (
	"encoding/json"
	"fmt"
	"sort"
)

// LogEvent is a machine-readable log entry: structured fields, not prose.
type LogEvent struct {
	Timestamp string            `json:"timestamp"`
	Level     string            `json:"level"`
	Service   string            `json:"service"`
	RequestID string            `json:"request_id"`
	Message   string            `json:"message"`
	Fields    map[string]string `json:"fields,omitempty"`
}

// freeText renders the same event the way a naive text logger would —
// all context flattened into one human-readable string. (Field keys are
// sorted only so the demo output is deterministic; a real text logger does
// not sort, which is exactly one more reason it is hard to query.)
func (e LogEvent) freeText() string {
	keys := make([]string, 0, len(e.Fields))
	for k := range e.Fields {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	fields := ""
	for _, k := range keys {
		fields += fmt.Sprintf(" %s=%s", k, e.Fields[k])
	}
	return fmt.Sprintf("%s %s [%s] %s %s%s", e.Timestamp, e.Level, e.Service, e.RequestID, e.Message, fields)
}

// jsonLine renders the event as a single JSON line (what Logstash ships).
func (e LogEvent) jsonLine() string {
	b, err := json.Marshal(e)
	if err != nil {
		panic(err)
	}
	return string(b)
}

// LogStore is the "centralized index" — events are stored as parsed JSON
// documents so every field becomes a queryable key.
type LogStore struct {
	docs []LogEvent
}

func (s *LogStore) ingest(events ...LogEvent) {
	for _, e := range events {
		// Round-trip through JSON: marshal (Logstash output) -> unmarshal
		// (Elasticsearch index document). Machine-readable means lossless.
		var doc LogEvent
		if err := json.Unmarshal([]byte(e.jsonLine()), &doc); err != nil {
			panic(err)
		}
		s.docs = append(s.docs, doc)
	}
}

// --- the queries you would run in Kibana ---

func (s *LogStore) byService(service string) []LogEvent {
	var out []LogEvent
	for _, d := range s.docs {
		if d.Service == service {
			out = append(out, d)
		}
	}
	return out
}

func (s *LogStore) byLevel(level string) []LogEvent {
	var out []LogEvent
	for _, d := range s.docs {
		if d.Level == level {
			out = append(out, d)
		}
	}
	return out
}

func (s *LogStore) errorCountByService() map[string]int {
	counts := map[string]int{}
	for _, d := range s.docs {
		if d.Level == "error" {
			counts[d.Service]++
		}
	}
	return counts
}

func (s *LogStore) byRequestID(id string) []LogEvent {
	var out []LogEvent
	for _, d := range s.docs {
		if d.RequestID == id {
			out = append(out, d)
		}
	}
	// Timestamps are ISO-8601, so plain string sort == chronological order.
	sort.Slice(out, func(i, j int) bool { return out[i].Timestamp < out[j].Timestamp })
	return out
}

func main() {
	// 1. The SAME event, two ways: free-text vs structured JSON.
	ev := LogEvent{
		Timestamp: "2024-06-01T10:00:00.400Z", Level: "info", Service: "payments",
		RequestID: "req-0003", Message: "payment.authorized",
		Fields: map[string]string{"order_id": "ord-1003", "amount": "19.99", "card": "****4242"},
	}
	fmt.Println("== The same event, two formats ==")
	fmt.Println("(a) free-text log line:")
	fmt.Println("   ", ev.freeText())
	fmt.Println("(b) structured JSON log line:")
	fmt.Println("   ", ev.jsonLine())
	fmt.Println("   -> every field is now a key that a query engine can index and filter on,")
	fmt.Println("      with no fragile regex over prose.")

	// 2. Ingest a mixed stream from two services into the centralized store.
	store := &LogStore{}
	store.ingest(
		LogEvent{"2024-06-01T10:00:00.100Z", "info", "orders", "req-0001", "order.created",
			map[string]string{"order_id": "ord-1001", "user_id": "u-42"}},
		LogEvent{"2024-06-01T10:00:01.200Z", "debug", "orders", "req-0001", "stock.reserved",
			map[string]string{"order_id": "ord-1001", "sku": "SKU-9", "qty": "2"}},
		LogEvent{"2024-06-01T10:00:02.050Z", "warn", "orders", "req-0002", "payment.timeout_retry",
			map[string]string{"order_id": "ord-1002", "attempt": "2"}},
		LogEvent{"2024-06-01T10:00:03.000Z", "error", "orders", "req-0003", "inventory.unavailable",
			map[string]string{"order_id": "ord-1003", "sku": "SKU-11"}},
		LogEvent{"2024-06-01T10:00:00.400Z", "info", "payments", "req-0003", "payment.authorized",
			map[string]string{"order_id": "ord-1003", "amount": "19.99", "card": "****4242"}},
		LogEvent{"2024-06-01T10:00:00.500Z", "info", "payments", "req-0003", "payment.captured",
			map[string]string{"order_id": "ord-1003", "amount": "19.99"}},
		LogEvent{"2024-06-01T10:00:04.000Z", "error", "payments", "req-0004", "card.declined",
			map[string]string{"order_id": "ord-1004", "reason": "insufficient_funds"}},
		LogEvent{"2024-06-01T10:00:05.000Z", "warn", "payments", "req-0004", "charge.retry_scheduled",
			map[string]string{"order_id": "ord-1004", "attempt": "1"}},
		LogEvent{"2024-06-01T10:00:06.000Z", "error", "payments", "req-0005", "provider.timeout",
			map[string]string{"provider": "stripe", "attempt": "3"}},
		LogEvent{"2024-06-01T10:00:07.000Z", "info", "payments", "req-0006", "payment.authorized",
			map[string]string{"order_id": "ord-1006", "amount": "5.50"}},
		LogEvent{"2024-06-01T10:00:08.000Z", "debug", "orders", "req-0007", "order.updated",
			map[string]string{"order_id": "ord-1007", "status": "processing"}},
		LogEvent{"2024-06-01T10:00:09.000Z", "info", "payments", "req-0007", "refund.issued",
			map[string]string{"order_id": "ord-1007", "amount": "5.50"}},
	)
	fmt.Printf("\n== Centralized store: %d events ingested as JSON (2 services, 4 levels) ==\n",
		len(store.docs))

	// 3. Queries a text-file grep cannot do.
	fmt.Println("\n== Query 1: filter by service = 'payments' ==")
	pay := store.byService("payments")
	fmt.Printf("   %d matching events; first 3:\n", len(pay))
	for i, d := range pay {
		if i == 3 {
			break
		}
		fmt.Printf("   - %s %-5s %-8s %s\n", d.Timestamp, d.Level, d.Service, d.Message)
	}

	fmt.Println("\n== Query 2: filter by level = 'error' ==")
	for _, d := range store.byLevel("error") {
		fmt.Printf("   - %s %-8s %s\n", d.Timestamp, d.Service, d.Message)
	}

	fmt.Println("\n== Query 3: aggregate — error counts by service ==")
	for svc, n := range store.errorCountByService() {
		fmt.Printf("   %-8s: %d error(s)\n", svc, n)
	}

	fmt.Println("\n== Query 4: correlate — every event for request_id = 'req-0003' ==")
	for _, d := range store.byRequestID("req-0003") {
		fmt.Printf("   - %s %-5s %-8s %s\n", d.Timestamp, d.Level, d.Service, d.Message)
	}
	fmt.Println("   -> one request's full journey ACROSS services (orders + payments),")
	fmt.Println("      reconstructed in timestamp order from a single field.")

	// 4. Summary.
	fmt.Println()
	fmt.Println("== Summary: why structured beats text ==")
	fmt.Println("- grepping text files: match on substrings only; the field layout is a")
	fmt.Println("  convention in the author's head; ordering across files is manual;")
	fmt.Println("  correlating request_id across services means concatenating greps.")
	fmt.Println("- structured JSON: every event is a document with typed, queryable fields.")
	fmt.Println("  Centralized indexing (ELK: Logstash ingests/transforms, Elasticsearch")
	fmt.Println("  indexes/stores, Kibana searches/visualizes) gives you filter by level,")
	fmt.Println("  filter by service, error aggregation, and request_id correlation —")
	fmt.Println("  the queries shown above — with zero text parsing.")
	fmt.Println()
	fmt.Println("FINAL SUMMARY: logs are machine-readable EVENTS (timestamp, level, service,")
	fmt.Println("request_id, message, fields) so they can be centrally indexed and queried;")
	fmt.Println("free-text lines are only useful to a human staring at one file.")
}
