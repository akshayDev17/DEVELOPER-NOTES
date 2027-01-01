# WebSocket — the forget-proof refresher

🔙 [Back to Refreshers](./README.md) · [Dense catalog](../curriculum/08-problem-solutions/tool-catalog.md) · [Module](../curriculum/00-networking-foundations/02-communication-paradigms/README.md)

> **The hook**: **HTTP is letters; WebSocket is a phone call.** You dial once, then both sides talk whenever they want, over one open line.

---

## The 4 bullets

1. **It's a phone call, not letters.**
   HTTP = you mail a letter, get a reply, mail another — every exchange is a fresh envelope (request → response), and *only you* can start each one. WebSocket = you **dial once**, the line stays open, and **both people talk whenever they want, in both directions**. That's the whole difference — and it's why the server must *hold a line open per person* (costly, but instant).

2. **The handshake is "the dial + a secret handshake" — the only HTTP part.**
   The call starts as one HTTP request: the client sends `Upgrade: websocket` + a **random string, `Sec-WebSocket-Key`**. The server proves it actually speaks WebSocket by hashing that key with a fixed magic string and replying **`Sec-WebSocket-Accept`** + status **`101 Switching Protocols`**.
   - `Sec-WebSocket-Key` = "here's a random password I just made up."
   - `Sec-WebSocket-Accept` = "here's the correct hash of your password — proof I'm a real WebSocket server, not some confused HTTP box."
   - `101` = "okay, understood — **from now on we speak a different language.**"

3. **After the handshake, it's frames, not HTTP.**
   Once the server says `101`, the connection stops being HTTP and carries **frames** — small chunks, each with a tiny **type tag (opcode)**:
   - `0x1` = **text** (a chat message)
   - `0x2` = **binary** (an image/file)
   - `0x8` = **close** ("hanging up")
   - `0x9` = **ping** ("you still there?")
   - `0xA` = **pong** ("yes, still here")

   Don't fear `0x1` — the `0x` is just *hex notation*, so `0x1` literally means "1" and `0xA` means "10". These are just **labels**, like a parcel marked "letter / box / goodbye". HTTP wore heavy envelopes (headers, addresses) on every message; frames are bare labels — lighter, made for non-stop two-way talk.

4. **The catch: it's a *live line*, so YOU maintain it.**
   - **Held connection per client** → the server keeps a socket open for everyone (the cost).
   - **No "slow down" signal** → the browser can't backpressure; a slow client's queue grows forever unless *you* cap it.
   - **No replay on disconnect** → if the line drops, the protocol replays *nothing* (no ack/resume in RFC 6455); resuming is your own code.
   - **Reconnect storm** → after a crash *everyone* redials at once; add random backoff.
   - **Anyone can dial** → any website can open a socket as the logged-in user; so **check the `Origin` header**.

---

## The jargon, decoded

| Jargon | Plain meaning |
|---|---|
| **`Sec-WebSocket-Key`** | client's random password for the handshake |
| **`101 Switching Protocols`** | "okay, understood — changing language from HTTP to frames now" |
| **"not HTTP"** | only the *handshake* is HTTP; after `101` the bytes are frames, no more HTTP envelopes |
| **frames `0x1` / `0x2`** | chunks with a label: `0x1`=text, `0x2`=binary (and `0x8`=close, `0x9`=ping, `0xA`=pong); `0x` is hex, so `0x1` = "1" |

---

**Memory hook:** *"HTTP is letters; WebSocket is a phone call — dial once (`Upgrade` + `Sec-WebSocket-Key` → `101`), then talk in labeled frames (`0x1` text, `0x2` binary), and **you** handle hang-ups, storms, and strangers."*

*For the full survey (handshake fields, frame anatomy, SSE vs WebSocket vs polling, the reconnect-storm math), see the [module](../curriculum/00-networking-foundations/02-communication-paradigms/README.md#4-websockets).*
