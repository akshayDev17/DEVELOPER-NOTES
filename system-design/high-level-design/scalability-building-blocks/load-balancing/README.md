# Load Balancing (L4 vs L7, Algorithms, Health Checks & Draining)

> **Objective**: Know why every scale-out system puts a load balancer in front of its app tier, the L4 (packet-level) vs L7 (request-level) split, the routing algorithms from round robin to consistent hashing, and how health checks plus graceful draining keep a fleet healthy through failures and deploys.

🔙 [Back to Core Scalability Building Blocks & Caching](../README.md)

---

## 1. Why Load Balance

- **Purpose**: **distribute requests** across a pool of servers so no single instance is overwhelmed — enables **scale-out** (add machines → more capacity), **fault tolerance** (**failover**: a dead server is skipped and the rest absorb its load), and **better utilization** (idle capacity gets work instead of sitting empty).
- The LB is the **"traffic cop"** in front of the app tier: clients talk to **one virtual address** (the LB's VIP / DNS name) and never learn which real server handled them — servers can be added, removed, or replaced transparently.
- **Single entry point** bonus: one place to do **SSL termination**, TLS offload, and canary/rolling deployments.

### Analogy

- *A traffic cop at a busy intersection*: every car stops at the cop (the LB) and is waved into whichever lane (server) has room. When one lane closes (server fails), the cop simply waves cars to the others — traffic keeps flowing and nobody needs to know the lane changed.

---

## 2. Layer 4 vs Layer 7 (L4 vs L7)

- **L4** operates at the **transport level** — routes on **IP/port** (e.g., `dst_ip:dst_port` hashing, NAT) **without inspecting content**; very **fast** with **low overhead**, but **no awareness of URLs/headers/cookies** → cannot do content-based routing.
- **L7** operates at the **application level** — parses HTTP to inspect **URL paths, headers, cookies** and route (e.g., `/api/*` → service A, `/admin/*` → service B, `Host` header → correct app); **slower** (must parse the request) but enables **content-aware routing**, **SSL termination**, **sticky sessions**, **path rewrites**.
- **Examples**: AWS **NLB** (L4) vs **ALB** (L7); **Nginx/Envoy** do L7.
- **Interview one-liner**: *"L4 routes packets, L7 routes requests."*

### Analogy

- *L4 = a doorman* who only checks your **floor number** (IP/port) and sends you to **any office on that floor** — fast, but he can't find "accounting" for you.
- *L7 = a concierge* who **reads your request** ("I need accounting!") and directs you to the **exact department** — slower, but precise.

---

## 3. Algorithms

### Round Robin
- **Cycle through servers in order** — each request goes to the next server, wrapping around; **simple** and even in steady state, but **ignores load differences** (a slow server gets the same share as a fast one).
- **Analogy**: *dealing cards one by one* — every player gets a card in turn, regardless of how good a player they are.

### Weighted Round Robin
- Servers get requests **proportional to a weight** (capacity) — e.g., weights **3:1:1** send 3× the traffic to the big machine; fixes "all servers are equal" when they aren't.
- **Analogy**: *dealing more cards to stronger players* — each player's share matches their ability.

### Least Connections
- Send to the server with the **fewest active connections** — best when **requests have varying durations** (long-lived connections skew RR: a server holding one slow WebSocket looks "busy" to RR but free to least-connections).
- **Analogy**: *joining the shortest checkout line* — you pick the lane with the fewest people, not the first lane.

### IP Hash
- **Hash the client IP** → the same client always lands on the **same server** — gives **session affinity/stickiness without cookies**; risk: **skew** when one IP dominates (a NAT gateway makes many users look like one IP → all routed to one server).
- **Analogy**: *always entering through the door matching your ID number* — your ID (IP) fixes your door (server), every time.

### Consistent Hashing
- Servers are placed on a **hash ring**; each request **key** hashes to a point on the ring and goes to the **next server clockwise**; when servers are added/removed, **only nearby keys remap** (≈ **K/N** of keys move) vs naive **modulo** hashing where **~all** keys remap — **critical for caches and sharding** (see the caching notes).
- Uses **virtual nodes** (several ring positions per server) so real nodes that hash unevenly still balance load.
- **Analogy**: *a coat check on a circular rack* — when a section is added or removed, **only the coats hanging nearby** have to move; everyone else keeps their hook.

### Least Response Time (modern variant)
- Send to the **fastest responder** — combines **fewest connections + lowest latency** (Envoy-style); adapts to servers that are fast *and* free.
- **Analogy**: *picking the checkout line that is shortest AND moving fastest.*

---

## 4. Health Checks & Graceful Draining

### Health Checks
- The LB **pings servers periodically** (TCP connect, HTTP `GET /healthz` expecting an expected status, or an app-specific probe); **unhealthy** servers are **removed from rotation**, and a passing probe (**recovery**) **puts them back**.
- **Prevents routing to dead or slow nodes** — a box that is up but wedged fails its app-level health check even though TCP connect succeeds.
- **Analogy**: *a restaurant seating you only at tables the host has confirmed are usable* — a dirty/broken table (unhealthy server) isn't offered until it's cleaned (recovers).

### Graceful Draining
- When a server must be **removed** (deploy, scale-in, failing health), the LB **stops sending NEW requests** but lets **in-flight requests finish** (drain) before taking it fully out — **avoids killing active work**.
- Deployments use it to **roll instances with zero dropped requests**: new instance comes up, old one drains, traffic shifts with no in-flight request cut mid-response.
- **Analogy**: *closing a highway lane* — **no new cars enter it**, but the cars already in it **finish their exit** before the lane is fully closed.

---

## Code Demos

All demos are **stdlib-only** and deterministic. Run each from `code/`:

- **`l4-vs-l7`** — [`code/l4-vs-l7/main.go`](code/l4-vs-l7/main.go): routes a scripted request stream through an **L4 balancer (IP/port only)** vs an **L7 balancer (URL path + header inspection)** — showing **content-aware routing** in action.
  - Run: `cd code && go run ./l4-vs-l7`
- **`lb-algorithms`** — [`code/lb-algorithms/main.go`](code/lb-algorithms/main.go): runs the same workload through **Round Robin, Weighted Round Robin, Least Connections, IP Hash, and Consistent Hashing** (with the **ring-remap comparison vs naive modulo** when a server is added/removed).
  - Run: `cd code && go run ./lb-algorithms`
- **`health-draining`** — [`code/health-draining/main.go`](code/health-draining/main.go): simulates **health checks** taking a failing server out of rotation, plus **graceful draining** (stop new requests, let in-flight finish).
  - Run: `cd code && go run ./health-draining`

---

# Appendix

- **Nginx documentation** (n.d.). *HTTP Load Balancing / ngx_http_upstream_module* (round robin, weighted, least_conn, ip_hash). https://nginx.org/en/docs/http/ngx_http_upstream_module.html
- **Envoy documentation** (n.d.). *Load Balancing* (arch overview). https://www.envoyproxy.io/docs/envoy/latest/intro/arch_overview/upstream/load_balancing/load_balancing
- **AWS documentation** (n.d.). *Elastic Load Balancing* (NLB = L4, ALB = L7). https://docs.aws.amazon.com/elasticloadbalancing/
- **Karger, D., Lehman, E., Leighton, T., Panigrahy, R., Levine, M., Lewin, D.** (1997). *Consistent Hashing and Random Trees: Distributed Caching Protocols for Relieving Hot Spots on the World Wide Web* (ACM STOC). https://dl.acm.org/doi/10.1145/258533.258642
- **Martin Kleppmann** (2017). *Designing Data-Intensive Applications* — Chapter 6 (Partitioning; consistent hashing discussion).
