# LLD Problem Solutions & Tool Retrieval

🔙 [Back to LLD master](../README.md)

> **What this is**: LLD problems solved as a **tree of thought**, where each fork *retrieves a tool from the [LLD tool catalog](../tool-catalog.md)*. The tree surfaces the sub-problem; the catalog supplies the part; the final class diagram is the tools **composed**.

> **Home for**: one walkthrough per LLD problem (parking lot, chat server, cache, rate limiter, …).

---

## The method — tree → retrieve → compose

1. **Seed** — observe the concrete thing and name its verbs (`park`/`unpark`; `connect`/`send`/`disconnect`).
2. **Thought** — each observation surfaces a sub-problem; ask the *load-bearing* clarifying question.
3. **Fork** — the answer chooses a branch.
4. **🧰 Retrieve** — the branch lands on a specific tool in [`tool-catalog.md`](../tool-catalog.md), tagged with its level `[L#]`.
5. **Compose** — the final class diagram is the retrieved tools wired together.

The whole trick: you never *recite* "use Strategy here" — you **arrive** at Strategy because the spot-finding rule turned out to be swappable, and the catalog tells you Strategy is the named tool for *"a family of swappable algorithms behind one interface."*

---

## Index

| Problem | File | Seed observation |
|---|---|---|
| Parking Lot | [`parking-lot.md`](parking-lot.md) | "A spot is a finite, stateful resource that cycles free → occupied → free." |
| WebSocket chat server | [`websocket.md`](websocket.md) | "A registry of live connections + a routing decision." |
