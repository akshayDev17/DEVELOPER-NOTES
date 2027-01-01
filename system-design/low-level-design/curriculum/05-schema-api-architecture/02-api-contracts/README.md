# Phase 5 · Architecture 2: API Contracts

> **Module question:** What may a caller rely on, including when a request is retried, fails, or the API changes, and how do you write that promise down so a test can check it?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot, now across a boundary: `park`, `pay`, `unpark` and `availability` (the lot from [OOP](../../00-oop-foundations/README.md) and [SOLID](../../01-solid-principles/README.md)).
> **Language:** Python 3 standard library for the wire contract (real HTTP on `127.0.0.1`). Java for the in-process contract used in machine-coding rounds.

This is the extended module behind the **API Contract Design** and **DTO vs Domain Entity** parts of [Phase 5](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture). It reuses, and does not repeat, [OOP §1 encapsulation](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation), [SOLID ISP](../../01-solid-principles/README.md#4-i--interface-segregation-principle-isp) and [DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip).

**Runnable code** (every claim below was run; output quoted is real):

| Section | Demonstrated in |
| :--- | :--- |
| §2–§10 (wire contract) | [python/http_api.py](python/http_api.py) (routes, DTOs, validation, errors, idempotency) over [python/parking_service.py](python/parking_service.py) (domain, no HTTP) |
| Proof of all of the above | [python/check_contract.py](python/check_contract.py): starts the service, makes real HTTP calls, stops it |
| §12 (in-process contract) | [java/ParkingContract.java](java/ParkingContract.java) |

```sh
cd python && python3 -I check_contract.py          # 65 checks; binds 127.0.0.1 on a free port, then stops
python3 -I http_api.py 0                           # or run the service yourself; prints its URL; Ctrl-C stops it
cd java && javac -Xlint:all,-serial -d out ParkingContract.java && java -cp out ParkingContract
```

---

## Contents

1. [Opening scene](#opening-scene--the-double-charge)
2. [The twelve at a glance](#the-twelve-at-a-glance)
3. [What a contract is](#1-what-a-contract-is)
4. [Resource modelling](#2-resource-modelling)
5. [HTTP method semantics](#3-http-method-semantics-safe-and-idempotent)
6. [Status-code discipline](#4-status-code-discipline)
7. [Error model](#5-error-model)
8. [Idempotency keys](#6-idempotency-keys)
9. [Pagination](#7-pagination-offset-vs-cursor)
10. [Versioning and compatible vs breaking changes](#8-versioning-and-compatible-vs-breaking-changes)
11. [DTO vs domain entity](#9-dto-vs-domain-entity)
12. [Validation at the boundary](#10-validation-at-the-boundary)
13. [REST vs GraphQL vs RPC](#11-rest-vs-graphql-vs-rpc)
14. [The in-process contract](#12-the-in-process-contract-machine-coding-rounds)
15. [Contract smells checklist](#contract-smells-checklist)
16. [Worked example: the parking lot over HTTP](#worked-example-the-parking-lot-over-http)
17. [Design exercise](#design-exercise)
18. [Sources](#sources)

---

## Opening scene — the double charge

* Saturday. The parking app calls `POST /pay` for a ticket. The server charges the card.
  * The reply is lost in a tunnel. The app times out after 10 seconds.
* The app does the sensible thing and retries. The server sees a second `POST` and charges again.
* The fix ships on Monday: the field `fee` is renamed `amount`.
  * A third of users are still on the old app. It crashes on the ticket screen.
* Neither bug was a logic error. Both were things **the API never promised**: what a retry does, and what may change.

> **Failure mode (the module in one line):** treating an API as a list of endpoints and JSON fields, not as a promise about what happens on retry, on failure and on change.

---

## The twelve at a glance

| § | Topic | The promise | The smell people miss |
| :-: | :--- | :--- | :--- |
| 1 | Contract | Shape, errors, semantics, limits, change policy | "We documented an example response" |
| 2 | Resources | Nouns with stable URLs | A verb in the path |
| 3 | Methods | Safe and idempotent mean what HTTP says | A `GET` that changes state |
| 4 | Status codes | The status tells the caller what to do | `200` with `{"success": false}` |
| 5 | Error model | One shape, a stable `code` | Clients parsing the `message` |
| 6 | Idempotency | A retry has the same effect as one call | A money-moving `POST` with no key |
| 7 | Pagination | Pages stay correct while data changes | `?page=2` on a list that changes |
| 8 | Versioning | Inside a version, only add | "A new enum value is additive" |
| 9 | DTOs | The entity never crosses the boundary | The entity serialised directly |
| 10 | Validation | Bad input stops at the edge | Validation only in the controller |
| 11 | Style | Pick REST, GraphQL or RPC by who the clients are | Picking by fashion |
| 12 | In-process | The same promise without HTTP | `boolean park(...)` and `null` returns |

**None of these is free.** Each ledger entry says what it costs and why it is accepted.

---

## 1. What a contract is

**Definition.** A contract is **everything a caller may rely on without reading your code**. The JSON fields are the smallest part of it.

| Part | The question it answers | Parking example |
| :--- | :--- | :--- |
| Shape | Which fields, types, units | `fee` is `{amount, currency}` in minor units; times are UTC `…Z`; `plate` is always present, maybe `null` |
| Operations | What can be asked | park, pay, exit, void, list, availability |
| Errors | What can go wrong, what to do | `409 LOT_FULL`: re-read state, do not retry blindly |
| Semantics | Retries, ordering, freshness | `park` with the same key returns the same ticket; availability may be 5 s stale |
| Limits | Sizes, page size | body ≤ 1 KB, `limit` ≤ 100 |
| Change policy | What may change without notice | additive only inside `/v1` |

```mermaid
flowchart LR
    C["Client"] -->|"wire contract<br/>HTTP + JSON (§2-§10)"| A["Controller<br/>validate, map DTOs, map errors"]
    A -->|"in-process contract<br/>ParkingService interface (§12)"| S["Service"]
    S --> D["Domain entities<br/>never leave"]
```

* The same promise is written twice: as HTTP for other programs, as an interface for other classes
* **The contract is the public surface.** Access modifiers decide what a class shows ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)); DTO shapes decide what an API shows
  * entities, table columns and sort keys stay `private`
* A contract is an interface in the [OOP §7](../../00-oop-foundations/README.md#7-interface-vs-abstract-class) sense: *what*, never *how*

**The non-obvious trigger.** Ask three questions. If any answer is "depends on the implementation", you have a schema, not a contract.

* What happens if the client sends this twice?
* What happens if the call fails halfway?
* What may change next quarter without a new version?

**Naive:** the contract is whatever the handler happens to return today.
**Why it hurts:** callers come to depend on every observable behaviour (Hyrum's law, from knowledge), so any later change breaks someone.
**Fix:** write the six rows above down, then **test them from the consumer's side** (the `v1_consumer` in [check_contract.py](python/check_contract.py), see §8).

### Rules people get wrong

* **An unspecified term is still decided: by accident, then frozen by whoever depends on it**
  * sort order, `null` vs absent, time zone, money units and default page size each need a line in the contract
* Do not promise more than you can keep
  * "availability is exact" is false under concurrency; say "up to 5 s stale; `park` is the authority" (the service sends `Cache-Control: max-age=5`)
* An example response in a wiki is documentation, not a contract; a contract fails a build when broken

> **Tradeoff (the ledger entry):** A written and tested contract costs decisions up front and a consumer-side test suite; accepted because every term left unwritten gets decided by accident.

---

## 2. Resource modelling

**Definition.** Name what the client can refer to (a ticket, a payment) as a **resource with a stable URL**. The HTTP method says what to do to it.

**The non-obvious trigger.** A verb in the path. The operations that "do not fit CRUD" (`unpark`, `pay`) are where the model gets decided.

**Naive (RPC over HTTP):**

```
POST /parkVehicle     GET /getTicketDetails?id=7     POST /unparkVehicle     GET /getAvailableSlots?lot=1
```

* Every endpoint invents its own rules for retries, errors and caching
* A client cannot guess the next URL, and the method carries no meaning

**Fix:** the reference service ([http_api.py](python/http_api.py) `ROUTE_TABLE`)

| Operation | Request | Success |
| :--- | :--- | :--- |
| park | `POST /v1/lots/{lot}/tickets` | `201` + `Location` |
| get ticket | `GET /v1/lots/{lot}/tickets/{id}` | `200` |
| list tickets | `GET /v1/lots/{lot}/tickets?limit=&cursor=` | `200` |
| pay | `POST /v1/lots/{lot}/tickets/{id}/payments` | `201` + `Location` |
| unpark | `POST /v1/lots/{lot}/tickets/{id}/exit` | `200` |
| void (issued in error) | `DELETE /v1/lots/{lot}/tickets/{id}` | `204` |
| availability | `GET /v1/lots/{lot}/availability` | `200` |

### Rules people get wrong

* **Non-CRUD action: if the outcome has an identity, make it a noun; if it is only a transition, use an explicit action sub-resource**
  * `payments` is a noun: it has an id, an amount and a receipt you can `GET`
  * `/exit` is a transition, so it is an action sub-resource (a judgement call; write it in an ADR)
  * rejected: `PATCH {"status":"EXITED"}` lets clients ask for illegal moves; `DELETE` would erase the ticket needed for the receipt
* Nest only when the child is **scoped by** the parent (a ticket lives in a lot)
  * at most two levels, and the child keeps one canonical URL
* Filters are query parameters (`?status=`), not nested paths
* IDs are opaque strings (`tk_0b8894cf`), not row numbers and not the sort key
* A derived view (`availability`) is a resource too: singular and read-only

> **Tradeoff (the ledger entry):** Noun modelling costs a mapping step and an occasionally awkward action sub-resource; accepted because uniform methods give clients uniform rules for retries, caching and errors.

---

## 3. HTTP method semantics (safe and idempotent)

**Definition** (RFC 9110, from knowledge, not fetched)

* **Safe:** the client asks for no state change
* **Idempotent:** N identical requests leave the server in the same state as one

| Method | Safe | Idempotent | Parking use |
| :--- | :-: | :-: | :--- |
| `GET` | yes | yes | ticket, list, availability |
| `PUT` | no | yes | replace a whole resource (not used here) |
| `DELETE` | no | yes | void a ticket |
| `POST` | no | **no** | park, pay, exit |
| `PATCH` | no | **not guaranteed** | partial update |

**The non-obvious trigger.** A "read" that changes state. Nothing fails in testing; it fails when a prefetcher, link checker, proxy or retry library repeats the `GET`.

**Naive:** `GET /unpark?ticket=7`. A crawler exits somebody's car.
**Fix:** the method follows the semantics. From [the run](python/check_contract.py):

* `GET …/exit` returns `405` with `Allow: POST`

### Rules people get wrong

* **Idempotent means the same server state, not the same response**
  * void a ticket twice: first `204`, then `404`, and the slot was freed **once** (free 9 → 10, not 11)
* `POST` is the verb for "create, the server picks the id". It is **not** idempotent, which is why §6 exists
* "Safe" allows logging and metrics; it forbids business state changes
* Do not use `PUT` for a partial update; do not assume `PATCH` is repeatable
* Generic infrastructure retries and caches by these rules; break them and the infrastructure becomes the bug

> **Tradeoff (the ledger entry):** Honouring method semantics costs some awkward modelling (§2); accepted because clients, proxies and retry libraries then behave correctly without special cases.

---

## 4. Status-code discipline

**Definition.** The status line is the first thing a machine reads. It says **whose fault it is and what to do next**.

**The non-obvious trigger.** `200 OK` with `{"success": false}`, or `500` for bad input.

* Retry logic, monitoring, caches and gateways all key off the status
* A `200` hides the failure from every one of them; a `5xx` for a user mistake pages the on-call

| Status | Used for (parking) | Caller should |
| :-: | :--- | :--- |
| `200` | read; exit done | use the body |
| `201` | park, pay | follow `Location` |
| `204` | void | nothing |
| `400` | body is not JSON; missing `Idempotency-Key` | fix the request, do not retry unchanged |
| `404` | unknown lot, ticket or route | fix the id |
| `405` | wrong method (with `Allow`) | use a listed method |
| `409` | valid request, wrong **state**: `LOT_FULL`, `TICKET_NOT_PAID`, `ALREADY_PAID` | re-read state, maybe retry later |
| `413` | body over 1 KB | shrink it |
| `422` | well-formed but invalid: field errors, key reuse | fix the fields |
| `500` | our bug, nothing leaked | retry (safe only with a key) |

### Rules people get wrong

* **Choose by whose fault and what to do:** 4xx means "do not resend unchanged"; 5xx means "may resend", which is only safe with §6
* `400` vs `422` is a convention, not a law: here `400` is "cannot parse" and `422` is "parsed, but invalid"
  * pick one split and document it; mixing them is the smell
* `409` is "valid request, conflicts with current state"; `LOT_FULL` is not a `404` ("no slot found") or a `500`
* `201` carries `Location`; `204` carries no body
* The run walks the lifecycle: exit before paying `409 TICKET_NOT_PAID`, after paying `200`, again `409 ALREADY_EXITED`

> **Tradeoff (the ledger entry):** Precise status codes cost a decision per failure and a documented convention; accepted because every generic tool downstream, from retry libraries to dashboards, reads them.

---

## 5. Error model

**Definition.** **One body shape for every failure**, with a stable machine-readable `code`.

**The non-obvious trigger.** A client does `if ("full" in message)`.

* **The message is not part of the contract; the `code` is**
* With a stable `code`, rewording "Lot full" to "No slot available" is a safe change

**Naive:** `{"error": "No slots"}` here, `{"msg": …}` there, an HTML stack trace for `500`.

**Fix.** Real output of the `422` in the [curl run](#worked-example-the-parking-lot-over-http):

```json
{"type": "/errors/validation-failed", "title": "Request validation failed", "status": 422,
 "code": "VALIDATION_FAILED", "detail": "2 problem(s); see errors",
 "errors": [{"field": "status", "code": "UNKNOWN_FIELD", "detail": "not an accepted field"},
            {"field": "vehicleType", "code": "INVALID", "detail": "must be one of BIKE, CAR, TRUCK"}]}
```

* Sent as `application/problem+json`; the field names `type`, `title`, `status`, `detail` follow RFC 9457 (from knowledge, not fetched), plus our own `code` and `errors`

The domain raises exceptions; **only the HTTP layer** maps them (`DOMAIN_ERRORS`):

| Domain exception | Status | `code` |
| :--- | :-: | :--- |
| `LotNotFound`, `TicketNotFound` | 404 | `LOT_NOT_FOUND`, `TICKET_NOT_FOUND` |
| `LotFull` | 409 | `LOT_FULL` |
| `TicketNotPaid`, `AlreadyPaid`, `AlreadyExited`, `TicketNotVoidable` | 409 | `TICKET_NOT_PAID`, `ALREADY_PAID`, `ALREADY_EXITED`, `TICKET_NOT_VOIDABLE` |
| bad input | 400 / 422 | `MALFORMED_JSON`, `VALIDATION_FAILED`, `IDEMPOTENCY_KEY_REQUIRED`, `IDEMPOTENCY_KEY_REUSED` |
| routing and size | 404 / 405 / 413 | `ROUTE_NOT_FOUND`, `METHOD_NOT_ALLOWED`, `PAYLOAD_TOO_LARGE` |
| anything else | 500 | `INTERNAL` (detail is generic) |

From the run:

* 12 error responses, across 8 status/code pairs, **all share one shape** (including unknown route and wrong method)
* every `ParkingError` subclass has a mapping (a test fails when someone adds an exception and forgets the table)
* an injected failure with `"db password is hunter2"` gives `500 INTERNAL`: the secret is in the **server log**, not in the response

### Rules people get wrong

* Errors are part of the **postconditions**: a new implementation must raise the same exceptions, or it breaks [LSP](../../01-solid-principles/README.md#3-l--liskov-substitution-principle-lsp)
* The exception-to-status table lives in the controller layer; domain exceptions know nothing about HTTP (see [`HttpMapping`](java/ParkingContract.java) in the Java version)
* Return **all** field errors at once, not the first one
* Codes are API: renaming `LOT_FULL` is a breaking change (§8)
* Never put stack traces, SQL or host names in a response

> **Tradeoff (the ledger entry):** A fixed envelope and a code registry cost governance, since codes can never be renamed; accepted because clients branch on codes safely while messages stay free to improve.

---

## 6. Idempotency keys

**Definition.** A **client-generated key, one per logical operation**, sent as `Idempotency-Key`. The server recognises a retry and returns the original result instead of repeating the effect.

**The non-obvious trigger.** Any `POST` that moves money or inventory, called over a network that can time out. **The client cannot tell "never arrived" from "arrived, but the reply was lost".**

```mermaid
sequenceDiagram
    participant C as App
    participant A as API
    participant S as Key store
    C->>A: POST /payments (Key K)
    A->>S: seen K?
    S-->>A: no
    A->>A: charge card, create pay_1
    A->>S: store K with the 201 pay_1
    A--xC: 201 (reply lost, client times out)
    C->>A: POST /payments (Key K, same body)
    A->>S: seen K?
    S-->>A: yes: 201 pay_1
    A-->>C: 201 pay_1 (Idempotent-Replayed: true)
```

**Naive designs**

* No key: the retry duplicates. Run: two `POST /tickets`, no key, **two tickets, free 20 → 18**
* Dedupe by content ("same plate in 5 minutes"): false positives (two real tickets) and misses (no plate)

**Fix.** Behaviour of the reference service (all proven in the run):

| Request | Result |
| :--- | :--- |
| new key | run it, store `(fingerprint, response)` |
| same key, same body | replay the stored response: same status, same ticket id, `Idempotent-Replayed: true` (free 18 → 17, once) |
| same key, different body | `422 IDEMPOTENCY_KEY_REUSED` |
| same key, 8 concurrent requests | exactly **one** runs; 7 replay |
| same key after a *failed* attempt | runs again, since nothing was stored |
| `pay` with no key | `400 IDEMPOTENCY_KEY_REQUIRED` |

<details>
<summary><b>The store, in full:</b> the check and the store are one atomic step</summary>

```python
def run_once(self, key, fingerprint, action):
    with self._lock:                                  # check-then-act is atomic
        if key in self._stored:
            saved_fingerprint, (status, body, headers) = self._stored[key]
            if saved_fingerprint != fingerprint:
                raise KeyReused()                     # 422
            return status, body, {**headers, "Idempotent-Replayed": "true"}
        response = action()                           # a failed attempt raises: nothing is stored
        self._stored[key] = (fingerprint, response)
        return response
```

* One global lock is correct but serialises every keyed request. Production inserts the key first under a unique constraint, then runs the action, then records the response.
* To confirm the 8-thread check can fail, a copy of this store with a gap between check and act was run: the check reported 8 different ids.

</details>

### Rules people get wrong

* **One key per logical operation, generated once by the client and reused on every retry**
  * the classic bug is a fresh UUID inside the retry loop, which defeats the whole mechanism
* Store the **response**, not a "seen" flag: the replay must return the same ticket id
* Fingerprint the **canonical** body plus method and path, not raw bytes (the run: extra whitespace still replays)
* **A state guard is not a substitute for a key**
  * a new key on a paid ticket gives `409 ALREADY_PAID`: no double charge, but the client never learns that its first attempt succeeded and gets no receipt
* Make the key **required** where a duplicate costs money (`pay`). `park` leaves it optional only so the failure above can be shown
* Scope keys per caller and give them a TTL. The demo has neither (no authentication, in-memory)
* Forward the key to the payment gateway too; your idempotency ends at your own database (from knowledge)
* Alternative: a client-chosen id with `PUT /tickets/{id}` is naturally idempotent, but gives up server-chosen ids
* `exit` has no key: a repeat gets `409 ALREADY_EXITED`, so document that the client then reads the ticket to confirm
* `Idempotency-Key` is a widely used convention, with an IETF draft (from knowledge, not fetched)

> **Tradeoff (the ledger entry):** Idempotency keys cost a key store with a TTL and an atomic check on every unsafe write; accepted because retries become safe, and retries are the only way to cope with timeouts.

---

## 7. Pagination: offset vs cursor

**Definition.** A list returns a **bounded page** plus a way to ask for the next one.

**The non-obvious trigger.** The list changes while someone reads it (newest-first tickets, feeds). **Offset pagination does not fail loudly; it silently duplicates or skips.**

**Naive:** no `limit` at all (an unbounded response), or `?page=2` / `offset=3`.

**What the run showed.** Seven tickets `t1…t7`, newest first, page size 3. Page 1 is `t7 t6 t5` in every case.

| Between page 1 and page 2 | Page 2 by offset (`offset=3`) |
| :--- | :--- |
| a new ticket arrives | `t5 t4 t3`: **`t5` appears twice** |
| `t6` (on page 1) is voided | `t3 t2 t1`: **`t4` is skipped** |

* The same two disturbances applied **together** to a cursor walk gave `[t7 t6 t5] | [t4 t3 t2] | [t1]`: every old ticket exactly once
* The whole difference in the service is two lines (simplified from `tickets_page`):

```python
if after_seq is not None: rows = [t for t in rows if t.seq < after_seq]   # cursor: filter on the sort key
window = rows[offset:offset + limit + 1]                                   # offset: slice by position; the +1 row says "more"
```

Response shape: `{"items": [...], "nextCursor": "YWZ0ZXI6NQ" | null}`.

### Rules people get wrong

* **Return an object, not a bare array**
  * a top-level array can never gain `nextCursor` without a breaking change
* The cursor is **opaque**: base64 here is a "do not construct me" signal, not security, and it frees you to change its content
* The sort key must be **unique and stable**: `seq` here; if you sort by `enteredAt`, add the id as a tiebreaker
* `limit` has a default (20) and a maximum (100); out of range is `422`, not a silent clamp that hides a client bug
* Cursor cannot jump to page N and has no cheap total; offset is fine for **small, static** lists that need page numbers
* Offset cost grows with the offset (the database scans and discards rows); keyset uses the index (from knowledge)
* `cursor` and `offset` together are `422`. The demo offers both only to show the difference; a real API exposes one

> **Tradeoff (the ledger entry):** Cursors cost random access and a cheap total count; accepted for any list that changes while it is read, because correctness beats page numbers.

---

## 8. Versioning and compatible vs breaking changes

**Definition.** A version is a promise: **inside `/v1`, nothing a client relies on is removed or changed.** The working rule is **additive-only**.

| Change | Verdict |
| :--- | :--- |
| Add an optional response field | compatible, if clients ignore unknown fields |
| Add an endpoint, or an optional query parameter with a default | compatible |
| Add an optional request field | compatible |
| Remove or rename a field | **breaking** |
| Change a type (`fee`: number → object) | **breaking** |
| Make an optional field required; tighten validation | **breaking** |
| **Add a new value to an enum in a *response*** | **breaking for strict clients** (looks additive) |
| Change default sort order, page size, or `null` vs absent | **breaking** |
| Rename an error `code` | **breaking** |
| Change the status of an existing outcome (`200` → `202`) | **breaking** |

**Proof, from the run.** One v1 consumer (reads `id`, `status`, `fee`; ignores everything else) against three servers:

| v1 server | Consumer |
| :--- | :--- |
| unchanged | reads fine |
| **additive** (`+feeMinor`, `+currency`) | reads fine |
| **breaking** (`fee` becomes an object) | `ContractBroken: fee must be a number, got {'amount': 4000, 'currency': 'INR'}` |

* A strict consumer also fails on a new status `OVERSTAY`: an unknown enum value is not additive for it

**Strategy.** Path versions (`/v1/`) are used here: visible in logs, caches and `curl`. Header or media-type versions give cleaner URLs but hide the version.

**The breaking change, as migrated in the service**

* v1 `fee: 40.0` (a float, no currency) becomes v2 `fee: {"amount": 4000, "currency": "INR"}` (minor units)
* Both are served from **one domain**: only the DTO function differs (`ticket_dto(t, "v1" | "v2")`); the domain stored minor units all along
* v1 responses carry `Sunset: Fri, 31 Dec 2027 23:59:59 GMT` (header from RFC 8594, from knowledge; the date is illustrative)
* Plan: ship v2, watch v1 traffic, announce the date, remove v1 only when traffic is gone
* **Often there is a way to avoid v2: expand, then contract.** Add `feeMinor` and `currency` to v1 now (compatible, shown above), move clients, and drop `fee` only in the next major

### Rules people get wrong

* Version the **contract**, not the code: v1 and v2 share one service
* The additive rule only holds if clients are **tolerant readers**: ignore unknown fields, map unknown enum values to "unknown". Write that into the contract, or the rule is a lie
* Be strict on input (§10) and tolerant on output
  * cost: a new client sending a new optional field to an older server gets `422`
* Every version you keep needs its own contract tests; do not version per endpoint

> **Tradeoff (the ledger entry):** Additive-only plus versions cost a long tail of old shapes and a test suite per version; accepted because the alternative is breaking clients you cannot update.

---

## 9. DTO vs domain entity

**Definition.** The **entity** carries the domain's behaviour and invariants. A **DTO** is a plain data shape that exists only to cross the boundary. **Never expose the entity.**

**The non-obvious trigger.** The serialiser works on the entity "for free" and everything seems fine, until someone renames a private field, or the request body is bound straight onto the entity.

**Naive:**

```python
return json.dumps(ticket.__dict__)           # leaks seq, gate_device_id, _status
ticket.__dict__.update(request_json)         # client can send {"status": "PAID", "fee": 0}
```

* Internals leak and become frozen contract
* A refactor of a private field becomes a breaking change
* **Mass assignment:** the client sets server-owned fields
* One entity cannot serve both v1 and v2

**Fix:** two shapes, one per direction, and a mapper that is the only code that knows both.

* **Request DTO:** only what a client may set (`vehicleType`, `plate`, and for `pay` just `method`)
  * run: `{"vehicleType":"CAR","status":"PAID","fee":0,"id":"tk_forged"}` gives `422` naming `fee`, `id`, `status`, and **nothing was created**
  * run: `pay` with an `amount` gives `422`; the server computes the amount
* **Response DTO**, per version: `ticket_dto(t, version)` returns exactly seven keys
  * run: the key set is asserted, so `seq` and `gateDeviceId` can never leak unnoticed
* The entity keeps private state and its own state machine (`ACTIVE → PAID → EXITED`, guarded in `Ticket.pay` and `Ticket.exit`): [OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)

### Rules people get wrong

* A DTO has **no behaviour**; the entity has no JSON knowledge
* Do not mirror the entity field for field: then the DTO is only a rename. Shape it for the client's task
* Request and response DTOs differ (`id`, `status`, `fee` are response-only); do not share one class
* Server-computed values stay on the server
* Public ids are opaque, not database row numbers
* In Java a `record` makes a DTO one line; in Python a dict built by one function is enough

> **Tradeoff (the ledger entry):** DTOs cost a mapper and more types; accepted because the API shape can then change independently of storage and refactors, and clients cannot reach into server-owned state.

---

## 10. Validation at the boundary

**Definition.** Check **shape, type, range and size** of input at the edge, once, and hand the service only data that is valid by construction. **Business rules stay in the domain.**

| Kind | Example | Lives in | Status |
| :--- | :--- | :--- | :-: |
| Shape and format | `vehicleType` in `{BIKE, CAR, TRUCK}`; plate 1–16 chars; body ≤ 1 KB | boundary | `400` / `413` / `422` |
| Existence | the lot or ticket exists | service | `404` |
| Business rule | a free slot exists; paid before exit | domain entity | `409` |

**The non-obvious trigger.** A **second entry point**. Validation in the controller works until a queue consumer, a batch job or the machine-coding `main` calls the service directly. So both layers check: the boundary checks shape, and the entity guards its invariants (`Ticket.exit` refuses to skip `PAID`).

**Naive:** no validation, so a `NullPointerException` becomes a `500` and the client is blamed on the server; or report only the first error and force five round trips.

**Fix:** `check_body(data, rules)` parses, normalises, and returns **all** problems at once.

* run: `{"vehicleType":"SPACESHIP","plate":"!!"}` gives `422` with two field errors in one response
* run: malformed JSON is `400`; a 2 KB body is `413`

### Rules people get wrong

* **Reject unknown fields.** A typo (`plat`) would otherwise be dropped silently
  * run: the query typo `limt=5` gives `422 UNKNOWN_FIELD` instead of silently using the default
  * cost: see §8 (new clients against old servers)
* Allow-lists (an enum) beat deny-lists
* **Normalise before checking or comparing:** `" ka01ab1234 "` becomes `KA01AB1234`
* Limits are part of the contract (body size, page size, key length)
* In Java the compact constructor of a `record` does this job: an invalid `ParkRequest` cannot exist (§12)
* Do not echo raw input unescaped in error text

> **Tradeoff (the ledger entry):** Strict boundary validation costs code and occasional client friction; accepted because bad data is rejected once, early and with a precise reason, instead of surfacing as a `500` three layers down.

---

## 11. REST vs GraphQL vs RPC

All cells are from knowledge, not verified here.

| | REST over JSON | GraphQL | RPC (e.g. gRPC) |
| :--- | :--- | :--- | :--- |
| The contract is | resources plus HTTP semantics | a typed schema; the client picks fields | typed methods in an IDL |
| Strong at | public APIs, caching, tooling everywhere | many client types needing different slices of a graph | internal service-to-service, streaming, strict schemas |
| Costs | over/under-fetching, several round trips | query-cost limits, N+1, harder caching; errors usually come back inside a `200`, so §4 does not apply directly | awkward from browsers, tighter coupling, a shared IDL to manage |
| Evolving | additive fields, versions | deprecate fields in one schema | add fields, never reuse numbers |

* **Judgement.** Default to REST for a public API and for an interview. Choose RPC for internal hot paths with a shared IDL. Choose GraphQL when several clients genuinely need different data and you can afford to run it
  * **Say the reason, not the preference**
* The parking lot is REST: few clients, CRUD-like resources, and caching of `availability` matters
* **The concerns of §5–§10 do not disappear when the style changes; they move.** Idempotency, pagination, errors and compatibility still need an answer in all three

> **Tradeoff (the ledger entry):** REST costs fetch precision and some modelling awkwardness; accepted as the default because its semantics are universally understood by tools and teammates.

---

## 12. The in-process contract (machine-coding rounds)

**Definition.** The same contract between **classes**, with no HTTP. In a machine-coding round this is the first thing to write: service interface, DTO records, exceptions. The rest is implementation.

```java
record ParkRequest(String requestId, VehicleType type, String plate) {
    ParkRequest { /* requestId required; type required; plate trimmed, upper-cased, 1-16 of A-Z0-9- */ }
}

interface ParkingService {
    /** Idempotent on request.requestId: a repeat returns the original ticket. */
    TicketView park(ParkRequest request) throws LotFullException, RequestIdReusedException;

    /** Idempotent on requestId. The amount is computed here, never supplied by the caller. */
    PaymentView pay(String ticketId, String requestId)
            throws TicketNotFoundException, AlreadyPaidException, InvalidRequestException;

    TicketView unpark(String ticketId) throws TicketNotFoundException, TicketNotPaidException;
}

interface AvailabilityQuery { Availability availability(); }   // ISP: the display board needs one read
```

Full file, compiled and run (14 checks): [java/ParkingContract.java](java/ParkingContract.java). Everything on the left is the HTTP contract; everything on the right is its in-process twin.

| HTTP contract | In-process contract |
| :--- | :--- |
| resource + method | method name (`park`, `pay`, `unpark`) |
| request DTO and `422` | `record` with a validating compact constructor |
| response DTO | `TicketView` record, never the entity |
| `Idempotency-Key` | `requestId` parameter |
| status + `code` | exception class (`LotFullException` ↔ `409 LOT_FULL`) |
| exception-to-status table | `HttpMapping`, in the controller layer only |
| read-only endpoint | `AvailabilityQuery` (ISP) |

### Rules people get wrong

* **Declare unchecked exceptions in `throws` and Javadoc** so the call site shows what can go wrong
  * checked exceptions force handling but break lambdas and streams; unchecked-but-declared is the compromise
* One exception class per failure the caller can act on
  * not `RuntimeException("full")`, not `boolean park(...)` (it loses *why*), not a `null` return
  * [Phase 6](../../../README.md#phase-6-the-7-step-lld-interview-execution-blueprint) lists custom exceptions at step 6; they are part of the interface, so draft them at step 5 with it
* Return views, not entities, even in-process; otherwise callers mutate state around the invariants ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation))
* Callers hold the interface ([DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip)); `InMemoryParkingService` can become a SQL-backed one with no caller edited
* **ISP, checked:** a display board that holds `AvailabilityQuery` and calls `board.park(...)` fails to compile with `cannot find symbol`
* A subtype must raise the same exceptions as the base ([LSP](../../01-solid-principles/README.md#3-l--liskov-substitution-principle-lsp))
* Idempotency matters in-process too, as soon as there are retries (a double-clicked button, a redelivered queue message)
* If the interviewer says "now make it a REST API", the table above is the answer

> **Tradeoff (the ledger entry):** Writing views, exceptions and a narrow interface before any logic costs the first minutes of the round; accepted because the interviewer reads the contract first, and it fixes every later decision.

---

## Contract smells checklist

Run each quick test against a design before calling it done.

| Smell | Quick test | § |
| :--- | :--- | :-: |
| Terms left unwritten: sort order, `null` vs absent, time zone, units | grep the spec for each | 1 |
| The contract exists only as an example in a wiki | is there a test that fails when it breaks? | 1 |
| A verb in the path (`/parkVehicle`) | read the URL aloud: is it a noun? | 2 |
| State change on `GET` | could a prefetcher call it? | 3 |
| `200` with `{"success": false}` | does `curl -f` or monitoring see the failure? | 4 |
| Error body differs per endpoint | how many distinct error shapes exist? | 5 |
| Clients branch on the `message` | reword the message: does anything break? | 5 |
| Stack trace or SQL in a `500` | force a failure and read the body | 5 |
| Money or inventory `POST` with no key | drop the connection after sending, then retry: what happens? | 6 |
| Idempotency check is not atomic | send 8 concurrent requests with one key | 6 |
| List with no `limit`, or a bare-array root | can you add `nextCursor` without breaking anyone? | 7 |
| `?page=` over a list that changes | insert one row between two page requests | 7 |
| A field's type or meaning changed inside a version | run the old consumer's contract test | 8 |
| A new enum value in a response, no client rule | does a strict client throw? | 8 |
| The entity serialised, or the body bound onto it | rename a private field; send `"status":"PAID"` | 9 |
| A server-computed value accepted from the client | can you send `amount`? | 9 |
| Validation only in the controller | call the service directly with bad input | 10 |
| Unknown request fields silently ignored | send a typo | 10 |
| `boolean`/`null` results, or one `RuntimeException` for everything | can the caller tell *why* it failed? | 12 |

---

## Worked example: the parking lot over HTTP

| File | Layer | Knows about |
| :--- | :--- | :--- |
| [python/parking_service.py](python/parking_service.py) | domain and service | no HTTP, no JSON, no status codes |
| [python/http_api.py](python/http_api.py) | boundary | routes, DTOs, validation, error mapping, idempotency, the socket glue (about 20 lines) |
| [python/check_contract.py](python/check_contract.py) | proof | HTTP only: it cannot see the entities |

* `Api.handle(method, target, headers, body)` returns `(status, headers, body)` with no sockets inside, so the contract can be tested without a server
* The check script starts the service on port `0` (the OS picks a free one) and always stops it

The `curl` run from the check script (headers `Server`, `Date`, `Content-Length` removed). First, park with a key:

```
$ curl -i -X POST $BASE/v1/lots/L1/tickets -H 'Content-Type: application/json' \
       -H 'Idempotency-Key: demo-1' -d '{"vehicleType":"CAR","plate":"ka01ab1234"}'
HTTP/1.0 201 Created
Content-Type: application/json
Location: /v1/lots/L1/tickets/tk_b42b929b
Sunset: Fri, 31 Dec 2027 23:59:59 GMT

{"id": "tk_b42b929b", "lotId": "L1", "vehicleType": "CAR", "plate": "KA01AB1234", "status": "ACTIVE", "enteredAt": "2026-12-09T08:34:59Z", "fee": 40.0}
```

The same command again returns `HTTP/1.0 201 Created` with `Idempotent-Replayed: true` and the same ticket id. An invalid request:

```
$ curl -i -X POST $BASE/v1/lots/L1/tickets -H 'Content-Type: application/json' \
       -d '{"vehicleType":"SPACESHIP","status":"PAID"}'
HTTP/1.0 422 Unprocessable Content
Content-Type: application/problem+json
Sunset: Fri, 31 Dec 2027 23:59:59 GMT
```

(the body is the one quoted in §5.)

**What the run proved** (65 checks in `check_contract.py`, 14 in the Java file; all passed)

* §2–§3: `Location` resolves; `GET …/exit` is `405 Allow: POST`; `DELETE` twice is `204` then `404` with the slot freed once
* §4–§5: 12 error responses share one shape; every domain exception is mapped; an injected `500` does not leak its message; 8 concurrent parks for one truck slot give exactly one `201` and seven `409`
* §6: duplicate without a key; one ticket with a key; `422` on key reuse; 8 concurrent same-key requests give one ticket; failures are not stored; `pay` replays one payment, a new key gets `409`
* §7: offset duplicates and skips; the cursor does neither
* §8: the v1 consumer against unchanged, additive and breaking servers; `Sunset` on v1 only; v1 and v2 serve the same ticket
* §9–§10: mass assignment rejected with nothing created; exact response keys; all field errors at once; `413`; plate normalised
* The checks were also run against **eight deliberately broken copies** of the service (replay disabled, cursor ignoring its position, locks removed with a gap added between check and act, an internal field leaked, unknown fields ignored, a different 404 shape, a leaking `500`). Every break was caught. The first attempt exposed a flaw in the check itself (an unbounded cursor loop that hung), which is now bounded.

<details>
<summary><b>Not covered by the code</b></summary>

* Authentication, authorisation and per-caller key scope; rate limiting (`429`)
* Key expiry (TTL) and a persistent key store with a unique constraint
* Optimistic concurrency for updates (`ETag` and `If-Match`); `HEAD`, `OPTIONS`, content negotiation; TLS
* Load behaviour: it is a single process with one lock, HTTP/1.0 only
* GraphQL and gRPC code (§11 is a table from knowledge)

</details>

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot adds **reservations**: a driver reserves a slot for a time window from the mobile app, prepays, may change the window or cancel, and sees "my reservations". Two app versions are in the wild and old ones cannot be force-updated. The v1 prototype returns `window: {"start": "2026-12-09 18:00", "end": "2026-12-09 20:00"}` (local time, no zone, text) and `deposit: 120.5`.

1. **Resources.** Write the URL, method and success status for: reserve, change the window, cancel, list "my reservations", check availability for a window. For each non-CRUD action say noun or action sub-resource, and name the alternative you rejected.
2. **Idempotency.** Which operations need a key? Define key scope and TTL, and the response to: same key and body; same key and a different window; same key while the first call is still running. What does a retry of *cancel* return, and is it consistent with §3?
3. **Errors.** List at least six failures with status, stable `code` and whether the client should retry. Include: the window exceeds capacity, the window is in the past, changing a reservation after it started, and "not found" vs "belongs to someone else".
4. **Breaking change.** `window` must become ISO-8601 instants with an offset, and `deposit` must become `{amount, currency}` in minor units. Decide v2 or expand-then-contract and write the migration in at most 8 lines: steps, what v1 responses carry, what you monitor before removing v1, who is told what.
5. **Pagination.** "My reservations" is sorted by start time, and users add reservations while scrolling. Choose the sort key, say whether it is unique, and write what the cursor contains.
6. **In-process.** Write the Java interface (signatures and exceptions) for the same operations, including what carries idempotency.

**Why this exercise matters.** The first endpoint list is easy. The marks are in "what if the client retries?" and "how do you change this without breaking the old app?". Afterwards, run the [smells checklist](#contract-smells-checklist) over your answer and fix every hit.

---

## Sources

Recorded for orientation. **None of these was fetched during this write-up** (see Verification note).

* Video resources, taken as listed in the [parent README](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture). The lengths, view counts and "covers" text are the parent's and were not re-checked.
  * [Hello Interview - API Design in System Design Interviews (Meta Staff)](https://www.youtube.com/watch?v=DQ57zYedMdQ)
  * [ByteByteGo - Good APIs vs Bad APIs: 7 Tips for API Design](https://www.youtube.com/watch?v=_gQaygjm_hg)
  * [ByteMonk - 9 Must-Know REST API Design Principles](https://www.youtube.com/watch?v=pJ83mmqcvoQ)
  * [Java Guides - Understanding the DTO Pattern in 4 Minutes](https://www.youtube.com/watch?v=MAIkC9KctVw)
  * [Daniel Smidstrup - Controller-Service-Repository in Spring Boot](https://www.youtube.com/watch?v=D44si7o4ndg)
* Standards, **from knowledge, not fetched** (no links given on purpose)
  * RFC 9110, *HTTP Semantics*: safe and idempotent methods; meanings of `409`, `413`, `422`, `405` with `Allow`
  * RFC 9457, *Problem Details for HTTP APIs* (obsoletes RFC 7807): the `type`, `title`, `status`, `detail` members
  * RFC 8594, *The Sunset HTTP Header Field*
  * `Idempotency-Key`: a widely used header convention with an IETF draft; its current status was not checked
* Concepts, from knowledge: Hyrum's law; the tolerant reader; keyset (cursor) pagination
* Earlier modules: [OOP](../../00-oop-foundations/README.md), [SOLID](../../01-solid-principles/README.md)

---

**Verification note:** Status **🟡 written**. No sources were fetched and no memory-less verifier rounds were run. Behaviour claims were checked by running code, on Python 3.13.3 and OpenJDK 17.
* **Run:** [check_contract.py](python/check_contract.py) passed 65 checks over real HTTP on `127.0.0.1`, including `curl` and a standalone `python3 -I http_api.py 0` process; [ParkingContract.java](java/ParkingContract.java) compiles with `-Xlint:all,-serial` and passed 14 checks. The ISP misuse (`board.park(...)`) was confirmed to fail to compile. After every run no listener remained.
* **Mutation check:** eight deliberately broken copies of the service were each caught. The concurrency checks only count as evidence because the broken copies (with a gap between check and act) failed them; a first version of that mutation put the delay in the wrong place and was not caught, so it was redone.
* **Standards and §11** come from knowledge and were not checked against the RFC texts. The reason phrase for `422` printed above (`Unprocessable Content`) is what Python 3.13 sends; older versions print `Unprocessable Entity`, and the status number is what matters.
* **Limits of the demo:** one process, one lock, in-memory state, no authentication, no key TTL. These are listed under "Not covered by the code".
* **Parent README:** no factual error was found in how it describes these topics, but its Phase 5 "Core Topics to Master" lists DTOs and layering only, with no API-contract topics beyond three videos; this module fills that gap. Whether the three videos cover what the parent's table says was not checked.

**Previous module:** [Architecture 1 · Schema Design](../01-schema-design/README.md) · **Next module:** [Architecture 3 · Clean Architecture & Layering](../03-clean-architecture/README.md)
