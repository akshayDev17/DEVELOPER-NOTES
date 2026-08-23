# Edge & Perimeter Infrastructure (DNS, CDN, API Gateways & Reverse Proxies)

> **Objective**: Master the internet's edge — **DNS** (name → IP lookup, TTL, geo-routing, anycast), **CDNs** (caching content at Points of Presence near users), and **API gateways / reverse proxies** (the single front door enforcing auth, routing, throttling, and TLS termination) — the layer every request crosses before reaching your services.

🔙 [Back to Distributed Systems & Networking Foundations](../README.md)

---

## DNS (Domain Name System)

- **DNS** is the **phonebook of the internet**: it maps **hostnames → IP addresses** (`example.com` → `93.184.216.34`) so clients can connect without memorizing numeric addresses.
- **Hierarchy**: **root** (`.` → root servers) → **TLD** (`.com`, `.org` — TLD servers) → **authoritative** (the zone's own nameservers holding the final IP). Each level only **delegates** to the next — authority flows downward.
- **Record types**: `A` / `AAAA` (IPv4 / IPv6 address), `CNAME` (alias → canonical name), `NS` (nameserver delegation), `MX` (mail server), `TXT` (SPF/DKIM verification).
- **DNS round-robin**: multiple `A` records for one name → the resolver **rotates answers** — a cheap, client-side form of **load balancing** (no health awareness: a dead IP keeps being returned until the TTL expires).
- **Caching + TTL**: browsers, OSes, and **recursive resolvers cache** records for the record's **TTL** (time-to-live). **Short TTL** = **faster failover** (clients re-query soon and pick up IP changes quickly) but **more queries** upstream; **long TTL** = **fewer queries** (cheaper, faster lookups) but **slower propagation** — stale IPs linger in caches after a change.
- **Geo-DNS**: the authoritative server returns **different IPs based on the client's location** — directing each user to the **nearest region's** entry point (lowest latency, region-specific endpoints).
- **Anycast**: the **SAME IP is advertised from many locations** at once; packets route to the **nearest live location automatically** — giving DNS itself both **geo-routing and failure tolerance**: if a whole site goes down, traffic **shifts to the next nearest location** with zero client-side change.
- **Analogy (anycast)** — *a restaurant chain with one phone number*: you dial a single number and are **automatically connected to the nearest open branch** — never the corporate office across the country. If your usual branch is closed, the call simply lands at the next-nearest one, and you never notice the difference.
- **Interview line — resolution order**: **browser cache → OS resolver → recursive resolver → root/TLD/authoritative**. The recursive resolver does the walking; root/TLD servers only delegate, the authoritative server answers.
- **Analogy** — *a phonebook with memory*: you look up a number once and **remember it for a while** (TTL), so you don't call the operator every time. The phonebook is organized hierarchically (national → city → local listing), and when you travel the operator hands you the **nearest branch's** number (geo-DNS) — if that branch is closed, the same number still connects you to the next one (anycast).
- **Mental model**: DNS is a **distributed, cached, hierarchical lookup** — TTL controls the freshness-vs-query-cost trade-off; geo-DNS and anycast put the answer near the asker and keep it reachable when a site dies.

---

## CDN (Content Delivery Network)

- **CDN** is a **globally distributed cache** of content at **Points of Presence (PoPs)** placed **near users** (inside ISPs / edge locations) — requests no longer travel cross-continent to the origin.
- **Static asset caching**: **images, JS/CSS, video** are served from the edge — a **cache hit** means **low latency and origin offloaded** (the origin sees traffic only on misses). Entries expire on **TTL** and **revalidate** (`Cache-Control: max-age`, `ETag` / `If-Modified-Since`).
- **Cache-Control mechanics**: `max-age` = serve a hit for that long without asking; `no-cache` = **revalidate every time**; `ETag` / `Last-Modified` enable **conditional requests** — a revalidation that confirms freshness returns `304 Not Modified` with no body, so even "misses" stay cheap.
- **Push vs pull caching**: **pull** (default) — the PoP fetches from origin on the first miss and self-heals as traffic arrives; **push** — the origin **pre-uploads** content to PoPs, used for large planned content like video.
- **Dynamic edge acceleration**: for dynamic responses the edge **optimizes the path** (and sometimes caches): **connection reuse** (many user connections multiplexed into few origin connections), **TLS termination at the edge**, and smart routing to the best upstream.
- **PoP termination**: the client's **TCP/TLS connection terminates at the edge, not the origin** — this **hides origin latency** (the user talks to a PoP a few ms away) and **shields the origin** from direct traffic (DDoS absorbed at the edge).
- **Key numbers**: **cache hit ratio** (% of requests served without touching origin), **origin offload** (traffic/requests the origin no longer sees), **latency improvement for distant users** (cross-continent RTT ~150 ms → single-digit ms to a nearby PoP).
- **Analogy** — *libraries near your home*: the city keeps **branches near where you live** holding **copies of popular books** (PoPs), so you grab the book from the **local library instead of the central archive** (origin). When the copy's hold expires (TTL), the branch re-stocks; the central archive only hears from you when the branch doesn't have the book.
- **Mental model**: the CDN **moves content to the user instead of the user to the content** — the origin becomes a **backstop for misses**, not the front line.

---

## API Gateways & Reverse Proxies

- **The front door to backend services**: every client request passes through **one well-known entry point** instead of scattering across internal services.
- **Reverse proxy** (**Nginx, Envoy**): accepts client requests and **forwards them to backend servers** — **hides internal topology** (backend IPs/ports stay private and unreachable from outside).
- **API Gateway** (**Kong, AWS API Gateway, Envoy-based**): a reverse proxy **PLUS policy enforcement**:
  - **Routing** — `path → service` mapping (`/users/*` → user-service) with **versioning** (`/v1/`, `/v2/`).
  - **SSL termination** — **decrypt once at the edge**; backends talk plaintext internally.
  - **Authentication/authorization** — **validate tokens** (JWT / OAuth) **before the request ever reaches a service**.
  - **Request throttling / rate limiting** — per-client or per-route caps at the choke point.
  - **Observability** — logging, metrics (latency, status codes), tracing collected in **one place**; plus **request/response transformation** (rewrites, header injection) and sometimes **caching**.
- **Tool comparison**: **Envoy** = high-performance **L4/L7 proxy** (the **sidecar** in service meshes like Istio); **Nginx** = classic **reverse proxy / web server**; **Kong** = **gateway on top of Nginx** adding plugin-based policy.
- **Gateway vs load balancer**: an **LB** distributes traffic across healthy instances of one service; the **gateway** adds policy at the **API entry layer**. In practice an **L7 load balancer and gateway often merge into one tier** (routing + policy + distribution together).
- **Auth flow at the gateway**: the gateway validates the token **once** and **forwards identity** downstream (e.g., `X-User-Id` header) — services trust the edge and never re-verify credentials.
- **Interview framing**: the gateway is the **single entry point enforcing cross-cutting concerns** so **backend services stay lean** — they implement business logic only, not auth, rate limiting, or logging.
- **Analogy** — *a building's front desk*: it **checks your badge** (auth), **directs you to the right floor** (routing), **limits how many people enter** (throttling), and **handles all incoming mail** (SSL termination) before you reach the offices (services) — the offices stay focused on their actual work.

---

## Code Demos

- **`dns-ttl`** — [`code/dns-ttl/main.go`](code/dns-ttl/main.go): simulates DNS resolution with caching and TTL (short vs long), plus Geo-DNS picking the nearest location — showing cache-hit ratio and failover speed.
- **`cdn-cache`** — [`code/cdn-cache/main.go`](code/cdn-cache/main.go): simulates an edge cache in front of an origin — cache hits vs misses, TTL expiry/revalidation, hit ratio and latency improvement.
- **`api-gateway`** — [`code/api-gateway/main.go`](code/api-gateway/main.go): simulates a request flowing through an API gateway — auth check, rate limiting, routing to the right backend, SSL-termination concept, and load-balancing across instances.
- Run: `cd code && go run ./dns-ttl`, `go run ./cdn-cache`, `go run ./api-gateway`.

---

# Appendix

- **Mockapetris, P.** (1987). *Domain Names - Concepts and Facilities* (RFC 1034). https://www.rfc-editor.org/rfc/rfc1034
- **Mockapetris, P.** (1987). *Domain Names - Implementation and Specification* (RFC 1035). https://www.rfc-editor.org/rfc/rfc1035
- **Cloudflare Blog.** *What is Anycast?* https://www.cloudflare.com/learning/cdn/glossary/anycast-network/
- **Grigorik, Ilya** (2013). *High Performance Browser Networking* — CDN section. https://hpbn.co/
- **Nginx documentation.** https://nginx.org/en/docs/
- **Envoy proxy documentation.** https://www.envoyproxy.io/docs
- **Kong documentation.** https://docs.konghq.com/
