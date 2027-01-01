# Web Crawler / Search Engine — Thought Tree (with tool retrieval)

🔙 [Back to Problem Solutions & Thought Trees](./README.md) · [Back to the catalog](./tool-catalog.md)

> **Problem (verbatim, thin)**: "Design a web crawler / search engine."

---

## Contents

1. [Seed — observe, don't abstract](#seed--observe-dont-abstract)
2. [The thought stream (with tool retrieval)](#the-thought-stream-with-tool-retrieval)
   - [Thought 1 — "fetch the entire web" is a work list that never empties → the frontier](#thought-1--fetch-the-entire-web-is-a-work-list-that-never-empties--the-frontier)
   - [Thought 2 — a page's links cluster on one host → politeness](#thought-2--a-pages-links-cluster-on-one-host--politeness)
   - [Thought 3 — every fetch needs hostname → IP → cache DNS](#thought-3--every-fetch-needs-hostname--ip--cache-dns)
   - [Thought 4 — the web links to the same page from everywhere → dedup](#thought-4--the-web-links-to-the-same-page-from-everywhere--dedup)
   - [Thought 5 — pages are blobs; search needs terms → the inverted index](#thought-5--pages-are-blobs-search-needs-terms--the-inverted-index)
   - [Thought 6 — building that index over billions of pages → a batch pipeline](#thought-6--building-that-index-over-billions-of-pages--a-batch-pipeline)
   - [Thought 7 — "which result first?" → ranking](#thought-7--which-result-first--ranking)
3. [The collapse: tree → diagram](#the-collapse-tree--diagram)
4. [Tool-composition summary](#tool-composition-summary)
5. [Rote traps to avoid](#rote-traps-to-avoid)

---

## Seed — observe, don't abstract

> "Before a single box, what *does* a web crawler do? It starts from a few seed URLs, fetches a page, finds every link inside it, fetches those, and repeats until — in principle — it has touched the **entire web**, all *without hammering any one site* (politeness) and *without fetching the same page twice* (dedup); then it turns every fetched page into a **searchable inverted index** so a later query can find, among billions of pages, the ones that mention a term."

Three things to hold: the **frontier** (what to fetch next), **dedup** (don't refetch), and the **index pipeline** (pages → searchable terms). Everything else grows out of poking at those three.

---

## The thought stream (with tool retrieval)

### Thought 1 — "fetch the entire web" is a work list that never empties → the frontier

> "Start with a handful of seed URLs. Fetch one, and it *hands you back* more URLs. Every page you fetch grows the debt instead of clearing it. So a crawler is not a loop over a fixed list — it is a **queue of URLs still to visit**, fed faster than it drains, and 'the entire web' means that queue outgrows any single machine."

**Clarifying question #1 — "Where does the list of URLs-to-visit live: one machine's memory, or a distributed frontier?"**

*Observation that birthed it:* "the entire web" is an unbounded URL set, so the pending list cannot live in one process.

**The fork:**
- **In-memory list** → trivial for a toy, but it overflows one machine and vanishes on restart.
- **Distributed frontier** → a queue holding every discovered-but-not-yet-fetched URL, partitioned so many fetchers pull from it in parallel.

🧰 **Retrieve: `Event log / message queue (Kafka + consumer)` [L4] — the frontier.** The frontier is a distributed, *prioritized* queue (built on **Apache Kafka** [L5] or a broker); partitioning it **per domain** keeps all of one host's URLs together, which is exactly what makes the next rule enforceable.

### Thought 2 — a page's links cluster on one host → politeness

> "A page links mostly to pages on the *same site* — its nav, its related posts. Fetch those back-to-back at full speed and you fire hundreds of requests a second at one web server. That is not just rude; it is how crawlers get banned, and it can knock over a small site. So 'fetch the whole web' is secretly throttled by *whose* server you are hitting."

**Clarifying question #2 — "May the crawler hit one site as fast as it can, or must it respect a per-domain delay?"**

*Observation that birthed it:* links cluster per domain, so a naive crawler concentrates its fire on one server at a time.

**The fork:**
- **Fetch as fast as possible** → you hammer a site, get blocked, or flatten a small server.
- **Politeness (per-domain delay)** → one request every N seconds *per domain*, so no single host is ever overwhelmed.

🧰 **Retrieve: `rate limiting` [L4] (per-domain)** — a limiter keyed on the *target host*, with a **token bucket** [L3] per domain. The per-domain frontier partition from Thought 1 makes this trivial: one partition = one host = one limiter.

### Thought 3 — every fetch needs hostname → IP → cache DNS

> "To fetch `example.com/a` you first resolve `example.com` to an IP. A big site has a million URLs on one hostname — resolving it a million times is a million identical DNS round-trips. So 'fetch' hides a second verb, **resolve**, and it must not run once per URL."

**Clarifying question #3 — "Do we resolve DNS on every fetch, or cache the hostname→IP mapping?"**

*Observation that birthed it:* many URLs share one hostname, so naive resolution repeats the same lookup millions of times.

**The fork:**
- **Resolve per URL** → DNS latency and load dominate the crawl; a host's TTL expiry becomes a thundering herd of identical lookups.
- **Cache the mapping** → resolve once per hostname and reuse it for its TTL.

🧰 **Retrieve: `cache` [L4] (a DNS cache)** — a hostname→IP cache in front of resolution, honoring **TTL** [L1] so stale IPs expire. (The **recursive resolver** [L5] already caches for the whole system; the crawler keeps its own so it does not re-pay the walk per URL.)

### Thought 4 — the web links to the same page from everywhere → dedup

> "Different pages link to the same URL, and pages link back to pages you already visited. Fetch every URL you meet and you fetch the same page over and over, burn bandwidth, and stuff the index with duplicates. So before enqueuing you must ask: *have I already seen this URL?* — a membership test over a set of **billions** of URLs."

**Clarifying question #4 — "Do we fetch every URL we meet, or remember what we've already seen?"**

*Observation that birthed it:* the web is a graph with heavy sharing — one URL is reachable from many pages — and the "seen" set is far too large for an exact in-memory set.

**The fork:**
- **Fetch blindly** → duplicates everywhere, wasted bandwidth, a polluted index.
- **Remember URLs (dedup)** → a membership check before enqueuing. But an exact set of billions of URLs does not fit in one node, so the check must be *probabilistic*.

🧰 **Retrieve: `Bloom filter` [L2]** — an O(1) "definitely not seen" test with no false negatives and bounded false positives. A URL that fails the filter is skipped; a false positive costs one wasted fetch, never a missed page. This is the dedup that lets the frontier hold unique URLs without a billion-row exact set.

### Thought 5 — pages are blobs; search needs terms → the inverted index

> "The crawler's output is a mountain of raw HTML pages. But *search* is not 'show me the page at this URL' — it is 'show me every page that mentions this term'. A page blob cannot answer that; the pages must be *turned around* first: from 'document → its words' to 'word → the documents that contain it'."

**Clarifying question #5 — "Does search scan pages on the fly, or is there a pre-built term→document structure?"**

*Observation that birthed it:* a query is by *term* but pages are stored by *document* — the two directions are exact inverses.

**The fork:**
- **Scan on query** → every search reads the whole web; absurdly slow.
- **Pre-build an inverted index** → a term→posting-list map built ahead of queries, so a query is a few list intersections.

🧰 **Retrieve: `inverted index` [L2] + `posting list` [L2]** — `term → posting list` (the docIDs containing it). The catalog's **search engine** [L4] is exactly this structure plus scoring, deployed.

### Thought 6 — building that index over billions of pages → a batch pipeline

> "Turning billions of fetched pages into an inverted index is not a one-machine job. Parse, tokenize and sort all of it in parallel — the per-page work is *embarrassingly parallel* (one page's terms do not depend on another's), so it maps to a batch job that fans out over a cluster and folds the partial indexes together."

**Clarifying question #6 — "Is the index built on one machine, or in a distributed batch pipeline?"**

*Observation that birthed it:* the page set is enormous and the per-page work is independent — the classic shape for a map/reduce pipeline.

**The fork:**
- **Single machine** → years to build and cannot fit the working set.
- **MapReduce batch pipeline** → a map phase parses each page into `(term, docID)` pairs; a reduce phase groups them by term into posting lists, running continuously as the crawler feeds it.

🧰 **Retrieve: MapReduce [L4]** (catalog sibling: **aggregation pipeline** [L4]) — map `(page → (term, docID))`, reduce `(term → posting list)`. The **tokenization pipeline** [L3] (lowercase, stop-word removal, stemming) runs inside the map phase.

### Thought 7 — "which result first?" → ranking

> "A query matches thousands of pages, so 'search' is not 'return all matches' — it is 'return the *best* ones first'. Two independent signals decide 'best': how well the page's text matches the query (**relevance**), and how trusted or popular the page is across the whole web (**authority**). The crawler has already collected both raw materials — the text, and the link graph it followed."

**Clarifying question #7 — "Are results returned in arbitrary order, or ranked by relevance and authority?"**

*Observation that birthed it:* "search" implies best-first, and the crawl already produced the two ingredients — text (for relevance) and the link graph (for authority).

**The fork:**
- **Unranked** → a useless pile of matches.
- **Ranked** → score each match on text relevance and link-derived authority, then sort.

🧰 **Retrieve: `BM25` [L3] (relevance) + PageRank [L3] (authority)** — BM25 scores how well a page matches the query over the inverted index; PageRank scores the page from the link graph the crawler built (a page is important if important pages link to it). Relevance orders *matches*, authority orders *importance*; together they pick the first screen.

---

## The collapse: tree → diagram

The three seed observations — frontier, dedup, index — each grew a branch, and every branch terminates in a tool. Collapsing the tree gives the crawler's fetch loop (frontier → fetch → dedup → back to frontier) feeding the search engine's index loop (parse → MapReduce → inverted index → rank):

```mermaid
flowchart LR
    Seeds["Seed URLs"] --> Frontier[("URL Frontier<br/>distributed queue, per-domain")]
    Frontier -->|"next URL"| Fetcher["Fetcher<br/>per-domain rate limit"]
    Fetcher -->|"hostname"| DNSCache[("DNS Cache")]
    DNSCache -.->|"miss → resolve"| Resolver["DNS Resolver"]
    Fetcher -->|"URL seen?"| Bloom["Bloom Filter"]
    Bloom -->|"new URL"| Frontier
    Fetcher -->|"raw HTML"| Parser["Parser / Tokenizer"]
    Parser -->|"term, docID"| MapReduce["MapReduce<br/>index pipeline"]
    MapReduce --> Index[("Inverted Index<br/>term → posting list")]
    Parser -->|"links"| LinkGraph[("Link Graph")]
    Query["Query"] --> Index
    Index --> Rank["Ranking<br/>BM25 + PageRank"]
    LinkGraph --> Rank
    Rank --> Results["Results"]
```

Every box exists because a branch required it: the frontier because "the whole web" is an unbounded queue; the per-domain limiter because links cluster on one host; the DNS cache because one hostname sits under a million URLs; the Bloom filter because the seen-set is billions large; the inverted index because a query is by term, not by document; the MapReduce pipeline because the index is built over the whole web; and ranking because "search" means best-first.

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| where the to-fetch list lives | `Event log / message queue (Kafka + consumer)` — the frontier | L4 | unbounded, distributed, partitioned per domain |
| how fast may I hit one site | `rate limiting` (+ `token bucket`) | L4 / L3 | politeness: cap requests per target host |
| resolve once per host | `cache` (DNS) + `TTL` | L4 / L1 | one hostname sits under a million URLs |
| have I seen this URL? | `Bloom filter` | L2 | O(1) dedup over a billion-URL set |
| pages → searchable | `inverted index` + `posting list` | L2 | term→docs, built ahead of queries |
| build it over billions | MapReduce (+ `tokenization pipeline`) | L4 / L3 | embarrassingly parallel index build |
| best result first | `BM25` + PageRank | L3 | relevance + link authority |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Kafka + Cassandra + MapReduce" before observing that "fetch the whole web" forces a frontier + dedup + an index.
- ❌ Fetching as fast as possible — politeness is not polish; it is the difference between a crawler and a denial-of-service.
- ❌ Re-resolving DNS per URL — one hostname maps to millions of URLs.
- ❌ Keeping every seen URL in an exact set — billions of URLs do not fit; a Bloom filter trades one wasted fetch for O(1) memory.
- ❌ Building the index by scanning pages at query time — the whole point is to invert pages into terms *ahead* of queries.
- ❌ Ranking only by text match (BM25) and forgetting the link graph — PageRank is the entire reason the crawler collected links.
