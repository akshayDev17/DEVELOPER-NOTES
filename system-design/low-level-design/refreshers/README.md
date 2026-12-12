# LLD Refreshers — the forget-proof, plain-English layer

🔙 [Back to Low-Level Design master](../README.md)

> **What this is**: one short, analogy-driven refresher per LLD tool/pattern — written so that **if you forget the jargon, the analogy brings the whole thing back**. The dense version of the same tool lives in [`tool-catalog.md`](../tool-catalog.md).

> **The one rule**: every refresher starts from **ONE analogy or ONE plain sentence** (the *hook*), expands it into **four bullets**, then decodes the jargon. No unexplained jargon. If a bullet can't be said through the hook's analogy, the hook is wrong.

---

## The fixed anatomy

Every `refreshers/<tool>.md` follows this, in order:

1. `# <Tool> — the forget-proof refresher` + `🔙` back-links to `./README.md`, the dense catalog, and the owning module README.
2. **The hook** — one sentence that *is* the whole tool, in plain words.
3. **The 4 bullets** — each a named claim, explained through the hook's analogy, zero unexplained jargon.
4. **The jargon, decoded** — a `| jargon | plain meaning |` table.
5. A one-line pointer back to the dense catalog (for when you need the full detail).

---

## Index

| Tool | Hook | File |
|---|---|---|
| Factory Method | "Same recipe everywhere; only the dish is each branch's choice." | [`factory-method.md`](factory-method.md) |
| Abstract Factory | "One factory = one whole matching set; switch the factory, and a mismatched piece is impossible." | [`abstract-factory.md`](abstract-factory.md) |
| *(more to come)* | | |

---

## Why this exists

The [`tool-catalog.md`](../tool-catalog.md) is complete but *dense* — it assumes you already hold the concept. A refresher is the opposite: it assumes you've **forgotten everything**, and its job is to re-load the concept through one image so the dense version makes sense again.

Each refresher is a **memory anchor**, not a study note. Readable end-to-end in under a minute; the hook is the only thing you need to remember long-term.
