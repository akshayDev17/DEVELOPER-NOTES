## 3. The sub-problem: saying which operation you mean — methods

**The problem.** Payload bytes alone say nothing about intent. One peer is declaring a queue, another is publishing a message, a third is acknowledging a delivery. Both sides need a small, agreed index that names the operation before its arguments.

**The solution in one line.** Every operation is a **method**: a 2-octet `classId`, a 2-octet `methodId`, then the method's argument fields (encoded per §2). A method frame's payload is literally `classId` + `methodId` + arguments. Classes 10, 20, 40, 50, 60, 85 and 90 are the ones you need — their full index is the next table. (The encoder for method payloads lives in §9.2.)

---

### 3.1 Master class / method ID table

Complete and verified against the spec XML, the extended XML and RabbitMQ's generated `rabbit_framing_amqp_0_9_1.erl` (`method_id/1`). "ext" = RabbitMQ extension, not in the original 0-9-1 XML.

| Class | ID | Method | `methodId` | Carries content | Sync (`-ok` reply) |
|---|---|---|---|---|---|
| **connection** | **10** | `start` | 10 | no | yes |
| | | `start-ok` | 11 | no | — |
| | | `secure` | 20 | no | yes |
| | | `secure-ok` | 21 | no | — |
| | | `tune` | 30 | no | yes |
| | | `tune-ok` | 31 | no | — |
| | | `open` | 40 | no | yes |
| | | `open-ok` | 41 | no | — |
| | | `close` | 50 | no | yes |
| | | `close-ok` | 51 | no | — |
| | | `blocked` *ext* | 60 | no | no |
| | | `unblocked` *ext* | 61 | no | no |
| | | `update-secret` *ext* | 70 | no | yes |
| | | `update-secret-ok` *ext* | 71 | no | — |
| **channel** | **20** | `open` | 10 | no | yes |
| | | `open-ok` | 11 | no | — |
| | | `flow` | 20 | no | yes |
| | | `flow-ok` | 21 | no | — |
| | | `close` | 40 | no | yes |
| | | `close-ok` | 41 | no | — |
| **access** | **30** | `request` | 10 | no | yes |
| | | `request-ok` | 11 | no | — |
| **exchange** | **40** | `declare` | 10 | no | yes |
| | | `declare-ok` | 11 | no | — |
| | | `delete` | 20 | no | yes |
| | | `delete-ok` | 21 | no | — |
| | | `bind` *ext* | 30 | no | yes |
| | | `bind-ok` *ext* | 31 | no | — |
| | | `unbind` *ext* | 40 | no | yes |
| | | `unbind-ok` *ext* | **51** | no | — |
| **queue** | **50** | `declare` | 10 | no | yes |
| | | `declare-ok` | 11 | no | — |
| | | `bind` | 20 | no | yes |
| | | `bind-ok` | 21 | no | — |
| | | `purge` | 30 | no | yes |
| | | `purge-ok` | 31 | no | — |
| | | `delete` | 40 | no | yes |
| | | `delete-ok` | 41 | no | — |
| | | `unbind` | 50 | no | yes |
| | | `unbind-ok` | 51 | no | — |
| **basic** | **60** | `qos` | 10 | no | yes |
| | | `qos-ok` | 11 | no | — |
| | | `consume` | 20 | no | yes |
| | | `consume-ok` | 21 | no | — |
| | | `cancel` | 30 | no | yes |
| | | `cancel-ok` | 31 | no | — |
| | | `publish` | 40 | **yes** | no |
| | | `return` | 50 | **yes** | no |
| | | `deliver` | 60 | **yes** | no |
| | | `get` | 70 | no | yes |
| | | `get-ok` | 71 | **yes** | — |
| | | `get-empty` | 72 | no | — |
| | | `ack` | 80 | no | no |
| | | `reject` | 90 | no | no |
| | | `recover-async` | 100 | no | no (deprecated) |
| | | `recover` | 110 | no | yes |
| | | `recover-ok` | 111 | no | — |
| | | `nack` *ext* | 120 | no | no |
| | | `credit` *ext* | 200 | no | no |
| | | `credit-ok` *ext* | 201 | no | — |
| | | `credit-drained` *ext* | 202 | no | no |
| **confirm** | **85** | `select` *ext* | 10 | no | yes |
| | | `select-ok` *ext* | 11 | no | — |
| **tx** | **90** | `select` | 10 | no | yes |
| | | `select-ok` | 11 | no | — |
| | | `commit` | 20 | no | yes |
| | | `commit-ok` | 21 | no | — |
| | | `rollback` | 30 | no | yes |
| | | `rollback-ok` | 31 | no | — |

Oddities to hard-code correctly:

- **`exchange.unbind-ok` is ID 51, not 41.** Both the extended XML and RabbitMQ's generated `method_id('exchange.unbind_ok')` give `{40, 51}`. Do not "fix" it to 41: that is a different, nonexistent method.
- **Only four methods carry content**: `basic.publish`, `basic.return`, `basic.deliver`, `basic.get-ok` (RabbitMQ's `method_has_content/1`). Everything else is method-frame only.
- `access` (class 30) is deprecated in 0-9-1. RabbitMQ implements `access.request` as a **no-op** returning `access.request-ok` for old clients ([docs: spec differences](https://www.rabbitmq.com/docs/spec-differences)).
- RabbitMQ's `basic.credit` family (IDs 200-202) is a newer extension used for stream credit accounting; ignore it unless you are implementing streams.

**Where this leaves you.** You can name any operation and write its arguments. Next: how two peers start talking at all — see §4.

---

