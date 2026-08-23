// Command tracing simulates ONE request flowing across service boundaries
// (A -> B -> C, with B also calling a cache and C calling a database) to show
// how distributed tracing reconstructs a request from Trace IDs, Span IDs and
// parent-child relationships. It prints the span tree (Jaeger-style), the
// propagation headers carried across each RPC hop, and the critical path —
// the longest root-to-leaf chain where the request's latency is spent.
package main

import (
	"fmt"
	"strings"
)

// Span is one unit of work in one service. All spans of a request share the
// same traceID; parentID links a span to the span that called it.
type Span struct {
	id         string
	traceID    string
	parentID   string // "" for the root span
	service    string
	op         string
	durationMS int
	children   []*Span
}

func (s *Span) add(child *Span) *Span {
	child.parentID = s.id
	s.children = append(s.children, child)
	return child
}

// chainTotal is the largest root-to-leaf duration sum starting at s —
// used to find the critical path.
func chainTotal(s *Span) int {
	best := 0
	for _, c := range s.children {
		if t := chainTotal(c); t > best {
			best = t
		}
	}
	return s.durationMS + best
}

// criticalPath walks from s down the child with the longest chain.
func criticalPath(s *Span) []*Span {
	path := []*Span{s}
	best := s
	for {
		var next *Span
		for _, c := range best.children {
			if next == nil || chainTotal(c) > chainTotal(next) {
				next = c
			}
		}
		if next == nil {
			break
		}
		path = append(path, next)
		best = next
	}
	return path
}

// spanID renders a deterministic 16-hex-character span id.
func spanID(n int) string { return fmt.Sprintf("%016x", n) }

func main() {
	const traceID = "4bf92f3577b34da6a3ce929d0e0e4736" // one trace = one request

	// Build the span tree for a single request (fixed, deterministic durations).
	next := 1
	newSpan := func(service, op string, durMS int) *Span {
		s := &Span{id: spanID(next), traceID: traceID, service: service, op: op, durationMS: durMS}
		next++
		return s
	}

	root := newSpan("api-gateway", "HandleRequest", 128)
	// A calls B; B calls a cache and C; C calls the database; A then serializes.
	b := root.add(newSpan("inventory", "CheckInventory", 80))
	b.add(newSpan("redis", "GetItem", 9))
	c := b.add(newSpan("catalog", "QueryCatalog", 63))
	c.add(newSpan("postgres", "SQLSelect", 55))
	root.add(newSpan("api-gateway", "SerializeResponse", 12))

	// 1. Print the span tree as an indented hierarchy.
	fmt.Println("== Span tree for trace", traceID, "==")
	var printTree func(s *Span, depth int)
	printTree = func(s *Span, depth int) {
		parent := "none"
		if s.parentID != "" {
			parent = s.parentID
		}
		fmt.Printf("%sspan %s service=%-11s op=%-17s dur=%dms parent=%s\n",
			strings.Repeat("  ", depth), s.id, s.service, s.op, s.durationMS, parent)
		for _, ch := range s.children {
			printTree(ch, depth+1)
		}
	}
	printTree(root, 0)

	// 2. Show how trace/span ids propagate across each RPC boundary
	//    (the W3C traceparent-style header the caller injects).
	fmt.Println()
	fmt.Println("== Propagation across RPC boundaries (header injected by caller) ==")
	var showHops func(s *Span, depth int)
	showHops = func(s *Span, depth int) {
		if s.parentID != "" {
			fmt.Printf("  %s -> %s:  traceparent: 00-%s-%s-01   (traceID + parent spanID)\n",
				strings.Repeat("  ", depth-1), s.service, s.traceID, s.parentID)
		}
		for _, ch := range s.children {
			showHops(ch, depth+1)
		}
	}
	showHops(root, 0)
	fmt.Println("  (every downstream service reads the header, creates its own span,")
	fmt.Println("   and forwards the same traceID — so the whole request stays one tree)")

	// 3. Identify and print the critical path.
	fmt.Println()
	fmt.Println("== Critical path (longest root-to-leaf chain) ==")
	path := criticalPath(root)
	total := 0
	for i, s := range path {
		arrow := "-> "
		if i == len(path)-1 {
			arrow = "   "
		}
		fmt.Printf("  %sservice=%-11s op=%-17s dur=%dms\n", arrow, s.service, s.op, s.durationMS)
		total += s.durationMS
	}
	fmt.Printf("  total on critical path: %dms  (the other chain A->SerializeResponse is only %dms)\n",
		total, root.durationMS+12)
	fmt.Println("  => this is where the request's latency is spent; optimizing here")
	fmt.Println("     (e.g. a faster SQL query, caching C's result) cuts end-to-end latency.")

	// 4. Summary.
	fmt.Println()
	fmt.Println("== Summary: how trace + span ids reconstruct a request ==")
	fmt.Println("- traceID  : identifies the WHOLE request (one id shared by every span).")
	fmt.Println("- spanID   : identifies ONE unit of work in ONE service.")
	fmt.Println("- parentSpanID : links each span to the span that called it -> a span TREE.")
	fmt.Println("- ids propagate via headers (e.g. W3C traceparent) across RPC boundaries,")
	fmt.Println("  so any service can look up 'everything that happened for this request'.")
	fmt.Println("- the critical path (longest chain) shows exactly where the latency went.")
	fmt.Println()
	fmt.Println("FINAL SUMMARY: tracing answers 'what happened to THIS request?' — the")
	fmt.Println("per-request counterpart to metrics, which only aggregate across requests.")
}
