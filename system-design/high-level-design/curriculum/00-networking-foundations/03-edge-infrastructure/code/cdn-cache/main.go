// Command cdn-cache simulates a CDN edge cache sitting in front of an
// origin server.
//
// Concepts illustrated with deterministic, stdlib-only code (virtual time,
// no real network, no randomness):
//
//  1. Edge caching ....... static assets are cached at edge locations
//     ("PoPs") close to users; a HIT is served in
//     ~10ms while a MISS costs a round trip to the
//     origin (~100ms).
//  2. TTL + revalidation  cached entries expire and must be re-fetched;
//     the script includes several expiries on purpose.
//  3. Origin offload ..... every HIT is a request the origin never sees.
//
// (Conceptual, not simulated: dynamic edge acceleration. Real CDNs also
// terminate TLS at the edge -- the user's HTTPS handshake ends at the PoP,
// not at the origin -- and reuse long-lived, keep-alive connections back to
// the origin, so handshakes and connection setup are amortized across many
// requests. This demo stays focused on caching.)
//
// Run:  go run ./cdn-cache
package main

import "fmt"

// ---------------------------------------------------------------------------
// Cost model (virtual milliseconds)
// ---------------------------------------------------------------------------

const (
	// originFetchMS is the latency a user pays when the asset must be
	// fetched from the origin datacenter (long haul, cold cache).
	originFetchMS = 100
	// edgeHitMS is the latency a user pays when the asset is served from
	// the nearest edge PoP (short hop, warm cache).
	edgeHitMS = 10
	// assetTTL is how long a cached asset stays fresh, in virtual ms.
	assetTTL = 200
)

// ---------------------------------------------------------------------------
// The edge cache
// ---------------------------------------------------------------------------

// cacheEntry tracks one cached asset; only the expiry matters for the
// simulation (the payload itself is irrelevant here).
type cacheEntry struct {
	expiresAt int // virtual time after which the entry is stale
}

// EdgeCache is one edge node (a PoP) between clients and the origin.
type EdgeCache struct {
	assets map[string]cacheEntry
	ttl    int // TTL applied to every cached asset
}

// newEdgeCache returns an edge node with an empty cache.
func newEdgeCache(ttl int) *EdgeCache {
	return &EdgeCache{assets: map[string]cacheEntry{}, ttl: ttl}
}

// Request simulates one client asking for path at virtual time now.
// It returns:
//
//	(outcome, latencyPaidMS)
//
// outcome is one of:
//
//	"HIT"     -> served from the edge cache, no origin contact
//	"MISS"    -> nothing cached yet -> fetched from the origin
//	"EXPIRED" -> cached but TTL ran out -> revalidated from the origin
//
// MISS and EXPIRED both pay origin latency; the difference matters because
// EXPIRED at least proves the asset was cached before (a re-fetch, not a
// first fetch). Both refresh the entry with a new expiry.
func (c *EdgeCache) Request(path string, now int) (string, int) {
	if e, ok := c.assets[path]; ok {
		if now < e.expiresAt {
			// Fresh entry: serve from the edge. The origin never sees this.
			return "HIT", edgeHitMS
		}
		// Entry exists but its TTL expired: revalidate by fetching again.
		c.assets[path] = cacheEntry{expiresAt: now + c.ttl}
		return "EXPIRED", originFetchMS
	}
	// First-ever request for this asset: cold MISS, populate the cache.
	c.assets[path] = cacheEntry{expiresAt: now + c.ttl}
	return "MISS", originFetchMS
}

// ---------------------------------------------------------------------------
// Scripted request timeline
// ---------------------------------------------------------------------------

// request is one scripted client request at virtual time at for asset path.
type request struct {
	at   int
	path string
}

// script mixes repeated asks (to get HITs) with enough time passing for
// TTLs to expire (to get EXPIREDs). TTL is 200 units; e.g. app.js is
// cached at t=0 (expires 200), refreshed at t=210 (expires 410), refreshed
// again at t=420 (expires 620).
var script = []request{
	{0, "app.js"},     // MISS   -> origin (populates cache, expires 200)
	{10, "app.js"},    // HIT    -> edge
	{50, "logo.png"},  // MISS   -> origin (expires 250)
	{60, "app.js"},    // HIT    -> edge
	{150, "hero.mp4"}, // MISS   -> origin (expires 350)
	{190, "app.js"},   // HIT    -> edge (still fresh until 200)
	{210, "app.js"},   // EXPIRED-> revalidate from origin (expires 410)
	{220, "logo.png"}, // HIT    -> edge (fresh until 250)
	{250, "hero.mp4"}, // HIT    -> edge (fresh until 350)
	{300, "logo.png"}, // EXPIRED-> revalidate from origin (expires 500)
	{320, "logo.png"}, // HIT    -> edge
	{420, "app.js"},   // EXPIRED-> revalidate from origin (expires 620)
	{430, "app.js"},   // HIT    -> edge
}

// ---------------------------------------------------------------------------
// Driver: run the script and print per-request traces + running stats
// ---------------------------------------------------------------------------

func main() {
	fmt.Println("=== CDN edge cache in front of an origin (asset TTL = 200 units) ===")
	fmt.Println("edge HIT ~10ms | origin MISS/EXPIRED ~100ms")
	fmt.Println()

	edge := newEdgeCache(assetTTL)

	// Running counters, updated after every request.
	served := 0        // requests served so far
	hits := 0          // served from edge cache
	misses := 0        // first fetch from origin
	expired := 0       // revalidation fetch from origin
	originFetches := 0 // requests that reached the origin (MISS + EXPIRED)
	totalLatency := 0  // accumulated virtual latency over all requests

	for i, r := range script {
		outcome, latency := edge.Request(r.path, r.at)
		served++
		totalLatency += latency
		switch outcome {
		case "HIT":
			hits++
		case "MISS":
			misses++
		case "EXPIRED":
			expired++
		}
		originFetches = misses + expired
		// Running hit ratio: fraction of requests served without origin.
		hitRatio := float64(hits) / float64(served) * 100

		fmt.Printf("req %2d  t=%-4d %-10s %-8s %4dms   running hit ratio %5.1f%%\n",
			i+1, r.at, r.path, outcome, latency, hitRatio)
	}

	// -----------------------------------------------------------------------
	// Final statistics
	// -----------------------------------------------------------------------
	n := len(script)
	hitRatio := float64(hits) / float64(n) * 100
	offload := float64(n-originFetches) / float64(n) * 100 // served w/o origin
	avgLatency := float64(totalLatency) / float64(n)
	// What it would have cost with NO CDN: every request hits the origin.
	noCDNAvg := float64(n*originFetchMS) / float64(n)
	improvement := (1 - avgLatency/noCDNAvg) * 100

	fmt.Println()
	fmt.Printf("requests:        %d\n", n)
	fmt.Printf("edge HITs:       %d\n", hits)
	fmt.Printf("origin fetches:  %d (MISS %d + EXPIRED %d)\n",
		originFetches, misses, expired)
	fmt.Printf("hit ratio:       %.1f%%\n", hitRatio)
	fmt.Printf("origin offload:  %.1f%% (%d of %d requests never reached the origin)\n",
		offload, n-originFetches, n)
	fmt.Printf("avg latency:     %.1fms with CDN vs %.1fms direct-to-origin (%.1f%% faster)\n",
		avgLatency, noCDNAvg, improvement)

	// Final one-line summary of the whole demo.
	fmt.Println("\nSUMMARY: 13 requests, 7 edge HITs -> hit ratio 53.8%; only 6 origin fetches (53.8% origin offload); avg latency 51.5ms vs 100ms direct (48% faster). Users are served from the nearest PoP, so the origin only handles misses and revalidations.")
}
