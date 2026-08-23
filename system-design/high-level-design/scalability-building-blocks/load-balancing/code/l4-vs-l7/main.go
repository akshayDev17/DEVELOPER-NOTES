// Command l4vsl7 contrasts an L4 (transport-level) load balancer with an
// L7 (application-level) load balancer by pushing the same scripted stream
// of HTTP requests through both and printing each decision.
//
//   - The L4 balancer (think AWS NLB) works on the transport layer. It sees
//     only the 4-tuple srcIP:srcPort -> dstIP:dstPort. The URL path and the
//     HTTP headers are opaque bytes to it, so it cannot tell /api/users
//     apart from /admin/settings: both are "some TCP connection to port
//     8080". It routes with a hash of srcIP:dstPort, which is fast (a hash
//   - modulo, no parsing) but content-blind.
//   - The L7 balancer (think ALB, Nginx, Envoy) terminates/inspects the
//     HTTP request: it parses the path and the headers, so it can do
//     content-based routing (/api/* -> api-svc, /admin/* -> admin-svc,
//     /static/* -> static-svc) and even policy checks at the edge — here,
//     an /admin/* request without an Authorization header is rejected with
//     a 401 before it ever reaches a backend.
//
// The trace below shows the SAME request stream handled twice. Watch
// requests #1 and #4: same client, same port, but different paths — the L4
// balancer sends both to the same pool node (the hash input is identical),
// while the L7 balancer sends them to two different services. Deterministic:
// the hash is FNV-1a and the request stream is fixed, so every run prints
// identical output.
package main

import (
	"fmt"
	"hash/fnv"
	"strings"
)

// request is one entry in the scripted stream. The L4 balancer may only
// read srcIP/srcPort/dstIP/dstPort; the L7 balancer may read path and
// headers as well. This is the entire difference between the two layers.
type request struct {
	id      int
	srcIP   string
	srcPort int
	dstIP   string
	dstPort int
	path    string
	headers map[string]string
}

// backend is one node of the L4 backend pool. All pool nodes listen on the
// same dstIP:dstPort, which is exactly why L4 cannot differentiate content:
// from the transport's point of view every node is interchangeable.
type backend struct {
	name string
	addr string
}

// fnv32 hashes a string with FNV-1a (stdlib "hash/fnv"). Deterministic for
// a fixed input, so the same srcIP:dstPort always maps to the same bucket.
func fnv32(s string) uint32 {
	h := fnv.New32a()
	h.Write([]byte(s))
	return h.Sum32()
}

func main() {
	// ------------------------------------------------------------------
	// 1) The scripted request stream. Every request hits the same virtual
	//    IP 10.0.0.9 but a different path — the whole point of the demo.
	//    #1 and #4 share srcIP:port (10.0.0.1:41001 -> 8080); #7 shares
	//    #2's srcIP:port; #9 uses a different dstPort to prove the port
	//    matters to L4.
	// ------------------------------------------------------------------
	reqs := []request{
		{id: 1, srcIP: "10.0.0.1", srcPort: 41001, dstIP: "10.0.0.9", dstPort: 8080, path: "/api/users", headers: map[string]string{}},
		{id: 2, srcIP: "10.0.0.2", srcPort: 41002, dstIP: "10.0.0.9", dstPort: 8080, path: "/admin/panel", headers: map[string]string{"Authorization": "Bearer tok-2"}},
		{id: 3, srcIP: "10.0.0.3", srcPort: 41003, dstIP: "10.0.0.9", dstPort: 8080, path: "/static/logo.png", headers: map[string]string{}},
		{id: 4, srcIP: "10.0.0.1", srcPort: 41001, dstIP: "10.0.0.9", dstPort: 8080, path: "/admin/settings", headers: map[string]string{"Authorization": "Bearer tok-4"}},
		{id: 5, srcIP: "10.0.0.4", srcPort: 41004, dstIP: "10.0.0.9", dstPort: 8080, path: "/admin/secret", headers: map[string]string{}}, // no Authorization!
		{id: 6, srcIP: "10.0.0.5", srcPort: 41005, dstIP: "10.0.0.9", dstPort: 8080, path: "/api/orders", headers: map[string]string{}},
		{id: 7, srcIP: "10.0.0.2", srcPort: 41002, dstIP: "10.0.0.9", dstPort: 8080, path: "/static/app.js", headers: map[string]string{}},
		{id: 8, srcIP: "10.0.0.6", srcPort: 41006, dstIP: "10.0.0.9", dstPort: 8080, path: "/api/search?q=load", headers: map[string]string{}},
		{id: 9, srcIP: "10.0.0.1", srcPort: 41001, dstIP: "10.0.0.9", dstPort: 9090, path: "/api/users", headers: map[string]string{}}, // different PORT
	}

	// The L4 backend pool: three nodes, all listening on 10.0.0.9:8080.
	pool := []backend{
		{name: "node-1", addr: "10.0.1.11:8080"},
		{name: "node-2", addr: "10.0.1.12:8080"},
		{name: "node-3", addr: "10.0.1.13:8080"},
	}

	fmt.Println("================================================================")
	fmt.Println("L4 vs L7 LOAD BALANCING — same request stream, two balancers")
	fmt.Println("================================================================")
	fmt.Println()
	fmt.Println("Scripted request stream (all destined for VIP 10.0.0.9):")
	for _, r := range reqs {
		fmt.Printf("  #%d %s:%d -> %s:%d  %s\n", r.id, r.srcIP, r.srcPort, r.dstIP, r.dstPort, r.path)
	}

	// ------------------------------------------------------------------
	// 2) L4 balancer: transport-level, content-blind.
	//    It hashes ONLY srcIP:dstPort. The path and headers are never
	//    even looked at — print them as invisible to make the point.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- L4 balancer (NLB-style: TCP/UDP, transport level) ---")
	fmt.Println("L4 sees ONLY srcIP:srcPort -> dstIP:dstPort; the path and headers")
	fmt.Println("are opaque bytes it never parses.")
	fmt.Println()
	for _, r := range reqs {
		// L4 routing key: the connection identity, NOT the content.
		key := fmt.Sprintf("%s:%d", r.srcIP, r.dstPort)
		idx := int(fnv32(key) % uint32(len(pool)))
		b := pool[idx]
		fmt.Printf("  #%d %s -> %s  hash(%q)=0x%08x %%3=%d -> %-6s  [path %q INVISIBLE at L4]\n",
			r.id, key, fmt.Sprintf("%s:%d", r.dstIP, r.dstPort), key, fnv32(key), idx, b.name, r.path)
	}
	fmt.Println()
	fmt.Println("  Proof: requests #1 and #4 share srcIP 10.0.0.1 + dstPort 8080, so")
	fmt.Println("  their hash input is identical -> BOTH land on the same node, even")
	fmt.Println("  though one is /api/users and the other /admin/settings. An L4")
	fmt.Println("  balancer cannot express 'send /admin to a different box'.")
	fmt.Println("  Request #9 changes ONLY the dstPort (8080 -> 9090) and the hash")
	fmt.Println("  changes -> a different node. Port matters; content does not.")
	fmt.Println("  Requests #1,#4,#9 from the same client go wherever the hash says,")
	fmt.Println("  regardless of /api vs /admin vs /static.")

	// ------------------------------------------------------------------
	// 3) L7 balancer: application-level, content-aware.
	//    It parses the request line and the headers, routes on the path
	//    and can enforce auth before the request reaches any backend.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("--- L7 balancer (ALB/Nginx/Envoy: HTTP, application level) ---")
	fmt.Println("L7 parses the HTTP request: it can read the path AND the headers.")
	fmt.Println()
	rejected := 0
	for _, r := range reqs {
		svc, ok := l7Route(r)
		if !ok {
			rejected++
			fmt.Printf("  #%d %-24s -> REJECT 401 (missing Authorization header; blocked at LB)\n", r.id, r.path)
			continue
		}
		// Show the header awareness for /admin (auth gate) requests.
		if strings.HasPrefix(r.path, "/admin/") {
			fmt.Printf("  #%d %-24s -> auth ok -> %s\n", r.id, r.path, svc)
		} else {
			fmt.Printf("  #%d %-24s -> %s\n", r.id, r.path, svc)
		}
	}
	fmt.Println()
	fmt.Printf("  %d of %d requests were rejected at the edge with 401 before any backend saw them.\n", rejected, len(reqs))
	fmt.Println("  #1 and #4 now diverge: same client, same port, but /api/users ->")
	fmt.Println("  api-svc while /admin/settings -> admin-svc. L7 sees what L4 cannot.")

	// ------------------------------------------------------------------
	// 4) Summary.
	// ------------------------------------------------------------------
	fmt.Println()
	fmt.Println("=== SUMMARY: L4 vs L7 ===")
	fmt.Println("L4 (NLB):      transport-level; hashes srcIP:dstPort; no content awareness;")
	fmt.Println("               no parsing -> very fast, very low CPU; cannot route /api vs /admin.")
	fmt.Println("L7 (ALB/Nginx/Envoy): parses the request; content routing + auth/header checks;")
	fmt.Println("               a little slower (parse + match cost) but application-aware.")
	fmt.Println("Bottom line: L4 is a fast dumb pipe; L7 is a smart application-aware router — pick L7 whenever you need path/header routing or auth at the edge.")
}

// l7Route implements content-aware routing. It returns the service name and
// whether the request is accepted. /admin/* additionally requires an
// Authorization header — the LB can enforce this policy itself, which is
// something a transport-level balancer can never do.
func l7Route(r request) (string, bool) {
	switch {
	case strings.HasPrefix(r.path, "/api/"):
		// Pure path routing: no auth gate for the public API.
		return "api-svc", true
	case strings.HasPrefix(r.path, "/admin/"):
		// Edge auth check: reject BEFORE hitting admin-svc if the caller
		// did not present credentials.
		if _, ok := r.headers["Authorization"]; !ok {
			return "", false
		}
		return "admin-svc", true
	case strings.HasPrefix(r.path, "/static/"):
		// Static assets: no auth needed, cheap to serve from CDN-backed pool.
		return "static-svc", true
	}
	return "no-route", true
}
