# M12 · The sub-problem: who am I, and over what transport — security

> **Module question:** Who is the client, and over what transport: listeners, TLS and SASL?
> **Domain spine:** `page-views` events (200,000 per second at peak) $\rightarrow$ a partitioned, replicated Kafka topic $\rightarrow$ consumer groups (feed builder, abuse detector, search indexer, log store, and later an ML team).

---

## Table of contents

- [1. Listeners, security protocols, and what runs when](#1-listeners-security-protocols-and-what-runs-when)
- [2. TLS](#2-tls)
- [3. SASL: `SaslHandshake` and `SaslAuthenticate`](#3-sasl-saslhandshake-and-saslauthenticate)
- [4. The mechanisms](#4-the-mechanisms)
- [5. `client.id`, principals, and quotas](#5-clientid-principals-and-quotas)
- [6. What a minimal implementation must not skip](#6-what-a-minimal-implementation-must-not-skip)

---

**The problem.** A broker must be able to say which connections are encrypted, which are authenticated, and *as whom* — and a client must know how to begin, because there is no handshake on connect and the very first Kafka message may have to be preceded by a TLS handshake and followed by a SASL exchange.

**The solution in one line.** The listener's security protocol (one of four) decides whether TLS wraps the socket and whether SASL runs after the first message; SASL is `SaslHandshake` (17) to pick a mechanism, then `SaslAuthenticate` (36) to carry the mechanism's tokens inside Kafka messages.

## 1. Listeners, security protocols, and what runs when
A listener is `LISTENER_NAME://host:port`, and `listener.security.protocol.map` maps its name to a **security protocol**. There are exactly four, case-insensitive, and no others:

| Security protocol | TLS? | SASL? | What a connection does, in order |
|---|---|---|---|
| `PLAINTEXT` | no | no | TCP → `ApiVersions` → `Metadata` → data APIs |
| `SSL` | **yes** | no | TCP → **TLS handshake** → `ApiVersions` → data APIs |
| `SASL_PLAINTEXT` | no | yes | TCP → `ApiVersions` (optional) → TLS *no* → `SaslHandshake` → `SaslAuthenticate`… → data APIs |
| `SASL_SSL` | yes | yes | TCP → **TLS handshake** → `ApiVersions` → `SaslHandshake` → `SaslAuthenticate`… → data APIs |

- **TLS is below the protocol, SASL is inside it.** "do note that no Kafka protocol requests may take place on an SSL listener before the SSL handshake is finished" — and `ApiVersions` is above the TLS handshake. SASL is the opposite: it is itself Kafka messages (from 0.11), which is why `ApiVersions` can precede it.
- **The security protocol name may be used directly as the listener name**: "it is also possible to use the security protocol name as the listener name in `listeners`", e.g. `SSL://localhost:9092,PLAINTEXT://localhost:9093`. Kafka recommends explicit names anyway.
- **The inter-broker listener is separate** and chosen by `inter.broker.listener.name` (or `security.inter.broker.protocol`, whose default is `PLAINTEXT`). "The primary purpose of the inter-broker listener is partition replication." A KRaft controller listener is **separate again** and cannot be the same name.
- **`LISTENER_NOT_FOUND` (72)** means the request arrived on a listener that cannot serve it — typically a controller API sent to a client listener.
- **A listener has its own SASL mechanisms** via `sasl.enabled.mechanisms` and per-listener JAAS configuration (`listener.name.{listenerName}.{saslMechanism}.sasl.jaas.config`).

## 2. TLS
- **TLS is a transport wrapper, not a protocol message.** After the TCP connect, the client performs a TLS handshake, and only then writes the first Kafka length-prefixed message. There is no in-band "start TLS" message.
- **TLS can also authenticate** (mutual TLS): the client certificate becomes the principal. Under the default `principal.builder.class`, a `SSL` listener's authenticated identity is the certificate's distinguished name.
- **TLS is the one thing that costs Kafka its zero-copy path.** "TLS/SSL libraries operate at the user space (in-kernel `SSL_sendfile` is currently not supported by Kafka). Due to this restriction, `sendfile` is not used when SSL is enabled." A broker implementing TLS therefore copies every batch it sends.
- **`SASL_SSL` is the recommended combination for password mechanisms.** For PLAIN: "SASL/PLAIN should be used only with SSL as transport layer to ensure that clear passwords are not transmitted on the wire without encryption." For SCRAM: "SCRAM should be used only with TLS-encryption to prevent interception of SCRAM exchanges."
- **Per-listener TLS configuration** is keyed by listener name: `listener.name.<name>.ssl.keystore.location` and friends.

## 3. SASL: `SaslHandshake` and `SaslAuthenticate`
The two APIs exist for a version reason, and both are still in use.

| | **v0 style (Kafka 0.10)** | **v1 style (Kafka 0.11+)** |
|---|---|---|
| handshake | `SaslHandshakeRequest` (17) v0 | `SaslHandshakeRequest` (17) v1 |
| the tokens | "a series of SASL client and server tokens corresponding to the mechanism are sent as **opaque packets without wrapping the messages with Kafka protocol headers**" | "the `SaslAuthenticate` request/response are used, where the actual SASL tokens are **wrapped in the Kafka protocol**" |
| how you know it worked | implicitly, or by the next request failing | "The error code in the final message from the broker will indicate if authentication succeeded or failed" |
| framing | raw SASL bytes after the handshake — **no length prefix, no correlation id** | ordinary length-prefixed Kafka messages with correlation ids |

**`SaslHandshakeRequest` (key 17)** — `validVersions: "0-1"`, **`flexibleVersions: "none"`**, header v1 always.

| Field | Type | Versions | Plain name |
|---|---|---|---|
| `Mechanism` | `STRING` | 0+ | `securityMechanism` |

**Response:** `ErrorCode`, `Mechanisms[]` (the broker's enabled mechanisms).

- **`flexibleVersions: "none"`** — `SaslHandshake` is one of the very few APIs that never became flexible. Its schema comment explains why: "Version cannot be easily bumped due to **incorrect client negotiation for clients <= 2.4**." So a modern client sends `SaslHandshake` non-compact, with an empty tag buffer nowhere. That is the last protocol message in the whole catalogue that is like this.
- **The failure path closes the connection**: "If the requested mechanism is not enabled in the server, the server responds with the list of supported mechanisms **and closes the client connection**." The error is `UNSUPPORTED_SASL_MECHANISM` (33), and `Mechanisms[]` in that same response is what the client should have got right.
- **`ILLEGAL_SASL_STATE` (34)** means the request is not valid in the current SASL state.

**`SaslAuthenticateRequest` (key 36)** — `validVersions: "0-3"`, `flexibleVersions: "2+"`, header v1 for 0–1, v2 for 2, v3 on trunk.

| Field | Type | Plain name |
|---|---|---|
| `AuthBytes` | `BYTES` | `authenticationTokenBytes` — "the SASL authentication bytes from the client, as defined by the SASL mechanism" |

**`SaslAuthenticateResponse`**: `ErrorCode`, `ErrorMessage` (nullable), `AuthBytes`, and `SessionLifetimeMs` (**v1+**, `INT64`) — "Number of milliseconds after which only re-authentication over the existing connection to create a new session can occur."

- **A mechanism may take several round trips.** Each is one `SaslAuthenticate`. For SCRAM-SHA-256 that is client-first, server-first, client-final, server-final — four messages. `AuthBytes` is a `BYTES` field, so it is length-prefixed and safe to be empty.
- **`SASL_AUTHENTICATION_FAILED` (58)** is the failure; `ErrorMessage` carries the mechanism's own reason. `SECURITY_DISABLED` (54) means the broker has no authenticator configured at all.
- **`SessionLifetimeMs` is how re-authentication is scheduled.** A connection outlives its SASL session; the client must re-run the mechanism before the lifetime expires, over the same socket.
- **The 0.9-era GSSAPI special case, still honoured**: "For interoperability with 0.9.0.x clients, the first packet received by the server is handled as a SASL/GSSAPI client token **if it is not a valid Kafka request**. SASL/GSSAPI authentication is performed starting with this packet, skipping the first two steps above." A broker implementing SASL must therefore sniff the first bytes: a plausible `requestApiKey`/`requestApiVersion` pair means `ApiVersions`, anything else on a SASL listener means a legacy GSSAPI token.

## 4. The mechanisms
From the Kafka documentation, the supported mechanisms are exactly:

| Mechanism | Defined by | Notes |
|---|---|---|
| `GSSAPI` | Kerberos | needs `sasl.kerberos.service.name`; the oldest, and the one the 0.9 special case exists for |
| `PLAIN` | RFC 4616 | username/password. **Use only over TLS.** |
| `SCRAM-SHA-256` | RFC 5802 + RFC 7677 | challenge-response; credentials in the metadata log; iteration count minimum 4096 |
| `SCRAM-SHA-512` | RFC 5802 | same, SHA-512 |
| `OAUTHBEARER` | RFC 7628 | OAuth 2 tokens (JWT); production retrievers or custom callback handlers |

- **The mechanism name sent in `SaslHandshake` is the exact string above** (a broker's `sasl.enabled.mechanisms` is a comma-separated list of these).
- **`PLAIN`'s token is `authzid \0 authcid \0 passwd`**, all three NUL-separated and UTF-8. For SASL/PLAIN as Kafka uses it the authzid is empty, so the first `AuthBytes` is `\x00user\x00password`. [M13 §11 Annotated byte samples](../m13-implementation/README.md#11-annotated-byte-samples) has the verified bytes.
- **SCRAM's four messages are base64-free**: the RFC 5802 client-first/server-first/client-final/server-final strings travel raw in `AuthBytes`. The client must compute the salted password (`PBKDF2`) and the client proof; the server must have the stored key and server key, which Kafka **keeps in the metadata log** — so a KRaft controller cluster's security is a precondition for SCRAM's security.
- **`OAUTHBEARER` has a real token lifecycle**: `SessionLifetimeMs` from the response, and the `sasl.login.refresh.*` client settings.
- **Delegation tokens are a separate mechanism, not a SASL mechanism name.** "Delegation token authentication piggybacks on the current SASL/SCRAM authentication mechanism", using `tokenauth="true"` in the client's SCRAM configuration, with the token id as username and the HMAC as password. The APIs are `CreateDelegationToken` (38), `RenewDelegationToken` (39), `ExpireDelegationToken` (40), `DescribeDelegationToken` (41).
- **There is no multi-mechanism negotiation in the protocol.** `SaslHandshake` names exactly one mechanism and the broker accepts or refuses it. A client configured with several mechanisms tries them one per connection, and `Mechanisms[]` in the refusal tells it what it should have offered. (This is unlike `JoinGroup`'s `protocols` list, where a *list* is negotiated — a different mechanism for a different problem, in a different chapter.)

## 5. `client.id`, principals, and quotas
- **`clientId` is in every request header** and is "a logical grouping of clients with a meaningful name chosen by the client application". It is **not an identity**: "The identity of Kafka clients is the user principal which represents an authenticated user in a secure cluster."
- **The quota subject is the tuple `(user, clientId)`.** "The tuple (user, client-id) defines a secure logical group of clients that share both user principal and client-id." A client that sets no `clientId` gets an empty one, which is legal and appears in quota logs as `(user="", client-id="")`.
- **The Java producer defaults `clientId` to `producer-<n>` or `producer-<transactionalId>`** when unset — a client-library convention, not a protocol rule.
- **`clientId` is nullable on the wire but the broker normalises null to `""`** ([M2 §4 The header evolves too](../m2-framing/README.md#4-the-header-evolves-too--request-header-versions)).
- **`SaslAuthenticate` names the client's software too**, at `ApiVersions` v3+: `ClientSoftwareName` and `ClientSoftwareVersion`. These are what the broker's `sasl`/connection metrics and the `client_software_name` metric label use — and they are why `ApiVersions` v3+ exists.

## 6. What a minimal implementation must not skip
- **A PLAINTEXT listener needs none of this** — implement [M2 Framing](../m2-framing/README.md)–[M11 Administration](../m11-administration/README.md) first.
- **If you implement SASL, implement both handshake versions.** A test client that sends `SaslHandshake` v0 expects raw tokens; a modern one sends v1. `SaslHandshake` cannot be made flexible, so its parser is a special case.
- **Do not send `ApiVersions` before TLS.** The socket is not a Kafka stream yet.
- **Do not let a SASL handshake failure return a response and keep the socket** — the documented behaviour is response *then* close.
- **Bind the principal to the connection, not to the request.** Every request after authentication inherits it; there is no per-request credential in the protocol.

**Where this leaves you.** Every sub-problem of "move a record from a producer to a consumer through a replicated log" now has a solution. Next: assemble them into running code — see [M13 Implementation walkthrough](../m13-implementation/README.md).

---

## Sources
- [Apache Kafka, "Protocol" guide](https://kafka.apache.org/protocol.html) — owns the wire protocol: framing, headers, types and versioning.
- [Kafka message schemas (`clients/src/main/resources/common/message`)](https://github.com/apache/kafka/tree/trunk/clients/src/main/resources/common/message) — owns the per-API request and response layouts.
- [Apache Kafka, "Listener Configuration"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/security/listener-configuration.md) — owns security protocols.
- [Apache Kafka, "Authentication using SASL"](https://raw.githubusercontent.com/apache/kafka/trunk/docs/security/authentication-using-sasl.md) — owns the SASL mechanisms.

**Verification note:** Split from `system-design/deep-applications/archive/kafka.md`. Claims are sourced inline and in [M18 §2 References](../m18-appendix/README.md#2-references); the limits of certainty are in [M18 §3 Notes on certainty](../m18-appendix/README.md#3-notes-on-certainty).
