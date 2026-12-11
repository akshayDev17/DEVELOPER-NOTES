// Command dns-ttl simulates DNS resolution with TTL-based caching.
//
// It illustrates three edge-infrastructure concepts with deterministic,
// stdlib-only code (virtual time, no real network, no randomness):
//
//  1. TTL caching ......... a resolver keeps a record in cache until its TTL
//     expires; only then does it re-query the
//     (simulated) authoritative server and refresh.
//  2. Geo-DNS ............. the authoritative server returns the IP of the
//     location nearest to the client instead of a
//     single fixed IP.
//  3. Anycast (concept) ... the SAME IP is announced from many locations and
//     the network (BGP) routes each client to the
//     nearest live one -- geo-routing + failure
//     tolerance with zero client-side changes.
//
// The experiment compares a SHORT TTL (30 units) against a LONG TTL
// (300 units) for the same hostname, scripted at the same lookup times,
// and demonstrates the trade-off: long TTL -> fewer upstream queries but a
// longer stale window after the server IP changes (failover).
//
// Run:  go run ./dns-ttl
package main

import "fmt"

// ---------------------------------------------------------------------------
// 1. Simulated authoritative DNS server
// ---------------------------------------------------------------------------

// AuthoritativeServer is the "upstream truth" for one hostname. At virtual
// time >= failoverAt the operator repoints the record from primaryIP to
// standbyIP -- exactly what happens in the real world when a datacenter
// fails and the A-record is changed to send traffic to another region.
type AuthoritativeServer struct {
	primaryIP  string // IP served before the failover event
	standbyIP  string // IP served after the failover event
	failoverAt int    // virtual time at which the record flips
}

// query returns the authoritative answer at virtual time t (a real resolver
// would send a UDP query to the nameserver; here we just compute it inline).
func (s AuthoritativeServer) query(t int) string {
	if t >= s.failoverAt {
		return s.standbyIP
	}
	return s.primaryIP
}

// ---------------------------------------------------------------------------
// 2. Client-side resolver with a TTL-based cache
// ---------------------------------------------------------------------------

// CacheEntry is one cached answer. expiresAt is the virtual time after which
// the cached value is stale and must be refreshed from upstream.
type CacheEntry struct {
	ip        string
	expiresAt int
}

// Resolver is a stub recursive resolver (what the OS or a stub like
// systemd-resolved does). It keeps a small cache and a reference to the
// authoritative server it would normally reach over the network.
type Resolver struct {
	authoritative   AuthoritativeServer
	cache           map[string]CacheEntry
	ttl             int // TTL in virtual time units, applied to every record
	upstreamQueries int // how many times we actually talked to upstream
	cacheHits       int // how many times we served from cache alone
}

// newResolver creates a resolver with an empty cache and the given TTL.
func newResolver(a AuthoritativeServer, ttl int) *Resolver {
	return &Resolver{
		authoritative: a,
		cache:         map[string]CacheEntry{},
		ttl:           ttl,
	}
}

// Lookup resolves a hostname at virtual time t. It returns the IP plus a
// label describing where the answer came from:
//
//	"cache HIT"          -> served from cache; the upstream never saw it
//	"cache MISS/expired" -> cache empty or TTL expired -> upstream query
//
// The TTL semantics mirror real DNS: the answer is stored with an expiry of
// now+TTL, and a lookup is served from cache while now < expiry.
func (r *Resolver) Lookup(host string, t int) (string, string) {
	if e, ok := r.cache[host]; ok && t < e.expiresAt {
		// Fresh enough: answer from cache without touching the upstream.
		r.cacheHits++
		return e.ip, "cache HIT"
	}
	// Cache miss or expired TTL: query the authoritative server and refresh.
	ip := r.authoritative.query(t)
	r.cache[host] = CacheEntry{ip: ip, expiresAt: t + r.ttl}
	r.upstreamQueries++
	return ip, "cache MISS/expired"
}

// ---------------------------------------------------------------------------
// 3. The experiment: short TTL vs long TTL
// ---------------------------------------------------------------------------

// hostname is the single record the client keeps asking for.
const hostname = "www.example.com"

// lookupTimes is the scripted timeline: the client resolves the same
// hostname repeatedly at these virtual times. Times are chosen so that with
// TTL=30 we see several expiries, and with TTL=300 the failover at t=60 is
// hidden for a long time.
var lookupTimes = []int{0, 10, 20, 40, 50, 70, 80, 100, 110, 200, 310}

// runScenario runs one TTL configuration against the given authoritative
// server, prints the per-lookup timeline, and reports cache/upstream stats
// plus the failover (stale) window.
func runScenario(ttl int, auth AuthoritativeServer) {
	fmt.Printf("\n=== DNS resolver with TTL = %d (record flips at t=%d) ===\n",
		ttl, auth.failoverAt)
	r := newResolver(auth, ttl)

	firstNewIPTime := -1 // first lookup time at which the standby IP was seen
	prevIP := ""
	for _, t := range lookupTimes {
		ip, how := r.Lookup(hostname, t)
		note := ""
		if prevIP != "" && ip != prevIP {
			note = "  <-- answer changed (failover picked up)"
		}
		if ip != auth.primaryIP && firstNewIPTime == -1 {
			firstNewIPTime = t // remember when the new IP became visible
		}
		fmt.Printf("  t=%-4d %-22s %s%s\n", t, how, ip, note)
		prevIP = ip
	}

	// The stale window: between the record flip (t=60) and the first lookup
	// that actually returned the new IP, clients keep getting the OLD IP.
	staleWindow := firstNewIPTime - auth.failoverAt
	fmt.Printf("  stats: lookups=%d, cache hits=%d, upstream queries=%d\n",
		len(lookupTimes), r.cacheHits, r.upstreamQueries)
	fmt.Printf("  failover: record flipped at t=%d, client saw new IP at t=%d,"+
		" stale window = %d units\n", auth.failoverAt, firstNewIPTime, staleWindow)
}

// ---------------------------------------------------------------------------
// 4. Geo-DNS: resolve to the nearest location
// ---------------------------------------------------------------------------

// geoNode is one server location the geo-aware DNS can choose from.
type geoNode struct {
	ip       string
	location string
}

// client describes one user asking for the hostname. distances maps each
// node location to the latency/distance from THIS client (in arbitrary
// units). In real life the DNS server infers this from the client's IP or
// from EDNS Client Subnet (ECS) hints sent by the recursive resolver.
type client struct {
	name      string
	distances map[string]int // location -> distance from this client
}

// nearestNode picks the node with the smallest distance for this client.
func nearestNode(c client, nodes []geoNode) geoNode {
	best := nodes[0]
	for _, n := range nodes[1:] {
		if c.distances[n.location] < c.distances[best.location] {
			best = n
		}
	}
	return best
}

// geoDemo prints the Geo-DNS demonstration: three regions, three clients,
// each client routed to its closest region.
func geoDemo() {
	fmt.Println("\n=== Geo-DNS: same hostname, answer depends on the client ===")
	// The service is deployed in three regions, each with its own IP.
	nodes := []geoNode{
		{ip: "203.0.113.10", location: "us-east-1 (New York)"},
		{ip: "198.51.100.20", location: "eu-west-1 (Dublin)"},
		{ip: "192.0.2.30", location: "ap-south-1 (Mumbai)"},
	}
	// Three clients with different network positions.
	clients := []client{
		{name: "Mumbai user", distances: map[string]int{"us-east-1 (New York)": 250, "eu-west-1 (Dublin)": 130, "ap-south-1 (Mumbai)": 5}},
		{name: "New York user", distances: map[string]int{"us-east-1 (New York)": 5, "eu-west-1 (Dublin)": 60, "ap-south-1 (Mumbai)": 250}},
		{name: "Berlin user", distances: map[string]int{"us-east-1 (New York)": 90, "eu-west-1 (Dublin)": 12, "ap-south-1 (Mumbai)": 130}},
	}
	// Ordinary DNS returns ONE answer for everyone; Geo-DNS returns the
	// closest one per client, so each user lands in a nearby datacenter.
	for _, c := range clients {
		best := nearestNode(c, nodes)
		fmt.Printf("  %-14s -> %s (%s, distance %d)\n",
			c.name, best.ip, best.location, c.distances[best.location])
	}
}

// ---------------------------------------------------------------------------
// 5. Anycast: the same IP served from everywhere (concept + summary)
// ---------------------------------------------------------------------------

// anycastNote prints the conceptual summary: Anycast announces ONE IP from
// every region; BGP routes each client to the nearest live announcer, so
// geo-routing and failover happen in the network, with no TTL to wait out.
func anycastNote() {
	fmt.Println(`
Anycast (concept): the SAME IP (e.g. 192.0.2.1) is announced from every
region. BGP routes each client's packets to the nearest live announcer:
geo-routing for free, and if a region fails BGP withdraws its route and
traffic shifts automatically -- no TTL wait, no client changes. Geo-DNS
moves the client to a nearby IP; Anycast keeps one IP and lets the network
do the moving.`)
}

func main() {
	// One authoritative server whose record flips at t=60 (failover event).
	auth := AuthoritativeServer{
		primaryIP:  "203.0.113.10", // primary datacenter
		standbyIP:  "203.0.113.99", // standby datacenter
		failoverAt: 60,
	}

	// Scenario A: short TTL -> quick failover, but more upstream queries.
	runScenario(30, auth)
	// Scenario B: long TTL -> few upstream queries, but a long stale window.
	runScenario(300, auth)

	geoDemo()     // nearest-location resolution
	anycastNote() // the network-layer alternative

	// Final one-line summary of the whole demo.
	fmt.Println("\nSUMMARY: TTL trade-off -- short TTL (30) = 6 upstream queries, failover seen in 10 units; long TTL (300) = 2 upstream queries, but stale for 250 units. Pick TTL by failover speed vs query volume; Geo-DNS answers per client with the nearest IP, Anycast serves one IP from everywhere via BGP.")
}
