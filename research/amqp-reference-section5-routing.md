## 5. The sub-problem: where does the message go — exchanges, routing, queues

**The problem.** A publisher writes to a named exchange with a routing key. What decides which queue(s) receive that message? How does a queue get created, bound, deleted — and what do `durable`, `exclusive`, `auto-delete` and the `x-` arguments actually do?

**The solution in one line.** **Exchanges** are named routing tables; **bindings** are rules on them; **queues** hold the messages. The exchange type — `direct`, `fanout`, `topic`, `headers` — picks the matching rule. Declare each piece with its flags and arguments, then nobody has to guess at runtime.

---

### 5.1 Exchange types and exact routing rules

An exchange is a routing table. `exchange.declare.type` (`exchangeKind`) selects the matching function. RabbitMQ ships `direct`, `fanout`, `topic`, `headers` plus plugin types (`local-random` on recent versions, `x-consistent-hash`, `x-modulus-hash`, `x-random`, `x-recent-history`, `x-jms-topic`).

**Direct** — exact equivalence between the message's `routingKey` and the binding's routing key.

```
route(message, binding) = (message.routingKey == binding.routingKey)
```

Spec rule (`queue.bind` `direct-exchange-key-matching`): "If a message queue binds to a direct exchange using routing key K and a publisher sends the exchange a message with routing key R, then the message MUST be passed to the message queue if K = R."

**Fanout** — every bound destination; the routing key is **ignored**.

**Topic** — pattern match of `message.routingKey` against the binding key pattern; keys are segmented on `.` (`"regions.na.cities.*"`). RabbitMQ docs give the canonical cases:

- `*` matches **exactly one** segment. Pattern `regions.na.cities.*` matches `regions.na.cities.toronto` and `regions.na.cities.newyork` but **not** `regions.na.cities`.
- `#` matches **zero or more** segments. Pattern `audit.events.#` matches `audit.events`, `audit.events.users.signup` and `audit.events.orders.placed`, but not `audit.users` (second segment differs).
- `#` alone matches every routing key, making it fanout-like for that binding.

Implementing `#` needs NFA/backtracking matching, not a simple split-and-compare: `a.#.b` must match both `a.b` (zero segments) and `a.x.y.b` (many).

**Headers** — matching is on the **message headers** field table, not the routing key. Binding arguments contain `x-match` plus the header pairs to compare. RabbitMQ's `rabbit_exchange_type_headers.erl` accepts four values:

| `x-match` value | Rule |
|---|---|
| `all` (also the **default** when absent) | every binding argument must be present in the message headers with an **equal** value |
| `any` | at least one binding argument matches |
| `all-with-x` | logical same as `all`, but it also requires the `x-match` header to be present on the message |
| `any-with-x` | logical same as `any`, plus requires the `x-match` header on the message |

Any other `x-match` value is an error (RabbitMQ: "Invalid x-match field value … expected all, any, all-with-x, or any-with-x"), and `x-match` must be a string type.

Other routing rules that apply to **all** types:

- **A queue gets the message at most once** even if several of its bindings match (`unique` rule).
- **Duplicate bindings are legal and ignored** (`duplicates` rule): two identical `queue.bind` calls are not an error.
- A durable queue may bind to a transient exchange; bindings of durable queue + durable exchange are durable and must be restored after restart.
- The server should support at least 4 bindings per queue and at least 16 consumers per queue (spec floors, not limits).

---

### 5.2 The default exchange and the amq.* exchanges

- **Default exchange**: exchange name `""` (empty string). It always exists; it is a **direct** exchange. When a queue is declared, RabbitMQ **implicitly binds it to the default exchange with the routing key equal to the queue name** — so `basic.publish` to `""` with `routingKey = "my.queue"` delivers to queue `my.queue`.
- Publishing with an empty exchange name must be accepted by the server.
- **Erratum #14 / RabbitMQ behaviour**: the default exchange cannot be accessed at all other than by publishing. `exchange.declare` on `""`, `queue.bind` to `""`, `exchange.bind` with `""` as source or destination, and `exchange.delete` on `""` are all rejected. The 0-9-1 spec text only mentions bind and publish, so this is stricter than the letter of the spec.
- **`amq.*` exchange immutability**: the spec forbids declaring an exchange whose name starts with `amq.`; RabbitMQ also **prohibits deleting** them ([docs: spec differences](https://www.rabbitmq.com/docs/spec-differences)).
- **Pre-declared per vhost** (RabbitMQ's `rabbit_vhost.erl`; erratum #20 notes they are **durable**):

| Name | Type | Internal | Notes |
|---|---|---|---|
| `""` | direct | no | default exchange |
| `amq.direct` | direct | no | per the 0-9-1 spec |
| `amq.topic` | topic | no | |
| `amq.fanout` | fanout | no | |
| `amq.match` | headers | no | per the 0-9-1 **PDF** |
| `amq.headers` | headers | no | per the 0-9-1 **XML** (RabbitMQ ships both) |
| `amq.rabbitmq.trace` | topic | yes | RabbitMQ's trace exchange ("firehose") |

---

### 5.3 exchange.declare / delete / bind / unbind

| Method | ID | Fields, wire order |
|---|---|---|
| `exchange.declare` | 40 / 10 | `ticket` u16 (reserved, 0) · `exchangeName` shortstr · `exchangeKind` shortstr (e.g. `"direct"`) · **bits:** `passiveFlag`, `durableFlag`, `autoDeleteFlag`, `internalFlag`, `doNotWaitForReplyFlag` · `declarationArguments` table |
| `exchange.declare-ok` | 40 / 11 | *(none)* |
| `exchange.delete` | 40 / 20 | `ticket` u16 · `exchangeName` shortstr · **bits:** `ifUnusedFlag`, `doNotWaitForReplyFlag` |
| `exchange.delete-ok` | 40 / 21 | *(none)* |
| `exchange.bind` *ext* | 40 / 30 | `ticket` u16 · `destinationExchangeName` shortstr · `sourceExchangeName` shortstr · `routingKey` shortstr · **bit:** `doNotWaitForReplyFlag` · `bindingArguments` table |
| `exchange.bind-ok` *ext* | 40 / 31 | *(none)* |
| `exchange.unbind` *ext* | 40 / 40 | `ticket` u16 · `destinationExchangeName` · `sourceExchangeName` · `routingKey` · `doNotWaitForReplyFlag` · `bindingArguments` |
| `exchange.unbind-ok` *ext* | 40 / **51** | *(none)* |

Semantics:

- **`passive`**: "check it exists, don't create". If it does not exist → **404 not-found** (channel error). A passive declare must not create anything. The spec's odd sentence "a declare with both passive and no-wait has no effect" is **ignored by RabbitMQ** (erratum #9): it still raises 404/405 even with `no-wait`.
- **Equivalence rule**: if the exchange exists and `durable`/`auto-delete`/`type`/`arguments` differ from the declaration, the server must raise a channel exception. **RabbitMQ uses 406 precondition-failed** (erratum #6). The spec's separate "typed" rule demanding a **connection** error of `not-allowed` for a type mismatch is called superfluous by the errata; RabbitMQ reports 406.
- **`durable`**: metadata survives restart. All pre-declared `amq.*` exchanges are durable in RabbitMQ.
- **`auto-delete`**: **un-deprecated** by RabbitMQ (erratum #25): the exchange is deleted when its **last binding is removed**, and only if it had at least one binding. The spec marked this deprecated; RabbitMQ restores it.
- **`internal`**: **un-deprecated** by RabbitMQ (erratum #26): an internal exchange cannot be published to directly — `basic.publish` to an internal exchange → 403 access-refused. It exists for exchange-to-exchange wiring.
- **`no-wait`**: server must not send `-ok`; errors are still raised asynchronously as channel/connection exceptions.
- **exchange-to-exchange bindings** (RabbitMQ extension, capability `exchange_exchange_bindings`): `exchange.bind` creates "messages routed to source also go to destination"; `unbind` removes that. Neither source nor destination may be the default exchange. Routing follows the graph but a cycle-detection / dedupe pass ensures a message does not loop forever or get delivered twice to the same queue.
- `exchange.delete{ if-unused }`: delete only if it has no bindings.

---

### 5.4 queue.declare / bind / unbind / purge / delete

| Method | ID | Fields, wire order |
|---|---|---|
| `queue.declare` | 50 / 10 | `ticket` u16 (0) · `queueName` shortstr (**empty = server generates a name**) · **bits:** `passiveFlag`, `durableFlag`, `exclusiveFlag`, `autoDeleteFlag`, `doNotWaitForReplyFlag` · `declarationArguments` table |
| `queue.declare-ok` | 50 / 11 | `queueName` shortstr · `messageCount` u32 (messages ready) · `consumerCount` u32 |
| `queue.bind` | 50 / 20 | `ticket` u16 · `queueName` · `exchangeName` · `routingKey` · **bit:** `doNotWaitForReplyFlag` · `bindingArguments` table |
| `queue.bind-ok` | 50 / 21 | *(none)* |
| `queue.purge` | 50 / 30 | `ticket` u16 · `queueName` · **bit:** `doNotWaitForReplyFlag` |
| `queue.purge-ok` | 50 / 31 | `messageCount` u32 (number purged) |
| `queue.delete` | 50 / 40 | `ticket` u16 · `queueName` · **bits:** `ifUnusedFlag`, `ifEmptyFlag`, `doNotWaitForReplyFlag` |
| `queue.delete-ok` | 50 / 41 | `messageCount` u32 (number deleted) |
| `queue.unbind` | 50 / 50 | `ticket` u16 · `queueName` · `exchangeName` · `routingKey` · `bindingArguments` table — **no `no-wait` bit** |
| `queue.unbind-ok` | 50 / 51 | *(none)* |

Semantics and traps:

- **Empty `queueName` in `declare` = server-named queue.** The generated name comes back in `queue.declare-ok.queueName`; RabbitMQ generates names like `amq.gen-<random>`. Server-named queues are the normal way to get an exclusive reply queue.
- **Empty `queueName` in other methods means "the current queue for the channel"** — the last queue declared on that channel. Using an unnamed queue without having declared one → 502 (the spec says channel exception; **erratum #18: RabbitMQ treats it as a connection exception**).
- **`queue.bind` with empty queue name and empty routing key** uses the last declared queue's name for both. In practice, always send the queue name explicitly.
- **`purge`** removes all messages *not awaiting acknowledgement* — "the server MUST NOT purge messages that have already been sent to a client but not yet acknowledged".
- **`delete`** with `if-unused` (no consumers) and/or `if-empty` (no messages) fails with 406 when the condition is not met; deleting also dead-letters pending messages if a DLX is configured.
- **`queue.unbind` has no `no-wait` field** — erratum #24 calls this "the most glaring departure from the established pattern". You must expect `queue.unbind-ok`.
- `messageCount` in `declare-ok`/`purge-ok`/`delete-ok` is the count of **ready** messages ("not waiting acknowledgement").
- **Equivalence rule** as for exchanges: re-declaring an existing queue with different `durable`/`exclusive`/`auto-delete`/`arguments` → **406 precondition-failed** in RabbitMQ (erratum #6).
- **Durable + exclusive** is undefined by the spec; **RabbitMQ treats it as a request for an exclusive transient queue** (erratum #30).

---

### 5.5 Durability matrix

| Thing | Flag / field | Survives broker restart |
|---|---|---|
| Exchange metadata | `exchange.declare.durable = true` | yes |
| Queue metadata (+ its messages that are persistent) | `queue.declare.durable = true` | yes |
| Binding | durable queue + durable exchange → binding is durable | yes |
| Message body | content property `delivery-mode = 2` | yes, **only** if the queue is durable |
| Message body | `delivery-mode = 1` (or absent) | no |
| Message body | `delivery-mode` unspecified | treated as 1 (transient) |

Spec rules on persistence: the server "SHOULD respect the persistent property" and "MUST NOT discard a persistent basic message in case of a queue overflow"; "persistence without durable queues makes no sense". A persistent message to a durable queue is **not** guaranteed to be on disk when the publisher's `basic.publish` returns — that is what publisher confirms (§8.1) are for.

RabbitMQ notes that transient **non-exclusive** classic queues are deprecated; durable queues (or exclusive queues, or durable queues with a short `x-expires`) are the supported choices.

---

### 5.6 Exclusive and auto-delete semantics

- **Exclusive queue** (`queue.declare.exclusive = true`): owned by the declaring **connection**; deleted when that connection closes. No other connection may declare (even passively), bind, unbind, consume, `basic.get`, purge or delete it. Spec text is sloppy about which operations this covers (erratum #7 — "declare" appears twice, `basic.get`/`queue.unbind` missing), and RabbitMQ extends exclusivity to all of: declare (incl. passive), bind, unbind, purge, delete, consume, get. Other connections get **405 resource-locked**. **Exclusivity is checked before everything else** (erratum #8): a conflicting access gets 405 even if there is also a non-equivalence or not-found problem.
- **Auto-delete queue** (`auto-delete = true`): deleted when the **last consumer cancels**. It is only eligible if it *had* a consumer: "consuming with basic.get does not count as having a consumer", and a consumer that died without `basic.cancel` does not trigger deletion (erratum #5). RabbitMQ deletes auto-delete queues **synchronously** with `basic.cancel`, channel close and connection close; exclusive queues are deleted synchronously on channel/connection close. Similarly for auto-delete exchanges on last unbind.
- **Exclusive consumer** (`basic.consume.exclusive = true`): only this consumer may consume from the queue; requesting it on a queue that already has consumers → **403 access-refused**.
- Note the autodelete/exclusive sentences in the spec are ambiguous about *when* deletion happens; RabbitMQ chose synchronous, before replying (erratum #5).

---

### 5.7 The x-arguments that matter

All are entries in the `declarationArguments` / `consumerArguments` field tables. Types in the field table: strings are `S` (longstr), booleans `t`, integers `I`/`l`. RabbitMQ docs strongly prefer **policies** over hardcoded `x-arguments` because policies can be changed at runtime, but the arguments are the only wire-level way to set them at declare time.

| Argument | Applies to | Type | Values / semantics |
|---|---|---|---|
| `x-dead-letter-exchange` | queue | string | Exchange name to re-publish to when a message is dead-lettered. If absent, dead-lettering is off. If set but the routing key isn't set, the message's **original routing key** is used. |
| `x-dead-letter-routing-key` | queue | string | Routing key used when dead-lettering, replacing the original. |
| `x-message-ttl` | queue | integer (ms) | Per-queue message TTL. Expired messages are dropped or dead-lettered. |
| `x-expires` | queue | integer (ms) | Queue TTL: delete the queue after this long **unused** (no consumers, not redeclared, not got). |
| `x-max-length` | queue | integer | Maximum number of ready messages; overflow behaviour from `x-overflow`. |
| `x-max-length-bytes` | queue | integer | Maximum size in bytes. |
| `x-overflow` | queue | string | `drop-head` (default), `reject-publish`, `reject-publish-dlx`. `reject-publish` refuses new publishes; `reject-publish-dlx` also dead-letters them. |
| `x-max-priority` | queue | integer | Priority queue: enables the message `priority` property, 0..`x-max-priority` (max 255 in the spec, 0–9 recommended). **Classic queues only**; quorum queues always provide the full 0-31 range and ignore this argument. |
| `x-queue-type` | queue | string | `classic` (default), `quorum`, `stream`. Must be set at declare time. |
| `x-single-active-consumer` | queue | boolean | Only one consumer on the queue is active at a time; others wait. |
| `x-delivery-limit` | quorum queue | integer | Poison-message handling: dead-letter/discard after this many **`basic.reject`-style** redeliveries (default **20**). |
| `x-priority` | **consumer** | integer | Consumer priority; higher numbers receive messages first. Both positive and negative allowed. Default 0. |
| `x-dead-letter-strategy` | quorum queue | string | Quorum-specific dead-letter strategy. |

**When does dead-lettering happen?** RabbitMQ's list (from `docs/dlx`):

1. The consumer negatively acknowledges with `basic.reject` or `basic.nack` **with `requeue=false`** (or an AMQP 1.0 `rejected` outcome);
2. the message **expires** by per-message TTL;
3. the message is **dropped because the queue exceeded a length limit**;
4. the message is returned to a quorum queue more times than the **delivery-limit**.

If an entire queue expires (queue TTL), its messages are **not** dead-lettered. Dead-letter exchanges are ordinary exchanges. The DLX routing key may be replaced by `x-dead-letter-routing-key`; otherwise the original routing key is reused. `x-dead-letter-exchange`-style **arguments override the policy value**.

---

### 5.8 Classic, quorum and stream queues

| | classic | quorum | stream |
|---|---|---|---|
| `x-queue-type` | `classic` | `quorum` | `stream` |
| Replication | none by default (older mirroring deprecated) | Raft-ish quorum of replicas | replicated log |
| Model | FIFO buffer | durable, replicated FIFO, poison-message handling | append-only log with retention |
| Priority | `x-max-priority` (0..N) | fixed 0-31, `x-max-priority` ignored | no |
| TTL | yes | yes | **no** — use retention (`x-max-age`, `x-max-length-bytes`) |
| Length limits | yes | yes | **no** — retention |
| Delivery limit | — | `x-delivery-limit` (default 20) | — |
| `basic.reject` vs `basic.nack` | same effect | `reject` increments the delivery count, `nack` does not | n/a |
| Key args | `x-max-priority`, `x-max-length`, `x-overflow` | `x-delivery-limit`, `x-dead-letter-strategy` | `x-max-age`, `x-max-length-bytes`, `x-stream-max-segment-size-bytes`, `x-stream-filter-size-bytes` |

For a minimal 0-9-1 implementation, **classic semantics are the whole job**: per-queue ordered buffer, optional max length, optional TTL, optional dead-lettering. Quorum/stream are additive queue types that the broker selects by `x-queue-type`; on the wire, nothing changes — it is still `queue.declare` + `basic.consume` + `basic.ack`.

**Where this leaves you.** The topology is declared and you know where a message will land. Next: how the publisher hands the message over — see §6.

---

