# HLD 3 · Edge and Perimeter Infrastructure

**Status:** 🟡 written, not fully verified (see the Verification note)

> **Module question:** What stands between a user's browser and your services (DNS, a CDN, a gateway), what state does each layer keep, and how does each one fail when you change something or something breaks?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** the concert-ticketing platform: the **event page** (read-heavy), **seat inventory**, **orders**, **payments**, **notifications**, **search**. This module sits in front of all six; its worked examples use the event page, seat reads and order writes.
> **Prerequisites:** [HLD 1 · Network Protocols](../01-network-protocols/README.md) (TCP, TLS, HTTP versions, OSI L4 and L7) and [HLD 2 · Communication Paradigms](../02-communication-paradigms/README.md) (REST, gRPC, WebSockets).
> **Runnable code:** three Go demos in [code/](code/), standard library only, deterministic, each finishing in under a second once compiled. From the `code/` folder: `go run ./dns-ttl`, `go run ./cdn-cache`, `go run ./api-gateway`. They are simulations in virtual time, not real DNS, a real cache or a real proxy. Sections that have a demo say what it does and does not show.

🔙 [Back to Phase 0: Distributed Systems & Networking Foundations](../README.md)

---

## Contents

1. [Opening scene](#opening-scene--the-on-sale-morning)
2. [Where the edge sits](#1-where-the-edge-sits)
3. [DNS: delegation, caching and the record types that matter](#2-dns-delegation-caching-and-the-record-types-that-matter)
4. [TTL: the dial between freshness, load and agility](#3-ttl-the-dial-between-freshness-load-and-agility)
5. [Geo-DNS: answering per location](#4-geo-dns-answering-per-location)
6. [Anycast: one address, many places](#5-anycast-one-address-many-places)
7. [CDN: caches at points of presence](#6-cdn-caches-at-points-of-presence)
8. [Controlling the edge cache from the origin](#7-controlling-the-edge-cache-from-the-origin)
9. [Reverse proxy and API gateway](#8-reverse-proxy-and-api-gateway)
10. [The gateway under failure](#9-the-gateway-under-failure)
11. [Failure modes](#failure-modes)
12. [Worked example: the on-sale morning, with numbers](#worked-example-the-on-sale-morning-with-numbers)
13. [Design exercise](#design-exercise)
14. [Where the literature disagrees](#where-the-literature-disagrees)
15. [Sources](#sources)
16. [Verification note](#verification-note)

---

## Opening scene — the on-sale morning

Saturday, 10:00. Tickets for a stadium tour go on sale. The platform runs in two regions, `eu-west` and `us-east`. The public name `tickets.example` points at a single `A` record for `eu-west`, set a year ago with a TTL of one day because "DNS rarely changes". The event page is cached by a CDN. Everything else (seat inventory, orders, payments) sits behind one API gateway per region.

At 10:02 `eu-west` loses its database primary. The runbook says: *repoint the record to `us-east`*. At 10:05 the on-call engineer does. The authoritative server now answers `us-east`. But almost every resolver already holds the old answer, the address in `eu-west`, and that answer is good for up to a day. So a large share of buyers keeps going to the dead region, and traffic moves to `us-east` only as each resolver's copy expires.

At 10:06 someone sees a stale "sold out" badge on the event page and purges the whole CDN cache. Each point of presence (PoP) that holds the event page now misses and asks the origin. The origin, already half-down, answers slowly.

At 10:08 the gateway in front of `us-east` starts timing out on its upstreams. Whatever traffic has reached it is now the load of two regions, and it was configured to retry. Someone had enabled retries for `POST` because "502s on checkout looked bad". Each slow `POST /orders` is now sent to the next instance, and the next.

By 10:20, some buyers are still being sent to a dead region, some have been charged twice, and the dashboards that would say so are behind the same edge.

> **Failure mode (the module in one line):** treating the edge as a stateless pipe that matters only when everything works, when each of its layers (resolver caches, CDN caches, gateway retry policy) holds state or policy that outlives the change you make to it.

---

## 1. Where the edge sits

Three layers see a request before any of your services does. Each one answers a different question and keeps different state.

```mermaid
flowchart LR
    U["Client"] --> R["Recursive resolver (cache)"]
    R --> A["Authoritative DNS"]
    U --> P["CDN PoP (cache)"]
    P -->|miss| O["Origin: gateway, then services"]
    U -.->|dynamic API calls| G["API gateway / reverse proxy"]
    G --> S["Services"]
```

| Layer | Question it answers | State it keeps | What goes wrong when it is stale or down |
| :--- | :--- | :--- | :--- |
| **DNS** | Which address do I connect to? | Cached answers in resolvers, OS and browser, each for up to a TTL | Clients keep using an address you have already abandoned |
| **CDN** | Can someone nearer answer this? | Cached responses at PoPs, possibly in tiers | Old content served, or every PoP missing at once |
| **Gateway / reverse proxy** | Who may call what, and which service handles it? | Routing table, policy, connection pools, sometimes counters | One misconfiguration or overload affects every service behind it |

Topology assumed by the worked examples (ours): static assets and the event page's HTML go through the CDN, while `GET /seats` and `POST /orders` go straight to the gateway. The CDN's origin is the `eu-west` gateway named in its configuration; this module assumes it stays there until someone changes it, so the DNS flip does not move the origin. How a CDN is attached to the apex name is not established by the sources (section 2). L4 is transport and L7 is application layer.

A concrete CDN, Akamai's, describes the same split: a mapping system translates the hostname into the address of an edge server close to the end user, and an edge server that lacks the content asks a parent cluster rather than the origin (`nygren2010akamai`). CloudFront describes the same path: DNS routes the viewer to a point of presence (POP), the POP checks its cache, and on a miss forwards the request to the origin (`awsdocs2026cloudfrontdelivery`).

**Out of scope here, owned elsewhere.** How a load balancer spreads traffic across instances, and the Layer 4 versus Layer 7 distinction, belong to [HLD 4 · Load Balancing](../../01-scalability-building-blocks/02-load-balancing/README.md). Rate-limiting algorithms belong to [HLD 15 · Resilience Patterns](../../05-resiliency-reliability-observability/01-resilience-patterns/README.md). Cache semantics beyond the CDN (eviction, stampede, penetration, avalanche) belong to [HLD 5 · Distributed Caching](../../01-scalability-building-blocks/03-distributed-caching/README.md). HTTP versions and QUIC belong to [HLD 1](../01-network-protocols/README.md). This module uses their results and does not re-derive them.

> **Tradeoff (the ledger entry):** Putting three stateful layers in front of the services costs three places where an old decision keeps running after you change it; accepted because without them every user pays cross-region latency and every request reaches the origin.

---

## 2. DNS: delegation, caching and the record types that matter

**The resolution walk.** A *stub resolver* (in the OS or browser) cannot perform all resolution itself and depends on a *recursive resolver*, which does the walking and caches what it learns (`rfc9499terms`). The walk goes from the *root zone* down through successive *delegations*. Delegation happens when an `NS` record set is added in the parent zone for the child (`rfc9499terms`). The *authoritative server* for a zone is "a server that knows the content of a DNS zone from local knowledge, and thus can answer queries about that zone without needing to query other servers" (`rfc9499terms`). Caching is part of the design from the start: the RFC notes that the database "must be maintained in a distributed manner, with local caching to improve performance" (`rfc1034concepts`).

```mermaid
sequenceDiagram
    participant C as Client (stub)
    participant R as Recursive resolver
    participant Root as Root
    participant TLD as TLD servers
    participant Auth as Authoritative for tickets.example
    C->>R: tickets.example A?
    Note over R: cache hit within TTL: answer now, nobody upstream hears about it (the walk below is for a cold cache)
    R->>Root: tickets.example A?
    Root-->>R: referral to the TLD servers
    R->>TLD: tickets.example A?
    TLD-->>R: referral to the zone's NS
    R->>Auth: tickets.example A?
    Auth-->>R: A 203.0.113.50 (illustrative address), TTL
    R-->>C: A 203.0.113.50
```

**Record types that this module uses.** (Meanings from `rfc1035spec`; the negative-caching use of the `SOA` `MINIMUM` field is from `rfc2308ncache`.)

| Type | Meaning | Why the edge cares |
| :--- | :--- | :--- |
| `A` | a host address (IPv4) | the record a failover flips |
| `NS` | an authoritative name server | creates delegation, so it is also cached |
| `CNAME` | the canonical name for an alias | how a CDN hostname is commonly attached to your name (inference: no fetched source states the practice) |
| `SOA` | marks the start of a zone of authority | its `MINIMUM` field bounds negative caching (`rfc2308ncache`) |
| `MX`, `TXT` | mail exchange; descriptive text | not an edge concern |

The record type for IPv6 addresses is outside the surveyed claims of this module (see Unsupported below).

**A CNAME excludes everything else.** For any name, either one `CNAME` exists, or one or more records exist and none is a `CNAME` (`rfc2181clarify`). The apex of a zone is the point that owns the zone's `SOA` and its authoritative `NS` set (`rfc9499terms`). Inference from those two statements: a `CNAME` cannot sit at the apex. That is why attaching a CDN to a bare domain needs a provider-specific workaround rather than a plain `CNAME`.

**Negative answers are cached too.** A "no such name" (`NXDOMAIN`) answer is cached for a TTL taken from the minimum of the `SOA` record's `MINIMUM` field and the `SOA`'s own TTL (`rfc2308ncache`).

**DNS round-robin.** One name can map to several `A` values. The protocol does not guarantee their order, and clients may reorder what they receive (`rfc1794loadbal`). A managed DNS service shows the practical shape: with Amazon Route 53 simple routing, Route 53 returns all values in random order, the resolver passes them on, and the addresses are not health-checked (`awsdocs2026r53simple`). Health-checked variants exist: multivalue answer routing returns up to eight healthy records (`awsdocs2026r53multivalue`). The "load balancing" is therefore a property of the DNS *product*, not of DNS.

### Rules people get wrong

* **"The TTL guarantees how long clients keep an answer."** It does not. "The TTL specifies a maximum time to live, not a mandatory time to live", and implementations may impose their own upper bound (`rfc2181clarify`). A measurement study also saw resolvers that cap TTLs, and notes that many recursive resolvers have minimum caching times of tens of seconds (`moura2019ttl`). A TTL is a ceiling that you set and that others may lower.
* **"DNS round-robin is a load balancer."** It spreads first choice across addresses and nothing more. Without product-level health checks a dead address keeps being returned until the record changes and caches expire (`awsdocs2026r53simple`). Real load balancing is [HLD 4](../../01-scalability-building-blocks/02-load-balancing/README.md).
* **"A CNAME works anywhere."** Not at a zone apex (see above).
* **"Once I change the record, the change is live."** Your authoritative server is live. Every resolver that holds the old answer keeps serving it. "There is no method to remove cached DNS records" (`moura2019ttl`).

> **Tradeoff (the ledger entry):** Putting names behind a hierarchy of caches costs control over when a change takes effect (up to one TTL, possibly more); accepted because without caching every lookup would reach the authoritative servers.

---

## 3. TTL: the dial between freshness, load and agility

The TTL on a record is a time limit on how long a copy may be kept in a cache (`rfc1034concepts`). A TTL of zero means the record may be used only for the transaction in progress and not cached (`rfc1035spec`). Later specification text fixes the value range: an unsigned number from 0 to 2,147,483,647 seconds (`rfc2181clarify`).

Several forces pull the TTL in two directions. The measurement study of DNS TTL names the trade-off between caching and agility (`moura2019ttl`):

| Pulls toward a **longer** TTL | Pulls toward a **shorter** TTL |
| :--- | :--- |
| fewer queries reach the authoritative servers, and answers come faster from a cache hit; long TTLs "reduce latency seen by clients, reduce server load" | a change (failover, migration) takes effect sooner, because the TTL is "a necessary transition delay" |
| lower cost where DNS is metered: "Longer caching results in lower cost if DNS is metered" | DNS-based load balancing and DDoS scrubbing need agility (DDoS scrubbing services (services that filter attack traffic before it reaches the origin) "use DNS to redirect traffic during an attack") |
| cached answers keep names resolving through a DNS-provider attack shorter than the TTL | |

The study does not give one best number. For general zone owners it recommends "longer TTLs: at least one hour, and ideally 4, 8, or 24 hours". For users of DNS-based load balancing or DDoS-prevention it says TTLs "may be as short as 5 minutes, although 15 minutes may provide sufficient agility for many operators" (`moura2019ttl`).

**The planned-change procedure.** The oldest specification already describes it: if a change can be anticipated, reduce the TTL before the change, and raise it again afterwards (`rfc1034concepts`). A managed-DNS vendor gives the same advice: when changing settings for a name already in use, specify a shorter value first (for example 300 seconds) and increase it after confirming the new settings are correct (`awsdocs2026r53ttl`). The reduction must happen at least one *old* TTL before the change, otherwise caches that fetched the long-lived record just before you lowered it still hold it. That last sentence is inference from the TTL definition, not a quoted claim.

**What happens when the authoritative side is unreachable.** A resolver may keep an expired record and serve it when it cannot refresh. This is the *serve-stale* mechanism; it recommends a TTL of 30 seconds for stale records and a maximum stale timer that "is between 1 and 3 days" (`rfc8767servestale`). Inference: that turns a DNS-provider outage into a degradation for names that were already cached, at the price of serving possibly outdated addresses.

**What the demo shows.** [`code/dns-ttl`](code/dns-ttl/main.go) runs one resolver against one record that flips at virtual time 60 (times and TTLs are abstract virtual units), once with TTL 30 and once with TTL 300. Both runs use the same 11 scripted lookup times, which the demo prints: t = 0, 10, 20, 40, 50, 70, 80, 100, 110, 200, 310. It prints:

| | TTL 30 | TTL 300 |
| :--- | :--- | :--- |
| cache hits | 5 | 9 |
| upstream queries | 6 | 2 |
| first lookup that saw the new address | t=70 | t=310 |
| "stale window" printed by the demo | 10 | 250 |

The demo treats an entry as expired once its age reaches the TTL: the entry fetched at t=40 with TTL 30 is a MISS at t=70. The demo's "stale window" is the time from the flip to the *first scripted lookup that returned the new address*. For TTL 30 that is exact: the entry fetched at t=40 expires at t=70, so the true staleness is 70 − 60 = 10. For TTL 300 it is a sampling artefact. The entry fetched at t=0 expires at t=300, so the true staleness is 300 − 60 = 240, and the demo prints 250 only because its next lookup was at t=310. In the worst case an entry fetched just before the flip stays stale for the whole TTL (`rfc2181clarify`: the TTL is a maximum). The demo models one resolver with exact TTL expiry: it does not model resolvers that cap or raise TTLs.

> **Tradeoff (the ledger entry):** A short TTL costs more upstream queries and more exposure to a DNS-provider outage; accepted only for names you must be able to repoint in minutes, with the TTL lowered *before* planned changes and not left low forever.

---

## 4. Geo-DNS: answering per location

**What it is.** The authoritative server returns different answers depending on where it believes the asker is. Route 53's geolocation routing, for example, chooses resources by "the location that DNS queries come from" (`awsdocs2026r53geo`).

**What it actually sees.** The authoritative server sees the address of the query's sender, and "since most queries come from Intermediate Recursive Resolvers, the source address is that of the Recursive Resolver rather than of the query originator" (`rfc7871clientsubnet`). That is fine when the resolver is near its users, and wrong when it is not: some resolvers serve clients that are "often not topologically close" (`rfc7871clientsubnet`). The EDNS Client Subnet (ECS) option addresses this by carrying a truncated prefix of the client's address to the authoritative server, which also marks in its response the network the answer is valid for (`rfc7871clientsubnet`). Route 53 documents both behaviours: without ECS support at the resolver it "uses the source IP address of the DNS resolver to guess where the user is"; with ECS it uses the shortened client address (`awsdocs2026r53edns`).

**Costs of ECS.** The RFC itself lists them: enabling ECS "will significantly increase the size of the cache, reduce the number of results that can be served from cache, and increase the load on the server", and it carries privacy shortcomings that the document says need a revision (`rfc7871clientsubnet`). Per-prefix answers are the price of per-location answers.

**The gaps.** Geolocation works by mapping IP addresses to locations; some addresses are not mapped, and without a default record Route 53 returns "no answer" for queries from unmapped locations or from locations with no record (`awsdocs2026r53geo`). A geo policy with no default is a silent failure for part of your audience (F10, listed under Failure modes below).

**Failover with health checks.** Route 53 health checkers send requests every 10 seconds or every 30 seconds, and Route 53 "changes the status to unhealthy after the number of consecutive failures set by the failure threshold (default 3)" (`awsdocs2026r53hcdet`). Detection time is therefore of the order of interval × threshold, which is then followed by the cache lifetime of the old answer. Worked example A below turns this into numbers.

**What the demo shows.** The Geo-DNS part of [`code/dns-ttl`](code/dns-ttl/main.go) takes a table of invented distances (Mumbai 5 to its nearest region, New York 5, Berlin 12 to Dublin; the distance is the demo's abstract score, not kilometres) and returns the nearest region's address for each client. It prints Mumbai → `192.0.2.30`, New York → `203.0.113.10`, Berlin → `198.51.100.20`. The distances are *given to the program as input*. The regions are the demo's own, not the spine's `eu-west` and `us-east`, and the module does not map its addresses to any region. The demo does not show how a location is inferred from a source address or from ECS, which is the hard part.

### Rules people get wrong

* **"Geo-DNS sends each user to the nearest region."** It sends each *resolver* to the nearest region unless ECS is in play, and mapping errors are real (`rfc7871clientsubnet`, `awsdocs2026r53edns`).
* **"Geo-DNS handles failover."** Geo-DNS chooses by location; failover needs health checks tied to the records, and then still waits out the TTL (`awsdocs2026r53hcdet`, `rfc2181clarify`).

> **Tradeoff (the ledger entry):** Per-location answers cost larger resolver caches, a lower cache hit rate, a privacy exposure through ECS, and an unmapped-location gap; accepted because the alternative is every user paying cross-region latency to a single answer.

---

## 5. Anycast: one address, many places

**What it is.** The same service address is advertised from multiple, independent locations ("anycast nodes"), and the routing system delivers each packet to one of them (`rfc4786anycast`). Anycast is not DNS-specific, but it is used heavily for DNS: several root DNS server operators, and commercial DNS authority server operators, have distributed their servers this way (`rfc4786anycast`). Across the Internet the advertisement is made with BGP (Border Gateway Protocol), whose routes can be advertised and withdrawn (`rfc4271bgp`). The *catchment* of a node is the part of the network whose packets the routing system sends to that node (the full definition, quoted, is in the rules below).

```mermaid
flowchart LR
    C1["Client in Europe"] --> N1["Node eu: advertises 192.0.2.1"]
    C2["Client in Asia"] --> N2["Node ap: advertises 192.0.2.1"]
    C3["Client in US"] --> N3["Node us: advertises 192.0.2.1"]
    N3 -. "route withdrawn if unhealthy: catchment moves to a remaining node (N1 is one example)" .-> N1
```

**Availability signalling.** The recommended coupling is between the service's health and the route advertisement: availability triggers the advertisement and non-availability triggers the withdrawal, and nodes should be configured so that rapid advertisement and withdrawal oscillations do not occur (`rfc4786anycast`). With the route withdrawn, the routing system sends that node's catchment to other nodes (inference from the catchment definition). No TTL is involved, because the address did not change. How long the routing system takes to converge after a withdrawal is not given by the sources, so this module states no figure for it.

**The caveat the slogan hides.** The routing system makes the node selection on the client's behalf, and "since it is usually a requirement that a single client-server interaction is carried out between a client and the same server node for the duration of the transaction", the selection "ought to be stable for substantially longer than the expected transaction time" (`rfc4786anycast`). The Internet Architecture Board (IAB) document is blunter: most stateful transports such as TCP "do not understand the properties of anycast; hence, they will fail probabilistically, but possibly catastrophically, when using anycast addresses in the presence of 'normal' routing dynamics"; if packets go to a new node that has no state for the transaction, "the session will be reset" (`rfc7094anycast`). The RFC records the argument that failures involving state matter less in practice, "because the vast majority of DNS queries are UDP" (`rfc7094anycast`). The anycast BCP's own example of a service that fits the model is one "carried out using a single packet request and a single packet reply (e.g., DNS transactions over UDP transport)" (`rfc4786anycast`). Inference: DNS over UDP fits; long downloads over TCP fit poorly.

**The disaster path: withdrawal as a failure amplifier.** On 4 October 2021 Facebook's DNS servers disabled their BGP advertisements when they could not reach the data centers, as a health measure. A command issued during maintenance took down the backbone, so every DNS location declared itself unhealthy and withdrew its route. "The end result was that our DNS servers became unreachable even though they were still operational" (`janardhan2021outage`). The mechanism is the health-coupled withdrawal that the RFC recommends; the incident shows that a health signal measuring *the backbone* withdraws every node at once when the backbone fails. The write-up also says the loss of DNS broke many of the internal tools needed to investigate (`janardhan2021outage`).

| | Geo-DNS | Anycast |
| :--- | :--- | :--- |
| Where the choice is made | the authoritative server, per query | the routing system, per packet |
| Address the client uses | different per answer | the same everywhere |
| Failure takes effect | after caches expire (up to the TTL) | when the route is withdrawn and routing converges (no TTL) |
| Weak spot | location guess from the resolver address; stale caches | stateful connections can break if the best node changes; withdrawal logic can misfire |

This comparison is the module's synthesis of the cited sources.

**What the demo shows.** The Anycast part of [`code/dns-ttl`](code/dns-ttl/main.go) only *prints a paragraph* describing the concept. There is no simulation of BGP, catchments or withdrawal. Anycast is therefore a load-bearing section without a runnable demo.

### Rules people get wrong

* **"Anycast means automatic failover with zero client impact."** Existing TCP connections to a node that disappears are reset, and routing changes can move a live flow to a different node (`rfc7094anycast`).
* **"Anycast sends you to the geographically nearest node."** It sends you to the node the routing system selects, the node's "catchment": "the topological region of a network within which packets directed at an Anycast Address are routed to one particular node" (`rfc4786anycast`). The catchment is topological, not a distance. That routing selection is also policy-driven is our inference.

> **Tradeoff (the ledger entry):** Anycast costs state-sensitivity (long TCP sessions can break on route change) and the risk that a health-coupled withdrawal removes every node at once; accepted for short, stateless exchanges like DNS where failover without a TTL wait matters more.

---

## 6. CDN: caches at points of presence

**What it is.** A content delivery network (CDN) is a distributed set of caches near users. CloudFront serves content "through a worldwide network of data centers called edge locations", and routes a request to the location with the lowest latency (`awsdocs2026cloudfrontwhat`). Its points of presence are "also known as POPs or edge locations" (`awsdocs2026cloudfrontdelivery`). A CDN is a *shared cache* in the HTTP sense: "a cache that stores responses for reuse by more than one user" (`rfc9111caching`).

**The pull path.** On a request, the POP checks its cache. On a miss it forwards the request to the origin, forwards the first bytes to the user as they arrive, and "adds the object to the cache for the next time" (`awsdocs2026cloudfrontdelivery`). Content is *pulled* on demand. Pre-populating a CDN is a separate step in the deployment process (`azuredocs2026cdn`: "you could predeploy the content to the CDN as part of your build script"). Whether a given vendor offers a true "push" mode is not established by the sources in this module.

**Tiers.** A single layer of POPs means every POP can miss independently. A common answer is a hierarchy (inference: no fetched source compares the designs):

```mermaid
flowchart TD
    V["Viewers"] --> P1["POP A"]
    V --> P2["POP B"]
    P1 --> RC["Regional or upper-tier cache"]
    P2 --> RC
    RC --> OS["Origin shield (optional single layer)"]
    OS --> O["Origin"]
```

* CloudFront has *regional edge caches* between the origin and the POPs; they have larger caches, so content that has stopped being popular enough to stay at a POP can still be served nearby, and "all of the POPs in a region share a local cache" (`awsdocs2026cloudfrontdelivery`).
* CloudFront Origin Shield adds a single layer so that requests from all caching layers reach the origin from one location, and the origin can retrieve each object with "a single origin request", resulting in "as few as one request going to your origin" (`awsdocs2026cloudfrontshield`).
* Cloudflare's Tiered Cache divides data centers into lower and upper tiers, and "concentrates connections to origin servers so they come from a small number of data centers rather than the full set of network locations" (`cloudflaredocs2026tiered`).
* Akamai's description of its own platform: an edge cluster that lacks content asks a *parent cluster* rather than the origin, with offload "in the high 90's" for customers with very large content footprints, and "the origin needs only to manage connections with a few dozen parent clusters" (`nygren2010akamai`).

**Hit ratio, and what destroys it.** The *cache hit ratio* is the proportion of requests a cache answers from its own stored copy (`awsdocs2026cloudfronthitratio`); for a POP it is that POP's ratio. An origin shield does not change the POP's ratio. It reduces what reaches the origin, so origin offload rises (`awsdocs2026cloudfrontshield`). The POP ratio rises with the longest practical `max-age` (section 7), and falls when the *cache key* is fragmented. The cache key is the set of request attributes a cache uses to decide that two requests may share one stored copy; caching on query-string parameters, cookie values or request headers adds attributes to the key and so creates one cached copy per distinct combination (`awsdocs2026cloudfronthitratio`). Origin offload is the complement: `1 − (origin fetches ÷ requests)`.

**Why a CDN also helps dynamic traffic.** Akamai describes "effective use of persistent connections with the origin", so the origin maintains connections to a few parents instead of to many edge clusters (`nygren2010akamai`); CloudFront "keeps persistent connections with origin servers so objects are fetched from the origins as quickly as possible" (`awsdocs2026cloudfrontdelivery`). The latency motivation is distance: Akamai's table reports one round-trip time per distance band: 16 ms for 500–1,000 miles, 48 ms for about 3,000 miles, and 96 ms for about 6,000 miles, with throughput under standard TCP "inversely related to network latency or round trip time" (`nygren2010akamai`). These are the paper's figures for 2010, printed per distance band; use them for shape, not as present-day constants.

**What the demo shows.** [`code/cdn-cache`](code/cdn-cache/main.go) simulates one edge cache with TTL 200 in front of an origin, assuming 10 ms for a hit and 100 ms for an origin fetch (both assumptions of the demo), over 13 scripted requests for three objects (`app.js`, `logo.png`, `hero.mp4`) at these virtual times: `app.js` at 0, 10, 60, 190, 210, 420, 430; `logo.png` at 50, 220, 300, 320; `hero.mp4` at 150, 250:

| Outcome | Count |
| :--- | :--- |
| HIT | 7 |
| MISS (first fetch) | 3 |
| EXPIRED (re-fetched after TTL) | 3 |

Hit ratio 7 ÷ 13 = 53.8 %. Origin fetches 6, so origin offload (13 − 6) ÷ 13 = 53.8 %. Average latency (7 × 10 + 6 × 100) ÷ 13 = 51.5 ms against 100 ms with no CDN. The demo prints this as "48.5% faster", which is a 48.5 % lower average latency, or 1.94 times the speed; the demo's word "faster" is loose. The demo treats an entry as expired once its age reaches the TTL, as the DNS demo does. Two simplifications matter: the demo treats an `EXPIRED` entry as a *full* origin fetch at 100 ms (it does not model a conditional request that returns `304`, covered in the next section), and it has one POP and no tiers. Request collapsing, purge and origin shield have no demo.

### Rules people get wrong

* **"A CDN is only for static files."** Dynamic responses can use the edge's persistent origin connections and, where headers allow, caching (`nygren2010akamai`, `awsdocs2026cloudfrontdelivery`). A CDN is "less useful" when content has a low hit rate or is private (`azuredocs2026cdn`).
* **"The CDN cannot be a single point of failure because it is distributed."** The same guidance lists the CDN as "a potential single point of failure for an application" (`azuredocs2026cdn`). On 8 June 2021 Fastly reported that a valid customer configuration change triggered a software bug that caused 85% of its network to return errors; the disruption was detected within one minute, and "Within 49 minutes, 95% of our network was operating as normal" (`fastly2021outage`). A distributed network that shares one software version fails together (inference from the Fastly account).

> **Tradeoff (the ledger entry):** A CDN costs a second place where stale copies live and a new shared dependency in the request path; accepted because it removes most origin traffic and most cross-region round trips for cacheable content.

---

## 7. Controlling the edge cache from the origin

The origin tells caches what to do with `Cache-Control` response directives. Summaries below are from the HTTP caching specification (`rfc9111caching`) unless noted.

| Directive | What it does |
| :--- | :--- |
| `max-age=N` | the response is fresh while its age is below N seconds (`rfc9111caching` states the test; the demos treat age equal to the TTL as expired) |
| `s-maxage=N` | for a *shared* cache, overrides `max-age` and `Expires`; it incorporates the semantics of `proxy-revalidate` |
| `no-cache` | a stored response may not be used for another request without successful validation with the origin |
| `no-store` | a cache must not store any part of the request or response |
| `private` / `public` | `private` restricts storage to a private cache; `public` allows storing responses that would otherwise be prohibited |
| `must-revalidate` / `proxy-revalidate` | once stale, may not be reused without validation (the second applies to shared caches only) |
| `stale-while-revalidate=N` | caches may serve a stale response while revalidating in the background (`rfc5861stale`) |
| `stale-if-error=N` | caches may serve a stale response when "an error -- e.g., a 500 Internal Server Error, a network segment, or DNS failure -- is encountered" (`rfc5861stale`) |

Two points that people reverse: `no-cache` does not mean "do not cache", it means "validate first"; `no-store` is the "do not keep it" directive, and even it "is not a reliable or sufficient mechanism for ensuring privacy" (`rfc9111caching`). A cache must not generate a stale response if an explicit in-protocol directive such as `no-cache`, `must-revalidate`, `s-maxage` or `proxy-revalidate` prohibits it (`rfc9111caching`).

**Validation.** When a stored response is stale, a cache can send a *conditional request* using validators from the stored response; a `304 (Not Modified)` response means the stored response can be updated and reused (`rfc9111caching`). The server uses `304` when a conditional request would have produced `200 OK` but for the condition evaluating false, so no representation needs to be transferred (`rfc9110semantics`). `If-None-Match` compares entity tags, and a weak comparison is used (`rfc9110semantics`). If a validation attempt gets a `5xx`, the cache "can either forward this response to the requesting client or act as if the server failed to respond", in which case it may send a stored response where its constraints allow, or retry the validation (`rfc9111caching`).

**Targeting a CDN separately.** `CDN-Cache-Control` lets an origin set cache directives for CDN caches separately from other caches (`rfc9213cdncc`). That allows a long edge lifetime with a short browser lifetime.

**Heuristic freshness.** Where no explicit expiry is given, a cache "MAY assign a heuristic expiration time"; it "MUST NOT use heuristics to determine freshness when an explicit expiration time is present" (`rfc9111caching`). A response with no `Cache-Control` may still be cached through a heuristic expiry derived from a validator such as `Last-Modified` (inference from the rule: the RFC's heuristic applies where such a field is present).

**Changing content that is already out there: invalidate or rename.** Invalidation removes a file from edge caches before it expires; the alternative is to serve a new version under a different name. The CloudFront guidance prefers versioned names for files that change, because a user may continue to see the old version from a cache the invalidation cannot reach: "the user has a version cached either locally or behind a corporate caching proxy" (`awsdocs2026cloudfrontinvalidation`).

**The purge stampede.** When a popular object expires or is purged, many viewers can ask for it at once. CloudFront's *request collapsing* handles this at an edge location: when additional requests for the same object, with the same cache key, arrive before the response to the first request, CloudFront pauses them, and "sends the response from the original request to all the requests that it received while it was paused" (`awsdocs2026cloudfrontcollapse`). Collapsing is defined for requests with the same cache key, so a fragmented key multiplies the origin requests. Nginx's equivalent, `proxy_cache_lock`, is *off by default*; when on, "only one request at a time will be allowed to populate a new cache element" (`nginxdocs2026proxy`). Eviction policies and the general stampede, penetration and avalanche taxonomy are surveyed in [HLD 5](../../01-scalability-building-blocks/03-distributed-caching/README.md); this module cites only the edge's own mechanisms.

### Rules people get wrong

* **"`no-cache` means the CDN won't cache it."** It means the CDN must revalidate before reuse (`rfc9111caching`).
* **"A purge is instant and global."** The sources here establish that caches outside the CDN are out of a purge's reach (`awsdocs2026cloudfrontinvalidation`). They do not give a propagation time, so this module states none, and its worked example treats simultaneous misses as an assumption.
* **"A purge is harmless."** It converts a warm cache into simultaneous misses at every POP (see the worked example).

> **Tradeoff (the ledger entry):** Versioned file names cost a build step and a change in every reference to the file; accepted because they make "which version does this user see" a property of the URL instead of the state of every cache between you and them.

---

## 8. Reverse proxy and API gateway

**Definitions.** RFC 9110 defines a gateway (also called a reverse proxy), paraphrased here: an intermediary that acts as an origin server for the outbound connection but translates received requests and forwards them inbound to other servers. Gateways "are often used to encapsulate legacy or untrusted information services, to improve server performance through 'accelerator' caching, and to enable partitioning or load balancing of HTTP services across multiple machines" (`rfc9110semantics`). Nginx documents the same job: "proxying is typically used to distribute the load among several servers, seamlessly show content from different websites, or pass requests for processing to application servers over protocols other than HTTP" (`nginxdocs2026reverseproxy`).

**An API gateway is a reverse proxy plus API-level policy.** That is a convention across the vendors, not a standard; each product names the policy set differently. What the sources agree on:

| Responsibility | Source |
| :--- | :--- |
| Routing many services (and versions, instances) behind one endpoint | `azuredocs2026gatewayrouting` |
| Offloading cross-cutting concerns from every service: client-facing TLS, authentication, monitoring, protocol translation, throttling | `azuredocs2026gatewayoffloading` |
| Aggregating several backend calls into one client call | `azuredocs2026gatewayaggregation` |
| Throttling and quotas on APIs | `awsdocs2026throttle` |

**Products, as documented.** Envoy describes itself as "an L7 proxy and communication bus designed for large modern service oriented architectures", whose core "is an L3/L4 network proxy" (layers 3 and 4: network and transport) with a pluggable filter chain and an additional HTTP L7 filter layer; its routing is "most useful when using Envoy as a front/edge proxy" and it is also leveraged "when building a service to service mesh" (`envoydocs2026whatis`). Nginx proxies to HTTP and non-HTTP servers by directive (`nginxdocs2026reverseproxy`). Kong Gateway "runs in front of any RESTful API and can be extended through modules and plugins" (`kongdocs2026gateway`). Amazon API Gateway is an AWS service for "creating, publishing, maintaining, monitoring, and securing REST, HTTP, and WebSocket APIs" (`awsdocs2026apigateway`).

```mermaid
flowchart LR
    C["Client"] --> T["TLS termination"]
    T --> A["Authenticate"]
    A --> RL["Throttle"]
    RL --> RT["Route by path or host"]
    RT --> LB["Pick an instance"]
    LB --> S["Service"]
```

**The demo's pipeline.** [`code/api-gateway`](code/api-gateway/main.go) runs 11 scripted requests through exactly that order (TLS termination is described in comments, not simulated): token check, per-client throttle, route by longest path prefix, round-robin across instances. Its arrivals are clientA at t = 0, 1, 2, 3, 4, 5 and 60; clientB at 20; clientC at 30 and 70; clientD at 40; each client has its own bucket. Its clock is virtual and its time units are abstract. Its output:

* eight responses are `200`: requests 1 to 5, 8, 10 and 11;
* request 6 (`clientA`, `t=5`) is `429`: the bucket starts full at 5 tokens (one token admits one request; one bucket per client) and refills 0.1 per virtual time unit, and a rejected request consumes no token. Requests at t=0 to 4 spend the burst, leaving 0.4 tokens; at t=5 the bucket refills to 0.4 + 0.1 = 0.5 tokens, below one, so the request is rejected. It reaches the cap of 5 at t=50, so `clientA`'s request at t=60 passes;
* request 7 (bad token) is `401` and never reaches the throttle;
* request 9 (`/unknown/x`) is `404` *after* the throttle has passed it, because the throttle runs before routing;
* requests are numbered in arrival order; the routed `/users` requests are 1, 3, 4, 5, 8 and 10, and they alternate `user-svc-1` and `user-svc-2`; the round-robin pointer (one counter per route prefix) advances only when a request is routed to an instance, so the rejected request and the `404` for `/unknown/x` (which returns before load balancing) do not move it. The `/orders` requests are 2 and 11, both to `order-svc-1`.

What the demo does not show: real TLS, real proxying, health checks, timeouts, retries or connection pools. Section 9 covers those, without a demo. The token-bucket algorithm's general theory and its alternatives are surveyed in [HLD 15](../../05-resiliency-reliability-observability/01-resilience-patterns/README.md), and round-robin and other balancing algorithms in [HLD 4](../../01-scalability-building-blocks/02-load-balancing/README.md); neither is re-derived here. For the gateway itself, the only claim made here is about placement: Amazon API Gateway states that it throttles with the token bucket algorithm and that throttles and quotas are "applied on a best-effort basis and should be thought of as targets rather than guaranteed request ceilings" (`awsdocs2026throttle`).

### Rules people get wrong

* **"A gateway and a load balancer are the same box."** They are different functions that are often deployed together. The gateway's distinct job is policy and routing at the API surface; the balancing job is [HLD 4](../../01-scalability-building-blocks/02-load-balancing/README.md).
* **"Envoy is a sidecar and Nginx is a gateway."** Both are general proxies that can be run at the edge or beside services; Envoy's own page describes both uses, the front/edge proxy and the service-to-service mesh (`envoydocs2026whatis`).
* **"Put policy in the gateway and the services stay simple."** True for cross-cutting policy: the offloading pattern says it "simplifies application development by centralizing cross-cutting concerns" (`azuredocs2026gatewayoffloading`), at the cost of making the gateway a shared dependency (next section).

> **Tradeoff (the ledger entry):** A gateway costs a single shared hop whose misconfiguration or overload affects every service; accepted because the alternative is every service re-implementing TLS, authentication, throttling and monitoring, and drifting apart.

---

## 9. The gateway under failure

The module's gateway is generic. Where this section quotes Nginx's defaults, those are one product's defaults, used to show what a real proxy does by default. They are not the defaults of the concert platform's gateway, which the platform team must set. Worked example C assumes the platform sets `proxy_next_upstream_tries 3` and keeps the 60 s read timeout; those are assumptions (ours), labelled there.

**It is a single point of failure and a bottleneck unless designed not to be.** Microsoft's pattern pages say this in their gateway patterns: the gateway "can introduce a single point of failure" and "can introduce a bottleneck" (`azuredocs2026gatewayrouting`); the aggregation page says it "might introduce a single point of failure" (`azuredocs2026gatewayaggregation`). The offloading page adds: "The gateway must be provisioned to handle peak traffic bursts, not just average load. Under-provisioning the gateway to reduce cost directly degrades performance for every service behind it"; run multiple instances, and use "connection draining or graceful shutdown mechanisms so that removing or restarting a gateway instance doesn't drop active sessions" (`azuredocs2026gatewayoffloading`).

**Timeouts decide how long a stall holds resources.** Nginx's default `proxy_connect_timeout` and `proxy_read_timeout` are both 60 seconds, and the read timeout "is set only between two successive read operations" (`nginxdocs2026proxy`). A slow upstream that trickles bytes can therefore keep a connection open far longer than 60 seconds (inference from that definition).

**Retries decide whether a stall becomes a storm or a duplicate.** A method is *idempotent* when multiple identical requests have the same intended effect on the server as one such request (`rfc9110semantics`). By default Nginx passes a request to the next server on `error` and `timeout` only (`proxy_next_upstream error timeout`). The number of tries is unlimited by default (`proxy_next_upstream_tries 0`, where "the 0 value turns off this limitation"), and "normally, requests with a non-idempotent method (POST, LOCK, PATCH) are not passed to the next server" once a request has been sent to an upstream, unless `non_idempotent` is configured (`nginxdocs2026proxy`). The companion `proxy_next_upstream_timeout` limits how long a request can be passed to the next server, and its default of 0 sets no limit (`nginxdocs2026proxy`). The non-idempotent rule is the protection against double-charging; the opening scene's setting to retry `POST` removes it. Retry policy (backoff, jitter, budgets) is owned by [HLD 15](../../05-resiliency-reliability-observability/01-resilience-patterns/README.md), and the idempotency-key remedy by [HLD 13 · Delivery Semantics](../../04-asynchronous-processing/02-delivery-semantics/README.md); this module states only the edge's role: the edge proxy is where an unsafe retry setting is most likely to be placed.

**Status codes the gateway emits.** A gateway reports upstream trouble as `502` ("received an invalid response from an inbound server"), `504` ("did not receive a timely response from an upstream server"), or `503` (temporarily unable to handle the request, optionally with `Retry-After`) (`rfc9110semantics`). It reports throttling as `429` (`rfc6585status`).

**Who the client is.** Once a proxy sits between client and service, the service sees the proxy's address. The standard `Forwarded` header lets proxies disclose the original address, but it "cannot be relied upon to be correct, as it may be modified, whether mistakenly or for malicious reasons, by every node on the way to the server, including the client making the request" (`rfc7239forwarded`). A rate limit keyed on a client address taken from a header the client can set is bypassable (inference; the header's untrustworthiness is the RFC's).

**What a JWT is.**

- A compact way to carry **claims** (facts such as who the user is) as a JSON object (`rfc7519jwt`).
  - The suggested pronunciation is "jot" (`rfc7519jwt`).
- The claims are placed in a signed (JWS) or encrypted (JWE) structure (`rfc7519jwt`).
  - The text form is base64url parts separated by periods (`rfc7519jwt`).
  - The common signed form has three: header, payload, signature.
- **Signed is not secret**
  - Anyone holding a signed token can decode and read its payload.
  - So never put a password or other secret in it.
- **Compared with a session ID** (our summary)
  - Session ID: the server stores the session and looks it up on each request.
  - JWT: the server checks the signature and needs no stored session.
  - The price: a token is hard to revoke before it expires.
- The client can keep it in a cookie or in browser local storage.

**Authentication at the edge, and what the services may assume.** A gateway can handle authentication "on behalf of backend services" (`azuredocs2026gatewayoffloading`). For JSON Web Tokens (JWTs), the relying party "MUST validate the audience value" when one issuer issues tokens for several relying parties (`rfc8725jwt`), and expiry checks can allow a small leeway, "usually no more than a few minutes", for clock skew (`rfc7519jwt`). Two consequences. First, a gateway whose clock drifts beyond that leeway accepts or rejects tokens wrongly (F9, listed under Failure modes below). Second, the common belief that "services trust the edge and never re-verify" is contested; see the disagreements section.

**Plaintext behind the gateway.** Terminating client TLS at the gateway is a normal use, and the offloading pattern's diagram has the gateway "validate the backend certificate and re-encrypt traffic over a separate TLS connection to the backend service" (`azuredocs2026gatewayoffloading`). The same page says: "If the gateway terminates TLS, reestablish TLS to the backend. Don't forward traffic over unencrypted HTTP" (`azuredocs2026gatewayoffloading`).

> **Tradeoff (the ledger entry):** Conservative retry settings (no retry of non-idempotent methods, a bounded number of tries) cost some failed requests that a retry would have rescued; accepted because a rescued `POST /orders` and a duplicated one look identical to the gateway.

---

## Failure modes

Course codes: F1 single point of failure · F2 hot spot · F3 retry storm or thundering herd · F4 cascading failure · F5 split brain or divergence · F6 stale or lost write · F7 duplicate or lost message · F8 unbounded growth · F9 time and clock assumptions · F10 silent failure. (These codes are this course's own synthesis; see Unsupported.)

| Code | How it appears at the edge | Section | Guard |
| :-: | :--- | :--- | :--- |
| **F1** | the CDN, the gateway, or the DNS provider is the shared dependency; a withdrawn anycast route can remove every DNS node | 2, 3, 5, 6, 9 | multiple gateway instances; a second DNS provider or serve-stale; health signals that do not fail all nodes at once |
| **F2** | a flash crowd on one object or one route (the event page at on-sale) | 6, 7 | tiering, request collapsing, origin shield |
| **F3** | a purge makes every POP miss together; gateway retries multiply slow requests | 7, 9 | collapsing; bounded retry tries and timeouts |
| **F4** | a slow origin makes gateway connections pile up for up to the timeout; the overload spreads to every service behind the gateway | 9 | timeouts per route; headroom for bursts; draining |
| **F5** | during one TTL, different resolvers return different addresses | 3 | a policy, not a mechanism: design so both addresses serve correctly during the change |
| **F6** | a cached DNS answer, a cached negative answer or a cached page outlives the change | 2, 3, 7 | lower TTL before a change; versioned names; a short `s-maxage` bounds how long the page can outlive a change (`stale-while-revalidate` adds a window on top, so it bounds F6 rather than preventing it) |
| **F7** | a retried `POST` through the gateway is processed twice | 9 | do not retry non-idempotent methods; idempotency keys ([HLD 13](../../04-asynchronous-processing/02-delivery-semantics/README.md)) |
| **F8** | ECS multiplies resolver cache entries; a fragmented CDN cache key multiplies cached copies | 4, 6 | normalise the cache key; forward only the variation that changes the response |
| **F9** | TTL is a maximum not an exact time; JWT expiry leeway depends on synchronised clocks | 3, 9 | treat TTL as an upper bound; keep gateway clocks synchronised |
| **F10** | geo policy with no default returns "no answer" for unmapped locations; a spoofable forwarding header gives a wrong client; a resolver that enforces a minimum TTL silently ignores your lower value | 2, 3, 4, 9 | default records; trust only headers set by your own proxy; measure the real effective TTL |

---

## Worked example: the on-sale morning, with numbers

Every number is labelled **given** (from a cited source), **derived** (arithmetic shown) or **assumption (ours)**. Our invented figures stand for the spine and are not measurements.

### A. DNS failover budget for `tickets.example`

* Health checks: 10 s or 30 s intervals, with the failure threshold default of 3 — **given** (`awsdocs2026r53hcdet`). An automatic change needs a failover record set with health checks attached; the opening scene's single record has none, which is why it was repointed by hand (our inference from that description). The provider is assumed to be Route 53, whose figures these are; the opening scene names none (assumption, ours).
* Failure onset is t = 0, just after a check. Assumption (ours): the first failed check is one interval later, the threshold-th consecutive failure comes at detection time D = interval × threshold, and the authoritative answer changes at D. Detection time ≈ interval × threshold: 30 × 3 = **90 s** on the 30 s interval; 10 × 3 = **30 s** on the 10 s interval — **derived**. This is an order-of-magnitude figure: the service also aggregates results from many checkers (it reports healthy when more than 18 % of checkers say so, `awsdocs2026r53hcdet`), and the sources give no checker timing, so the figure is a model, not a measurement.
* The record changes when detection completes, at time D, by automatic health-check failover. The opening scene's runbook repoints by hand at 10:05, three minutes after the 10:02 failure; a manual change adds the on-call response time on top of this figure, and the bound above applies only to automatic failover. A resolver that fetched the old answer just before D holds it for up to one TTL more (`rfc2181clarify`: the TTL is a maximum). So the last cached client sees the new address at D + TTL — **derived** from that definition, assuming every resolver honours the TTL exactly. Only recursive resolvers are counted; OS and browser caches can hold answers longer, and the bound does not include them.
* Worst-case time under those assumptions, until a client with a cached answer sees the new address = detection + TTL — **derived**:

| TTL | 30 s interval, detection 90 s: total | 10 s interval, detection 30 s: total |
| :--- | :--- | :--- |
| 60 s | 150 s | 90 s |
| 300 s | 390 s | 330 s |
| 86,400 s (the opening scene) | 86,490 s ≈ 24 h | 86,430 s ≈ 24 h |

Resolvers that raise a very low TTL to their own minimum make the 60 s row of that table optimistic (`moura2019ttl`: many have minimum caching times of tens of seconds).

* Query cost. **Assumption (ours):** 100,000 distinct recursive resolvers each re-ask `tickets.example` once per TTL during a one-hour on-sale, with continuous demand. **Derived:** queries per hour = 100,000 × 3,600 ÷ TTL:

| TTL | queries per hour | per second |
| :--- | :--- | :--- |
| 60 s | 6,000,000 | ≈ 1,667 |
| 300 s | 1,200,000 | ≈ 333 |
| 3,600 s | 100,000 | ≈ 28 |

(This is an upper bound: it assumes every resolver is asked continuously.) **Assumption (ours):** the authoritative DNS provider can absorb these rates; no source gives its capacity. Given that assumption, the cost of a short TTL for this name is not capacity but the exposure of the section 3 table. If the DNS provider is unreachable, cached answers keep the name resolving for up to one TTL, which is the resilience `moura2019ttl` attributes to longer TTLs; beyond that, only resolvers that serve stale answers (`rfc8767servestale`) keep resolving.

* **One decision (ours), for the design exercise to test:** TTL 300 s on `tickets.example`, 60 s lowered at least 300 s before a planned migration (`rfc1034concepts` procedure; the 60 s value is ours, below the study's 5-minute figure for DNS-based load balancing, and the study gives no figure for migrations), 10 s health-check interval with threshold 3, and no serve-stale benefit counted in the 330 s figure. The 300 s TTL governs unplanned failover, so the worst case is about 330 s. The 60 s TTL applies only in the window before a planned migration. A multi-region design that could remove the wait is a load-balancing or anycast question, and this module does not count on anycast convergence (no source gives a time) ([HLD 4](../../01-scalability-building-blocks/02-load-balancing/README.md)).

### B. The purge, with and without collapsing

* On-sale load on the event page: 600,000 requests in the first 60 s — **assumption (ours)** — spread over 200 POPs — **assumption (ours)**.
* Per POP: 600,000 ÷ 60 ÷ 200 = **50 requests per second** — **derived**.
* Origin fetch time for the event page: 0.5 s — **assumption (ours)**, held fixed. Under overload a real fetch would be slower, so the figures below are if anything low. Requests that arrive at one POP while its first fetch is outstanding (arrival rate held at 50 per second): 50 × 0.5 = **25** — **derived**.
* **Assumption (ours), the worst case:** every POP misses on the same object within the same second after a global purge, and no source gives a propagation time, so this is a bound, not a measurement. Without collapsing, that is 200 POPs × 25 = **5,000** origin requests arriving together — **derived**. With collapsing, one fetch per POP: **200** — **derived**, from the described behaviour (`awsdocs2026cloudfrontcollapse`), counted per POP; a regional tier would reduce it further, so 200 is a bound. With an origin-shield layer the origin sees "as few as one request" per object (`awsdocs2026cloudfrontshield`).
* Origin capacity for rendering the event page: 2,000 requests per second — **assumption (ours)**. The 5,000 requests arrive during the 0.5 s fetch window, which is 10,000 requests per second, and that exceeds 2,000. The 200 collapsed requests over the same window are 400 per second, which does not.
* Peak-minute origin load, with the hit ratio held constant across the minute (assumption, ours), **derived**: with hit ratio h, origin requests in the minute = (1 − h) × 600,000. h = 0.95 → 30,000 (500 per second); h = 0.99 → 6,000 (100 per second). The demo's 53.8 % ([`cdn-cache`](code/cdn-cache/main.go)) is for a script with deliberately short TTL and few requests; it is not a prediction for this traffic.
* Fragmentation check: if the cache key included a per-user cookie and each viewer made only a few requests, most requests would be a first request under a new key, so the hit ratio would fall toward zero (inference from the separate-copies rule, `awsdocs2026cloudfronthitratio`).

### C. The gateway during the stall

* Offered load through one gateway: 1,000 requests per second, of which 200 are `POST /orders` and 800 are `GET /seats` — **assumption (ours)**. The opening scene's `us-east` gateway carries both regions after failover, so its real load is larger than this figure; the arithmetic below applies to any one gateway at the rate assumed.
* If upstreams stop answering, the gateway waits the default 60 s read timeout (**given**, `nginxdocs2026proxy`; keeping that value on the platform is an assumption, ours); assuming every stalled request waits the full timeout (**assumption (ours)**), in steady state, the mean number of held connections is the arrival rate times the mean time each request holds one (Little's law; see Unsupported). With one try, 1,000 × 60 = **60,000**. With the assumed tries of 3, a `GET` holds up to 180 s, so the held connections are 200 × 60 = 12,000 `POST` plus 800 × 180 = 144,000 `GET`, a total of **156,000** — **derived**. (A `POST` is not retried once sent, so it holds 60 s.)
* Three instances (assumption, ours), three attempts in total, one per instance: if each stalls, the hold is 3 × 60 = **180 s** — **derived**. The default Nginx settings are unlimited tries with no timeout bound (`proxy_next_upstream_tries 0`, `proxy_next_upstream_timeout 0`), so 180 s is not the default's worst case. Read as three attempts in total, as this module uses the term, the assumed `proxy_next_upstream_tries 3` gives this hold when each attempt ends at the read timeout. A trickling upstream (section 9) can stretch one try past 60 s, and the default `proxy_next_upstream_timeout 0` sets no total limit, so 180 s is not a hard bound unless the platform also sets a total timeout (`nginxdocs2026proxy`).
* A `POST` is not retried once sent (**given**), so the 200 `POST` per second hold their connection for 60 s and then fail with an upstream-error status (section 9 lists the codes a gateway uses). With `non_idempotent` set, a `POST` that timed out *after* the upstream accepted it can be executed again on another instance: that is the double charge.

### D. What the three demos print (checked by running them)

* `dns-ttl`: TTL 30 → 6 upstream queries, 5 hits, new address first seen at t=70; TTL 300 → 2 queries, 9 hits, first seen at t=310; the stale-window difference between printed (250) and true (240) is explained in section 3.
* `cdn-cache`: 13 requests, 7 hits, 6 origin fetches, hit ratio and offload 53.8 %, average 51.5 ms against 100 ms.
* `api-gateway`: 8 × `200`, 1 × `429`, 1 × `401`, 1 × `404`; round-robin alternation across `user-svc-1` and `user-svc-2`.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** Write a one-page ADR for the edge of `tickets.example` for the next on-sale. It must settle five decisions and state, for each, one alternative you rejected and the failure it would have caused on an on-sale morning like the opening scene.

1. **DNS TTL and failover.** Pick a TTL for the public name and a health-check interval. Compute the worst-case time until a cached client reaches the standby region, using the detection and TTL derivation in worked example A. Say when and how you lower the TTL before a planned migration.
2. **Cache key and freshness for the event page.** Write the `Cache-Control` (and, if you use it, `CDN-Cache-Control`) header for the event page HTML and for the versioned JavaScript bundle. Say what the cache key includes and what it must not include.
3. **Purge policy.** The page shows a wrong "sold out" badge. State how the team corrects it without a global purge, and what protects the origin if a purge does happen. Use the worked example B numbers: requests per POP per second, origin fetch time, POP count.
4. **Gateway retry and timeout policy.** For `GET /seats` and `POST /orders` separately: read timeout, number of tries, and whether a retry is allowed. Give the reason for each.
5. **Trust boundary.** Which checks does the gateway perform, which does the order service repeat, and why? Name the failure each repeated check would catch.

<details>
<summary>Check your answers after writing them</summary>

1. A defensible answer: TTL 300 s with 10 s health checks and threshold 3, giving about 30 + 300 = 330 s worst case for unplanned failover; lowered to 60 s at least one old TTL (300 s) before any planned migration, raised afterwards. Rejected: the one-day TTL, which on the opening morning keeps buyers on the dead `eu-west` for up to a day (worst case 86,430 s with a 10 s interval). Rejected also: TTL 5 s. It cuts the worst case only if resolvers honour it, and they may enforce their own minimums (`moura2019ttl`). Under worked example A's model it costs 100,000 × 3,600 ÷ 5 = 72,000,000 queries per hour (20,000 per second).
2. HTML: a short shared-cache lifetime (for example `s-maxage` of tens of seconds) with `stale-while-revalidate` so a refresh does not stall viewers (`rfc5861stale`). How old a "sold out" badge can be is bounded by `s-maxage` plus the stale-while-revalidate window, plus purge and resolver effects this module does not quantify; set those values to what the team accepts. Bundle: a content-hashed file name with a long `max-age`, so a new release is a new URL (`awsdocs2026cloudfrontinvalidation`). Cache key: path and only the query parameters that change the response; never a per-user cookie, which would drive the hit ratio toward zero (`awsdocs2026cloudfronthitratio`). Rejected: a fixed bundle name with a long `max-age`; a release on an on-sale morning would leave viewers on the old script for the whole `max-age`. The short HTML lifetime lowers the HTML hit ratio (section 6); that is the price of a fresh "sold out" badge. The browser's own lifetime for this HTML is not derived here; `CDN-Cache-Control` sets the edge lifetime separately.
3. Fix the data and let the short TTL expire, or invalidate one path instead of `/*` (the sources give no propagation time, so treat the TTL as the upper bound on the correction). If a purge happens, collapsing cuts the 5,000 requests of the worst case to 200, one per POP (`awsdocs2026cloudfrontcollapse`); an origin-shield layer reduces it further, to as few as one request per object (`awsdocs2026cloudfrontshield`). The origin must still be sized above the collapsed rate. Rejected: a global purge of `/*`, which produces the 5,000-request burst of the opening scene (worked example B).
4. `GET /seats`: a read timeout of about 5 s (assumption, ours: a stalled `GET` should fail fast enough to retry or show an error; worked example C shows the cost of the default 60 s), bounded tries (for example 2 attempts in total) and a total time bound. Rejected: retrying `POST /orders` as the opening scene did, which produces double charges (F7). `POST /orders`: no retry once sent (the Nginx default), and an idempotency key at the order service if clients retry (`nginxdocs2026proxy`; [HLD 13](../../04-asynchronous-processing/02-delivery-semantics/README.md)).
5. Gateway: TLS termination with re-encryption to the backend, token signature, expiry (with small leeway) and audience (`rfc8725jwt`, `rfc7519jwt`). Order service: re-checks that the caller is allowed to buy for *this* account, because "network location alone does not imply trust" (`rose2020zerotrust`). A gateway bypass, a misrouted internal call, or a forwarding header set by a client (`rfc7239forwarded`) would each otherwise pass unchecked. Rejected: trusting the gateway alone. Any request that reaches the order service without passing the gateway, such as a misrouted internal call, would then pass with no check.

</details>

**Why this exercise matters.** In an interview, naming DNS, a CDN and a gateway is the easy half. The marks are in saying what each one *remembers*, how long, and what happens to your system on the morning you change something. Each of the five decisions above is a place where a default (a day-long TTL, a global purge, a retried `POST`, trust in the edge) works until the first disaster.

---

## Where the literature disagrees

* **"Short TTL means better failover" (the usual interview shorthand).** This module's position: a short TTL speeds failover and costs queries (section 3), and a short TTL is a decision with a cost, not a default. The sources: the measurement study recommends "longer TTLs: at least one hour, and ideally 4, 8, or 24 hours", with short TTLs "an exception to our first recommendation" for DNS-based load balancing and DDoS prevention (`moura2019ttl`); the specification says the TTL "specifies a maximum time to live, not a mandatory time to live" (`rfc2181clarify`). The 1987 specification's guidance that TTLs "should be on the order of days for the typical host" (`rfc1034concepts`) predates current operations; the same paragraph gives the pre-change reduction procedure, which this module keeps.
* **"Geo-DNS sends the user to the nearest location."** The sources: the authoritative server sees "the IP address of the incoming query", which "is that of the Recursive Resolver rather than of the query originator" (`rfc7871clientsubnet`); Route 53 "uses the source IP address of the DNS resolver to guess where the user is" when ECS is absent (`awsdocs2026r53edns`). This module's position: the resolver is located, not the user, unless ECS is used.
* **"Anycast gives failover with zero client impact."** The sources: stateful transports "will fail probabilistically, but possibly catastrophically" under normal routing dynamics, and "the session will be reset" (`rfc7094anycast`). This module's position: failover without a TTL wait is kept; "zero impact" is not claimed.
* **"DNS round-robin: the resolver rotates answers."** The sources: the DNS protocol "doesn't guarantee ordering", and clients may reorder what they receive (`rfc1794loadbal`); Route 53 returns all values "in random order" (`awsdocs2026r53simple`). This module's position: the protocol does not fix the order, the Route 53 server randomises it, and the record set is not health-checked unless the product does so.
* **"Services trust the edge and never re-verify credentials."** The sources: zero trust holds that "network location alone does not imply trust", and access requests from inside a legacy network perimeter "must meet the same security requirements" (`rose2020zerotrust`). The offloading pattern describes the gateway as handling authentication "on behalf of backend services" (`azuredocs2026gatewayoffloading`). The two sources do not state the same rule. The pattern is about where authentication runs. The NIST (US National Institute of Standards and Technology) document is about what a service may assume from network location. This module's position: authentication stays at the gateway, and the service repeats the authorisation checks that depend on the caller's identity, because network location does not establish who is calling (`rose2020zerotrust`).
* **"Terminate TLS at the edge; the backend is plaintext."** (a practice some teams follow, which the sources below argue against) The sources: the offloading pattern has the gateway "re-encrypt traffic over a separate TLS connection to the backend service", and says "Don't forward traffic over unencrypted HTTP" (`azuredocs2026gatewayoffloading`). This module's position: client TLS may end at the gateway, but the backend leg is encrypted. The `api-gateway` demo prints the backend as plain HTTP "inside the private network" and labels that a concept; the module treats it as the demo's simplification, not as a recommendation.

---

## Sources

### (a) Papers, RFCs and specifications

- [RFC 1034: Domain Names — Concepts and Facilities](https://www.rfc-editor.org/info/rfc1034) — P. Mockapetris. IETF, November 1987. `rfc1034concepts` · accessed: 2026-12-10 · owns the DNS concept model, TTL as a cache time limit, and the "lower the TTL before an anticipated change" procedure
- [RFC 1035: Domain Names — Implementation and Specification](https://www.rfc-editor.org/info/rfc1035) — P. Mockapetris. IETF, November 1987. `rfc1035spec` · accessed: 2026-12-10 · owns record type numbers and meanings, and the zero-TTL rule
- [RFC 1794: DNS Support for Load Balancing](https://www.rfc-editor.org/info/rfc1794) — T. Brisco. IETF (Informational), April 1995. `rfc1794loadbal` · accessed: 2026-12-10 · owns "the DNS protocol doesn't guarantee ordering", and that clients "may reorder" what they receive
- [RFC 2181: Clarifications to the DNS Specification](https://www.rfc-editor.org/info/rfc2181) — R. Elz, R. Bush. IETF, July 1997. `rfc2181clarify` · accessed: 2026-12-10 · owns the TTL value range, "maximum not mandatory", and the CNAME exclusivity rule
- [RFC 2308: Negative Caching of DNS Queries (DNS NCACHE)](https://www.rfc-editor.org/info/rfc2308) — M. Andrews. IETF, March 1998. `rfc2308ncache` · accessed: 2026-12-10 · owns the TTL of cached negative answers
- [RFC 4271: A Border Gateway Protocol 4 (BGP-4)](https://www.rfc-editor.org/info/rfc4271) — Y. Rekhter (Ed.), T. Li (Ed.), S. Hares (Ed.). IETF, January 2006. `rfc4271bgp` · accessed: 2026-12-10 · owns BGP as the inter-AS routing protocol with route withdrawal
- [RFC 4786: Operation of Anycast Services (BCP 126)](https://www.rfc-editor.org/info/rfc4786) — J. Abley, K. Lindqvist. IETF, December 2006. `rfc4786anycast` · accessed: 2026-12-10 · owns the anycast definition, the catchment, health-coupled advertisement and withdrawal, and stable node selection
- [RFC 5861: HTTP Cache-Control Extensions for Stale Content](https://www.rfc-editor.org/info/rfc5861) — M. Nottingham. Independent Submission (Informational), May 2010. `rfc5861stale` · accessed: 2026-12-10 · owns `stale-while-revalidate` and `stale-if-error`
- [RFC 6585: Additional HTTP Status Codes](https://www.rfc-editor.org/info/rfc6585) — M. Nottingham, R. Fielding. IETF, April 2012. `rfc6585status` · accessed: 2026-12-10 · owns status 429
- [RFC 7094: Architectural Considerations of IP Anycast](https://www.rfc-editor.org/info/rfc7094) — D. McPherson, D. Oran, D. Thaler, E. Osterweil. IAB, January 2014. `rfc7094anycast` · accessed: 2026-12-10 · owns the stateful-transport failure under anycast
- [RFC 7239: Forwarded HTTP Extension](https://www.rfc-editor.org/info/rfc7239) — A. Petersson, M. Nilsson. IETF, June 2014. `rfc7239forwarded` · accessed: 2026-12-10 · owns the proxy-disclosure header and its untrustworthiness
- [RFC 7519: JSON Web Token (JWT)](https://www.rfc-editor.org/info/rfc7519) — M. Jones, J. Bradley, N. Sakimura. IETF, May 2015. `rfc7519jwt` · accessed: 2026-12-10 · owns the leeway for clock skew on time claims
- [RFC 7871: Client Subnet in DNS Queries](https://www.rfc-editor.org/info/rfc7871) — C. Contavalli, W. van der Gaast, D. Lawrence, W. Kumari. IETF, May 2016. `rfc7871clientsubnet` · accessed: 2026-12-10 · owns resolver-address geolocation, the ECS option and its cache and privacy costs
- [RFC 8725: JSON Web Token Best Current Practices (BCP 225)](https://www.rfc-editor.org/info/rfc8725) — Y. Sheffer, D. Hardt, M. Jones. IETF, February 2020. `rfc8725jwt` · accessed: 2026-12-10 · owns audience validation for JWTs
- [RFC 8767: Serving Stale Data to Improve DNS Resiliency](https://www.rfc-editor.org/info/rfc8767) — D. Lawrence, W. Kumari, P. Sood. IETF, March 2020. `rfc8767servestale` · accessed: 2026-12-10 · owns serve-stale, its stale-record TTL and its maximum stale timer
- [RFC 9110: HTTP Semantics](https://www.rfc-editor.org/info/rfc9110) — R. Fielding (Ed.), M. Nottingham (Ed.), J. Reschke (Ed.). IETF, June 2022. `rfc9110semantics` · accessed: 2026-12-10 · owns the gateway and reverse-proxy definition, idempotent methods, 304, 502, 503, 504 and conditional requests
- [RFC 9111: HTTP Caching](https://www.rfc-editor.org/info/rfc9111) — R. Fielding (Ed.), M. Nottingham (Ed.), J. Reschke (Ed.). IETF, June 2022. `rfc9111caching` · accessed: 2026-12-10 · owns shared caches, freshness, validation and the `Cache-Control` directives
- [RFC 9213: Targeted HTTP Cache Control](https://www.rfc-editor.org/info/rfc9213) — S. Ludin, M. Nottingham, Y. Wu. IETF, June 2022. `rfc9213cdncc` · accessed: 2026-12-10 · owns `CDN-Cache-Control`
- [RFC 9499: DNS Terminology (BCP 219)](https://www.rfc-editor.org/info/rfc9499) — P. Hoffman, K. Fujiwara. IETF, March 2024. `rfc9499terms` · accessed: 2026-12-10 · owns the definitions of stub, recursive and authoritative roles, root zone, delegation and apex
- [Cache Me If You Can: Effects of DNS Time-to-Live](https://doi.org/10.1145/3355369.3355568) — Giovane C. M. Moura, John Heidemann, Ricardo de O. Schmidt, Wes Hardaker. ACM Internet Measurement Conference (IMC), Amsterdam, October 2019. `moura2019ttl` · accessed: 2026-12-10 · owns the measured TTL trade-offs, the operator recommendations, and the minimum-caching and no-removal observations (full text read from the saved copy of the paper; the DOI is the one the saved copy lists)
- [The Akamai Network: A Platform for High-Performance Internet Applications](https://doi.org/10.1145/1842733.1842736) — Erik Nygren, Ramesh K. Sitaraman, Jennifer Sun. Journal venue not established in this run: the DOI resolves, but the ACM record refused automated access (HTTP 403); the saved copy is dated July 2010. `nygren2010akamai` · accessed: 2026-12-10 · owns the CDN architecture description: mapping to edge servers, parent-cluster offload, persistent origin connections, and the distance table (title, authors and quoted text read from the saved copy)
- [NIST SP 800-207: Zero Trust Architecture](https://csrc.nist.gov/pubs/sp/800/207/final) — Scott Rose, Oliver Borchert, Stu Mitchell, Sean Connelly. NIST, August 2020. `rose2020zerotrust` · accessed: 2026-12-10 · owns "network location alone does not imply trust"

### (b) Official product documentation

Product pages on the saved copies carry no publication date; each entry says so.

- [Amazon Route 53: How Route 53 determines whether a health check is healthy](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/dns-failover-determining-health-of-endpoints.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026r53hcdet` · accessed: 2026-12-10 · owns the 10 s and 30 s check intervals, the 18 % checker rule, and the failure threshold (default 3)
- [Simple routing (Route 53)](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/routing-policy-simple.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026r53simple` · accessed: 2026-12-10 · owns multi-value records returned in random order without health checks
- [Multivalue answer routing (Route 53)](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/routing-policy-multivalue.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026r53multivalue` · accessed: 2026-12-10 · owns health-checked multi-value answers, up to eight records
- [Geolocation routing (Route 53)](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/routing-policy-geo.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026r53geo` · accessed: 2026-12-10 · owns geolocation routing and the "no answer" for unmapped locations without a default record
- [How Amazon Route 53 uses EDNS0 to estimate the location of a user](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/routing-policy-edns0.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026r53edns` · accessed: 2026-12-10 · owns resolver-versus-ECS location behaviour in a real service
- [Values specific for simple records (Route 53)](https://docs.aws.amazon.com/Route53/latest/DeveloperGuide/resource-record-sets-values-basic.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026r53ttl` · accessed: 2026-12-10 · owns the advice to specify a shorter TTL first, such as 300 seconds, when changing a name already in use
- [What is Amazon CloudFront?](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/Introduction.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026cloudfrontwhat` · accessed: 2026-12-10 · owns the description of a worldwide network of edge locations and lowest-latency delivery
- [How CloudFront delivers content](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/HowCloudFrontWorks.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026cloudfrontdelivery` · accessed: 2026-12-10 · owns POP and edge location, the pull path, regional edge caches, persistent origin connections, and the DNS routing step
- [Request and response behavior for custom origins (request collapsing)](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/RequestAndResponseBehaviorCustomOrigin.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026cloudfrontcollapse` · accessed: 2026-12-10 · owns request collapsing and its same-cache-key condition
- [Use Amazon CloudFront Origin Shield](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/origin-shield.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026cloudfrontshield` · accessed: 2026-12-10 · owns Origin Shield's consolidation of origin requests
- [Invalidate files to remove content](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/Invalidation.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026cloudfrontinvalidation` · accessed: 2026-12-10 · owns the choice between invalidation and versioned file names
- [Increase the cache hit ratio](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/cache-hit-ratio.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026cloudfronthitratio` · accessed: 2026-12-10 · owns the hit-ratio definition, `max-age` guidance and cache-key fragmentation
- [Tiered Cache (Cloudflare)](https://developers.cloudflare.com/cache/how-to/tiered-cache/) — Cloudflare, Inc. Cloudflare documentation, undated. `cloudflaredocs2026tiered` · accessed: 2026-12-10 · owns lower and upper cache tiers and connection concentration to origin
- [CDN guidance (Azure Architecture Center)](https://learn.microsoft.com/en-us/azure/architecture/best-practices/cdn) — Microsoft. Microsoft Learn, undated. `azuredocs2026cdn` · accessed: 2026-12-10 · owns CDN as a potential single point of failure, the "less useful" cases, and pre-deployment of static content
- [Gateway Routing pattern](https://learn.microsoft.com/en-us/azure/architecture/patterns/gateway-routing) — Microsoft. Microsoft Learn, undated. `azuredocs2026gatewayrouting` · accessed: 2026-12-10 · owns single-endpoint routing and its single-point-of-failure and bottleneck notes
- [Gateway Offloading pattern](https://learn.microsoft.com/en-us/azure/architecture/patterns/gateway-offloading) — Microsoft. Microsoft Learn, undated. `azuredocs2026gatewayoffloading` · accessed: 2026-12-10 · owns offloaded cross-cutting concerns, capacity and draining guidance, and backend re-encryption
- [Gateway Aggregation pattern](https://learn.microsoft.com/en-us/azure/architecture/patterns/gateway-aggregation) — Microsoft. Microsoft Learn, undated. `azuredocs2026gatewayaggregation` · accessed: 2026-12-10 · owns request aggregation and its single-point-of-failure and bottleneck notes
- [ngx_http_proxy_module](https://nginx.org/en/docs/http/ngx_http_proxy_module.html) — nginx project. nginx.org documentation, undated. `nginxdocs2026proxy` · accessed: 2026-12-10 · owns the timeout defaults, `proxy_next_upstream` behaviour and `proxy_cache_lock`
- [NGINX Reverse Proxy](https://docs.f5.com/nginx/admin-guide/web-server/reverse-proxy/) — F5, Inc. F5 documentation, undated. `nginxdocs2026reverseproxy` · accessed: 2026-12-10 · owns what Nginx proxying is used for
- [What is Envoy](https://www.envoyproxy.io/docs/envoy/latest/intro/what_is_envoy) — Envoy project. Envoy documentation (1.41.0-dev), undated. `envoydocs2026whatis` · accessed: 2026-12-10 · owns Envoy's L3/L4 and L7 filter architecture and its front/edge and service-mesh uses
- [Kong Gateway](https://developer.konghq.com/gateway/) — Kong Inc. Kong documentation, undated. `kongdocs2026gateway` · accessed: 2026-12-10 · owns what Kong Gateway is
- [What is Amazon API Gateway?](https://docs.aws.amazon.com/apigateway/latest/developerguide/welcome.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026apigateway` · accessed: 2026-12-10 · owns what the managed service is
- [Throttle requests to your REST APIs](https://docs.aws.amazon.com/apigateway/latest/developerguide/api-gateway-request-throttling.html) — Amazon Web Services. AWS documentation, undated. `awsdocs2026throttle` · accessed: 2026-12-10 · owns gateway-level throttling as best-effort targets

### (c) Engineering write-ups by the systems' own builders

- [More details about the October 4 outage](https://engineering.fb.com/2021/10/05/networking-traffic/outage-details/) — Santosh Janardhan. Engineering at Meta (Facebook), 5 October 2021. `janardhan2021outage` · accessed: 2026-12-10 · owns the account of DNS servers withdrawing their BGP advertisements
- [Summary of June 8 outage](https://www.fastly.com/blog/summary-of-june-8-outage) — Fastly. Fastly blog, 8 June 2021 (dated in the saved copy). `fastly2021outage` · accessed: 2026-12-10 · owns the account of a valid customer configuration triggering a bug across the network (the page names no individual author)

### (d) Further reading (not cited inline)

None for this module.

### Unsupported — this module's own synthesis (no located source)

* **The failure-mode codes F1 to F10** and the table that maps edge failures to them, and the tradeoff ledger lines, are this course's own framing.
* **The comparison table of Geo-DNS and anycast** in section 5 is this module's synthesis of the cited sources.
* **The record type for IPv6 addresses (`AAAA`)** is not defined in a source fetched here.
* **"Push" CDN mode.** Whether and how vendors let an origin push content to POPs was not established by a fetched source.
* **The CNAME-at-apex consequence** is our inference from two cited statements (section 2).
* **"Lower the TTL at least one old TTL before the change"** is our inference from the TTL definition (section 3).
* **The provider-specific workaround for a CDN on a bare domain** follows from the CNAME rule and is our inference (section 2).
* **"Cache key" and "DDoS scrubbing"** are terms this module defines for the reader; the definitions are ours (sections 3 and 6).
* **The serve-stale consequence** (a DNS-provider outage becomes a degradation for cached names, at the price of stale addresses) is our inference from the mechanism (section 3).
* **Anycast withdrawal sends the node's catchment to other nodes, with no TTL,** is our inference from the catchment definition and the route withdrawal (section 5). The convergence time is not given by any source.
* **The catchment selection is also policy-driven** is our inference (section 5).
* **"The common design is a hierarchy" of CDN tiers** is our generalisation; no fetched source compares tier designs (section 6).
* **The rate-limit key inference** (a client-address key taken from a spoofable header is bypassable) combines the RFC's warning with the general idea of a rate limit (section 9).
* **Slow upstreams that trickle bytes can hold a connection longer than the read timeout** is our inference from Nginx's definition of that timeout (section 9).
* **A response with no `Cache-Control` may still be cached through heuristic freshness when `Last-Modified` is present** is our inference from the heuristic rule (section 7).
* **Detection time ≈ interval × threshold** is a simplification of the vendor's described aggregation (section 4 and worked example A).
* **Little's law** (mean number in the system equals arrival rate times mean time in the system) is a standard queueing result; no fetched source in this module states it (worked example C).
* **The synthesis that a distributed network sharing one software version fails together** is our reading of the Fastly account.
* **The fragmented-key hit-ratio collapse** (worked example B) is our inference from the separate-copies rule.
* **The capacity of the authoritative DNS provider** is not given by any source; the worked example assumes it absorbs the query rate (worked example A).
* **All worked-example inputs marked assumption (ours)**: 100,000 resolvers, 600,000 requests, 200 POPs, 0.5 s origin fetch, 2,000 requests per second origin capacity, 1,000 requests per second at the gateway split 200 `POST` and 800 `GET`, and the simultaneous POP misses of the worst case.
* **Other inferences, not sourced:** round-robin balancing is a DNS product's behaviour rather than a property of DNS (section 2); a resolver that is far from its users places them wrongly (section 4); Nginx or Envoy can run beside services (section 8); the edge proxy is the likeliest place for an unsafe retry setting (section 9); and a duplicated and an original `POST` look identical to the gateway (section 9).
* **Worked-example assumptions not listed above:** three gateway instances; uniform spread of requests across POPs; every stalled request waiting the full timeout; the token bucket starting full; the 10 s health-check interval as a design choice; the hit ratios 0.95 and 0.99; and the origin fetch time held at 0.5 s under overload.
* **The DNS provider (Route 53) for `tickets.example`, and how a CDN is attached to the apex name,** are this module's assumptions; the opening scene names neither (section 1 and worked example A).
* **The opening scene** and the spine's invented details are narrative.

---

## Verification note

**Status:** 🟡 written, not fully verified. The gates below ran; the last verifier round did not run on the final text, and this module is not marked verified.

**Sources.** 138 saved copies were fetched and read in this run, dated 2026-12-10 (`data/hld-net-edge/fetched/`, outside the module). Every cited key maps to a saved copy; the one pattern page with no saved copy (Richardson, API gateway) was removed. Known gaps: the Akamai journal venue is not established (the DOI resolves to an ACM record that refused automated access, HTTP 403); the Moura and Akamai text comes from PDF copies, because their HTML pages returned a challenge page; product-doc pages carry no date and their entries say "undated".

**Verifier rounds.** Six memory-less rounds, each a Haiku general-purpose subagent with the same prompt, on the module text at that point. Round 1 found about 22 internal wording and logic items (purge window, demo rules, cross-references). Round 2 found the purge window, the F10 minimum-TTL wording and the design answers. Round 3 found a detection-time off-by-one, a contradictory "no bound" line in the gateway example and missing demo request schedules. Round 4 found the connection model under three tries (corrected to 156,000 held connections) and cross-references. Round 5 found the round-robin rule for an unrouted 404, the expiry boundary and the F5 and F6 guard wording. Round 6 found unstated assumptions: the CDN attachment and origin, OS and browser caches, the DNS provider, round-robin scope and browser lifetime. Each is now declared where it matters, or listed below.

**Not checked, or open.** The final text was changed after round 6, and the owner's final-pass instruction allowed no further round. Open items from round 6: the arrival model behind the 25-request figure in worked example B (a steady arrival rate over the fetch window is assumed); the mapping of demo addresses to regions (none is given); the browser lifetime of the design's HTML header (not derived); terms used without definition (validators, entity tags, root zone, TLD, idempotency key). The verifiers could not see the demo source, so demo outputs were checked against their scripted inputs and printed output, not by code review. Cross-module links (HLD 4, 5, 13, 15) point to module READMEs without anchors, and their target sections were not checked. The "Where the literature disagrees" section keeps a course-contract heading, and some bullets there are practice-versus-source contrasts rather than disagreements between sources.

**Demos.** `gofmt -l .` clean; `go vet ./...` ok; `go run ./dns-ttl`, `./cdn-cache` and `./api-gateway` each exit 0. Printed numbers match the text: DNS TTL 30 gives 6 queries, 5 hits and a new address first seen at t=70; TTL 300 gives 2 queries, 9 hits and t=310; CDN gives 13 requests, 7 hits, 6 origin fetches, 53.8 % and 51.5 ms; gateway gives 8 × `200`, `429` at request 6, `401` and `404`.

**Previous module:** [HLD 2 · Communication Paradigms](../02-communication-paradigms/README.md)
**Next module:** [HLD 4 · Load Balancing](../../01-scalability-building-blocks/02-load-balancing/README.md)
