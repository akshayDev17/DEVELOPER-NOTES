// Command api-gateway simulates a request flowing through an API gateway
// (the "front door" / reverse proxy) into backend services.
//
// The gateway applies these stages, in order:
//
//  1. SSL/TLS termination (concept) -- the gateway holds the certificate
//     and decrypts; backends stay on plain HTTP inside the private network.
//  2. Authentication .......... invalid/absent token -> 401
//  3. Rate limiting ........... a token bucket per client -> 429 when the
//     bucket is exhausted
//  4. Routing ................. path prefix -> service (/users -> user
//     service, /orders -> order service, ...)
//  5. Load balancing .......... round-robin across a service's instances
//
// An API gateway is a REVERSE PROXY (like Nginx, Envoy or Kong) with
// application-level features: clients talk to one endpoint, and the gateway
// terminates TLS, enforces policies, and forwards to backend services.
//
// Deterministic, stdlib-only, virtual time. Run:  go run ./api-gateway
package main

import (
	"fmt"
	"math"
	"strings"
)

// ---------------------------------------------------------------------------
// Token bucket rate limiter (per client)
// ---------------------------------------------------------------------------

// TokenBucket allows a burst of `capacity` requests, then refills at `rate`
// tokens per virtual time unit. allow() refills first, then consumes one
// token if available.
type TokenBucket struct {
	capacity float64 // max tokens the bucket can hold
	tokens   float64 // currently available tokens
	rate     float64 // refill rate: tokens per virtual time unit
	last     int     // virtual time of the last refill
}

// newTokenBucket returns a full bucket (burst available immediately).
func newTokenBucket(capacity, rate float64) *TokenBucket {
	return &TokenBucket{capacity: capacity, tokens: capacity, rate: rate}
}

// allow reports whether one request may pass at virtual time now.
func (b *TokenBucket) allow(now int) bool {
	// Refill first: add elapsed*rate tokens, capped at the bucket capacity.
	elapsed := now - b.last
	b.tokens = math.Min(b.capacity, b.tokens+float64(elapsed)*b.rate)
	b.last = now
	if b.tokens >= 1 {
		b.tokens--
		return true
	}
	return false
}

// ---------------------------------------------------------------------------
// The gateway
// ---------------------------------------------------------------------------

// Backend names one instance of a service.
type Backend struct {
	service  string // logical service (routing target)
	instance string // concrete instance (load-balancing target)
}

// Gateway holds the routing table, valid tokens, and per-client buckets.
// It plays the reverse-proxy role: every client request lands here first.
type Gateway struct {
	validTokens map[string]bool         // token -> valid?
	buckets     map[string]*TokenBucket // client -> rate limiter
	routes      map[string][]Backend    // path prefix -> instances
	rrIndex     map[string]int          // prefix -> next instance index
}

// newGateway builds the gateway with a hardcoded config, mimicking the
// YAML/JSON config files of Nginx, Envoy or Kong.
func newGateway() *Gateway {
	return &Gateway{
		validTokens: map[string]bool{
			"token-abc-123": true, // valid client token
			"token-xyz-789": true, // valid client token
		},
		buckets: map[string]*TokenBucket{},
		routes: map[string][]Backend{
			// user-service has TWO instances so round-robin is visible.
			"/users": {
				{service: "user-service", instance: "user-svc-1"},
				{service: "user-service", instance: "user-svc-2"},
			},
			"/orders":   {{service: "order-service", instance: "order-svc-1"}},
			"/payments": {{service: "payment-service", instance: "payment-svc-1"}},
		},
		rrIndex: map[string]int{},
	}
}

// clientRequest is one scripted HTTP request reaching the gateway.
type clientRequest struct {
	client string // client id (used for the rate-limit bucket)
	at     int    // virtual arrival time
	method string // HTTP verb (pass-through; routing is path-based)
	path   string // request path
	token  string // bearer token for auth
}

// trace is the per-request log line produced by the gateway.
type trace struct {
	auth    string // OK | FAIL
	rate    string // OK | REJECTED
	route   string // matched service or "no route"
	backend string // chosen instance
	status  int    // final HTTP status code
}

// handle runs one request through the gateway pipeline:
// auth -> rate limit -> route -> load-balance -> forward.
func (g *Gateway) handle(r clientRequest) trace {
	// --- Stage 1: authentication -------------------------------------
	if !g.validTokens[r.token] {
		// Bad token: rejected before any rate limiting or routing.
		return trace{auth: "FAIL", status: 401}
	}

	// --- Stage 2: rate limiting (per client) --------------------------
	bucket := g.buckets[r.client]
	if bucket == nil { // first request from this client -> fresh bucket
		bucket = newTokenBucket(5, 0.1) // burst 5, refill 1 per 10 units
		g.buckets[r.client] = bucket
	}
	if !bucket.allow(r.at) {
		// Bucket exhausted: HTTP 429 Too Many Requests.
		return trace{auth: "OK", rate: "REJECTED", status: 429}
	}

	// --- Stage 3: routing by path prefix ------------------------------
	// Longest-prefix matching in miniature: check every known prefix.
	var instances []Backend
	prefix := ""
	for p, insts := range g.routes {
		if strings.HasPrefix(r.path, p) && len(p) > len(prefix) {
			instances, prefix = insts, p
		}
	}
	if instances == nil {
		// No route matched: HTTP 404 (after auth + rate check).
		return trace{auth: "OK", rate: "OK", route: "no route", status: 404}
	}

	// --- Stage 4: load balancing (round-robin) ------------------------
	idx := g.rrIndex[prefix] % len(instances)
	g.rrIndex[prefix]++
	backend := instances[idx]

	return trace{
		auth:    "OK",
		rate:    "OK",
		route:   backend.service,
		backend: backend.instance,
		status:  200,
	}
}

// ---------------------------------------------------------------------------
// Scripted traffic
// ---------------------------------------------------------------------------

// script exercises every gateway feature:
//   - clientA bursts 6 requests in a row: the 6th (t=5) must hit 429,
//     then the bucket refills and t=60 passes again.
//   - clientB sends a bad token -> 401.
//   - clientC and clientD show normal routing (and a 404 for /unknown).
var script = []clientRequest{
	{client: "clientA", at: 0, method: "GET", path: "/users/42", token: "token-abc-123"},
	{client: "clientA", at: 1, method: "GET", path: "/orders/7", token: "token-abc-123"},
	{client: "clientA", at: 2, method: "GET", path: "/users/43", token: "token-abc-123"},
	{client: "clientA", at: 3, method: "GET", path: "/users/44", token: "token-abc-123"},
	{client: "clientA", at: 4, method: "GET", path: "/users/45", token: "token-abc-123"},
	{client: "clientA", at: 5, method: "GET", path: "/users/46", token: "token-abc-123"}, // 429: burst done
	{client: "clientB", at: 20, method: "POST", path: "/payments/pay", token: "hunter2"}, // 401
	{client: "clientC", at: 30, method: "GET", path: "/users/1", token: "token-xyz-789"},
	{client: "clientD", at: 40, method: "GET", path: "/unknown/x", token: "token-abc-123"}, // 404
	{client: "clientA", at: 60, method: "GET", path: "/users/47", token: "token-abc-123"},  // refilled
	{client: "clientC", at: 70, method: "GET", path: "/orders/2", token: "token-xyz-789"},
}

// ---------------------------------------------------------------------------
// Driver
// ---------------------------------------------------------------------------

func main() {
	g := newGateway()

	fmt.Println("=== API gateway (reverse proxy) simulation ===")
	fmt.Printf("pipeline per request: auth -> rate limit -> route -> load-balance -> backend\n\n")

	for i, r := range script {
		t := g.handle(r)

		// Compose a human-readable trace of the whole journey.
		authTag := t.auth
		rateTag := t.rate
		if rateTag == "" {
			rateTag = "-" // not reached (rejected before rate limiting)
		}
		routeTag := t.route
		if routeTag == "" {
			routeTag = "-"
		}
		backendTag := t.backend
		if backendTag == "" {
			backendTag = "-"
		}
		fmt.Printf("req %2d t=%-3d %-7s %-7s %-16s auth=%-4s rate=%-8s route=%-15s -> %-11s status=%d\n",
			i+1, r.at, r.client, r.method, r.path, authTag, rateTag, routeTag, backendTag, t.status)
	}

	// -----------------------------------------------------------------------
	// Summary of the gateway's responsibilities
	// -----------------------------------------------------------------------
	fmt.Println(`
Gateway responsibilities (what this simulation implements):
  - SSL/TLS termination: the gateway holds the cert and decrypts; backends
    stay on plain HTTP inside the private network (concept, not simulated).
  - Authentication: bearer-token check -> 401 on invalid tokens.
  - Throttling: per-client token bucket -> 429 on bursts past the limit.
  - Routing: path prefix -> service (/users, /orders, /payments).
  - Load balancing: round-robin across a service's instances.

Reverse-proxy relationship: Nginx, Envoy and Kong all do exactly this --
clients talk to ONE endpoint (the gateway), the gateway forwards to backend
services and hides the internal topology. An API gateway is a reverse proxy
with application-level policies on top.`)

	// Final one-line summary of the whole demo (detail above).
	fmt.Println("SUMMARY: gateway = reverse proxy (like Nginx/Envoy/Kong): terminates TLS, authenticates (401), rate-limits per client (429 on bursts), routes by path prefix, and round-robins across backend instances.")
}
