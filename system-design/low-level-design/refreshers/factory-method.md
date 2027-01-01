# Factory Method — the forget-proof refresher

🔙 [Back to Refreshers](./README.md) · [Dense catalog](../tool-catalog.md) · [Module](../curriculum/03-design-patterns/01-creational/README.md)

> **The hook**: **Same recipe everywhere — only the dish is each branch's choice.** A class runs a fixed set of steps, but shouts *"you decide what to create!"* at exactly one step, and the subclass decides.

---

## The 4 bullets

1. **The problem it solves: you know *when* to make a thing, but not *which* thing.**
   A method knows it needs a `Payment` object, but whether that's `UpiPayment` or `CardPayment` depends on the situation. Hardcoding `new UpiPayment()` inside means every new payment type forces you to *edit the method*. The workflow shouldn't change just because the product changed.

2. **The trick: move "which one to make" into a method the subclass overrides.**
   The base class keeps the fixed steps and calls a `createPayment()` method — without caring which concrete type comes back. A subclass overrides *just that one method* to return its own product. One step varies; everything else is inherited.

3. **The analogy: a restaurant franchise.**
   Every outlet follows the same workflow — *take order → cook → serve*. But "cook" is overridden per outlet: the Mumbai branch makes vada pav, the Delhi branch makes chole bhature. The **workflow is the same**; the **dish is the branch's call**. "Cook" is the factory method.

4. **The tell (when to reach for it).**
   You have a template of steps, and exactly **one** step is a `new X()` that should vary by subclass. If you find yourself writing `if (type == A) new A() else if (type == B) new B()` *inside the base class*, that's the smell this pattern removes — hoist it into an overridable method.

---

## The jargon, decoded

| Jargon | Plain meaning |
|---|---|
| **Creator** (base class) | the fixed recipe / workflow |
| **Product** | the thing being made (`Payment`, `Document`, `Vehicle`) |
| **Concrete Creator** (subclass) | the branch that decides the dish |
| **Factory Method** | the *one* overridable method that returns the product (`createPayment()`) |
| **"`new` moved out"** | the one step that varies, isolated from the fixed steps |

---

**Memory hook:** *"A franchise — same workflow, different dish. The base class runs the steps; the subclass overrides just `createX()`."*

*Full survey (variants, when a factory is over-engineering) → the [creational patterns module](../curriculum/03-design-patterns/01-creational/README.md).*
