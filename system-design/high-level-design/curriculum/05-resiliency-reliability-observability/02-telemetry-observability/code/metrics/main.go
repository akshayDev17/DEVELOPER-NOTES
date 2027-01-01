// Command metrics demonstrates the three fundamental metric types behind
// Prometheus-style monitoring — Counter, Gauge, Histogram — using a tiny
// stdlib-only registry. It feeds a deterministic stream of 200 fake request
// events into the registry, then prints the Prometheus text exposition format
// and derives p50/p95/p99 latency percentiles from the histogram buckets.
package main

import (
	"fmt"
	"math"
	"math/rand"
	"sort"
	"strings"
)

// --- minimal metrics registry (Prometheus-inspired, stdlib only) ---

// Counter tracks a monotonically increasing total (e.g. requests served).
// It can only go up; the value is meaningless on its own — only deltas
// between two scrapes matter.
type Counter struct {
	name  string
	help  string
	value float64
}

func newCounter(name, help string) *Counter { return &Counter{name: name, help: help} }

func (c *Counter) Inc() { c.value++ }

// Gauge holds the current value of something that can go up and down
// (e.g. queue depth, in-flight requests, temperature).
type Gauge struct {
	name  string
	help  string
	value float64
}

func newGauge(name, help string) *Gauge { return &Gauge{name: name, help: help} }

func (g *Gauge) Set(v float64) { g.value = v }

// Histogram records the distribution of observations into pre-defined
// buckets, plus the running sum and count. Bucket counts are cumulative
// (each entry counts observations <= that bucket's upper bound).
type Histogram struct {
	name    string
	help    string
	buckets []float64 // upper bounds; the last bucket is +Inf
	counts  []uint64  // cumulative count of observations <= bucket bound
	sum     float64
	count   uint64
}

func newHistogram(name, help string, buckets []float64) *Histogram {
	return &Histogram{name: name, help: help, buckets: buckets, counts: make([]uint64, len(buckets))}
}

func (h *Histogram) Observe(v float64) {
	h.count++
	h.sum += v
	for i, b := range h.buckets {
		if v <= b {
			h.counts[i]++
		}
	}
}

// Quantile estimates the p-th percentile (p in [0,1]) from the histogram
// buckets using Prometheus' approach: find the bucket whose cumulative count
// covers the rank, then linearly interpolate inside that bucket.
func (h *Histogram) Quantile(p float64) float64 {
	if h.count == 0 {
		return 0
	}
	rank := p * float64(h.count)
	for i, cum := range h.counts {
		if float64(cum) >= rank {
			var lo, cumBefore, bucketCount float64
			if i > 0 {
				lo = h.buckets[i-1]
				cumBefore = float64(h.counts[i-1])
			}
			bucketCount = float64(cum) - cumBefore
			if bucketCount <= 0 {
				return h.buckets[i]
			}
			frac := (rank - cumBefore) / bucketCount
			return lo + frac*(h.buckets[i]-lo)
		}
	}
	return h.buckets[len(h.buckets)-1]
}

// --- Prometheus text exposition format ---

func (c *Counter) Exposition() string {
	return fmt.Sprintf("# HELP %s %s\n# TYPE %s counter\n%s %d\n",
		c.name, c.help, c.name, c.name, int64(c.value))
}

func (g *Gauge) Exposition() string {
	return fmt.Sprintf("# HELP %s %s\n# TYPE %s gauge\n%s %g\n",
		g.name, g.help, g.name, g.name, g.value)
}

func (h *Histogram) Exposition() string {
	var b strings.Builder
	fmt.Fprintf(&b, "# HELP %s %s\n# TYPE %s histogram\n", h.name, h.help, h.name)
	for i, bound := range h.buckets {
		if i == len(h.buckets)-1 {
			fmt.Fprintf(&b, "%s_bucket{le=\"+Inf\"} %d\n", h.name, h.counts[i])
		} else {
			fmt.Fprintf(&b, "%s_bucket{le=\"%g\"} %d\n", h.name, bound, h.counts[i])
		}
	}
	fmt.Fprintf(&b, "%s_sum %g\n%s_count %d\n", h.name, h.sum, h.name, h.count)
	return b.String()
}

// exactPercentile computes a percentile from the raw (sorted) samples —
// included only to show how close the bucket-based estimate is.
func exactPercentile(sorted []float64, p float64) float64 {
	if len(sorted) == 0 {
		return 0
	}
	idx := int(math.Ceil(p*float64(len(sorted)))) - 1
	if idx < 0 {
		idx = 0
	}
	return sorted[idx]
}

func main() {
	// 1. Build the registry.
	requests := newCounter("http_requests_total", "Total HTTP requests served.")
	queue := newGauge("queue_depth", "Current depth of the request queue.")
	latency := newHistogram("request_latency_seconds", "HTTP request latency in seconds.",
		[]float64{0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, math.Inf(1)})

	// 2. Feed a deterministic stream of 200 fake request events.
	//    Latency is log-normal (mean ~60ms, sigma 0.9): mostly fast, with a
	//    realistic long tail. Queue depth follows a noisy sine wave so the
	//    gauge visibly goes up and down.
	rng := rand.New(rand.NewSource(42))
	var raw []float64 // raw latencies in seconds, kept only for comparison
	for i := 0; i < 200; i++ {
		ms := 60 * math.Exp(rng.NormFloat64()*0.9)
		if ms < 1 {
			ms = 1
		}
		if ms > 5000 {
			ms = 5000
		}
		sec := ms / 1000

		requests.Inc() // +1 request served
		depth := 4 + 3*math.Sin(float64(i)/18) + rng.NormFloat64()*1.2
		if depth < 0 {
			depth = 0
		}
		queue.Set(math.Round(depth)) // gauge: current value
		latency.Observe(sec)         // histogram: one observation
		raw = append(raw, sec)
	}

	// 3. Print the Prometheus-style text exposition of all three types.
	fmt.Println("== Prometheus text exposition (what a /metrics scrape returns) ==")
	fmt.Print(requests.Exposition())
	fmt.Println()
	fmt.Print(queue.Exposition())
	fmt.Println()
	fmt.Print(latency.Exposition())

	// 4. Percentiles from the histogram (vs exact values from raw samples).
	sorted := append([]float64(nil), raw...)
	sort.Float64s(sorted)
	fmt.Println("== Latency percentiles (seconds) ==")
	fmt.Printf("%-10s %-24s %-24s\n", "Percentile", "Histogram (bucket est.)", "Exact (raw samples)")
	for _, p := range []float64{0.50, 0.95, 0.99} {
		est := latency.Quantile(p)
		exact := exactPercentile(sorted, p)
		fmt.Printf("p%-4.0f      %-24.3f %-24.3f\n", p*100, est, exact)
	}
	fmt.Println("  (the histogram estimate is approximate — Prometheus keeps only")
	fmt.Println("   bucket counters, not raw samples, so percentiles are interpolated)")

	// 5. Summary of what each metric type answers.
	fmt.Println()
	fmt.Println("== Summary: what each metric type answers ==")
	fmt.Println("- counter  : \"how many total?\" — monotonically increasing totals,")
	fmt.Println("             e.g. requests served; only the rate between scrapes is useful.")
	fmt.Println("- gauge    : \"what is the value right now?\" — a snapshot that can go up")
	fmt.Println("             and down, e.g. queue depth, in-flight requests.")
	fmt.Println("- histogram: \"what does the distribution look like?\" — observations bucketed")
	fmt.Println("             into fixed ranges; buckets -> percentiles (p50/p95/p99) and sums.")
	fmt.Println()
	fmt.Println("FINAL SUMMARY: metrics are AGGREGATED signals — excellent for dashboards and")
	fmt.Println("alerting (\"queue depth > 10 for 5 min\"), but they cannot tell you what happened")
	fmt.Println("to ONE specific request. That is what distributed tracing is for.")
}
