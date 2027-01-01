# Abstract Factory — the forget-proof refresher

🔙 [Back to Refreshers](./README.md) · [Dense catalog](../tool-catalog.md) · [Module](../curriculum/03-design-patterns/01-creational/README.md)

> **The hook**: **One factory = one whole matching set — switch the factory, and a mismatched piece becomes impossible.**

---

## The 4 bullets

1. **The problem it solves: a *family* of things that must always go together.**
   A UI needs `Button` + `Checkbox` + `Scrollbar` — and a Windows button must never sit next to a Mac checkbox. If you `new` each piece one-by-one, nothing stops you from mixing them. Same with a room: a Victorian chair + a Modern table looks wrong.

2. **The trick: one interface, one creation method *per piece*.**
   Define a `WidgetFactory` interface with `createButton()`, `createCheckbox()`, `createScrollbar()`. A `WindowsFactory` and a `MacFactory` each implement it, producing their own consistent set. You plug in **one** factory, and every piece matches *by construction* — you can't assemble a wrong mix because the factory only hands out its own family.

3. **The analogy: a furniture theme.**
   The "Victorian factory" makes Victorian chair + table + sofa; the "Modern factory" makes Modern chair + table + sofa. Order from **one** factory and the whole room matches. To redecorate, you **swap the factory** — not the individual pieces.

4. **The tell (when to reach for it).**
   You have several product *kinds* that must stay in lockstep, and you want to swap the **entire family** in one move (UI theme, DB family, transport family). If you only have **one** product kind, you don't need this — that's [Factory Method](./factory-method.md).

---

## The jargon, decoded

| Jargon | Plain meaning |
|---|---|
| **Abstract Factory** | the interface with one method per product kind (`createButton()`, `createCheckbox()`, …) |
| **Concrete Factory** | one theme's full set (`WindowsFactory`, `MacFactory`) |
| **Product family** | the related pieces that must match (button + checkbox + scrollbar) |
| **Why "abstract"** | you program against the *interface*, never a concrete factory — so swapping themes touches no other code |

---

**Memory hook:** *"A furniture theme — one factory, one matching room. Swap the factory, redecorate the whole room at once."*

### How to tell the two creational twins apart

| | Factory Method | Abstract Factory |
|---|---|---|
| Creates | **one** product | a **family** of related products |
| Who decides | the **subclass** (one overridden method) | the **factory you plug in** (the whole set) |
| Mnemonic | "Method = one method, one thing" | "Factory = one factory, a whole family" |

*Full survey → the [creational patterns module](../curriculum/03-design-patterns/01-creational/README.md).*
