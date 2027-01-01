# Think-aloud walkthroughs

From-scratch **retrieval trails** for LLD problems: how a designer, starting from nothing but
the bare requirement, retrieves each concept — OOP, SOLID, GoF, concurrency, thread-safety —
and how each retrieval builds the solution one step further.

The point of the folder is the *metacognition of design*, not the finished class list. For
every surface a file answers three questions, in the **order the designer actually hits them**
(never alphabetical):

- **the cue** — what concrete aspect of the half-built solution rang the bell
- **why retrieval was possible** — why that cue maps to *this* concept and not a look-alike
- **how it advanced the build** — what piece it produced, and how that piece triggered the next retrieval

## Problems

| # | Problem | Primary language | Status |
| :--- | :--- | :--- | :--- |
| 01 | [Rate Limiter](01-rate-limiter.md) | Python | ✅ written |

## Format

- concise bullets only, no prose paragraphs
- one section per surface, in retrieval order
- a one-line dependency-chain summary at the end
- every code/class reference in the primary language, grounded in the repo's own worked example

Each problem's trail links back to its problem statement and worked examples under
`00-oop-foundations/problems/`, `00-oop-foundations/{python,java,golang,cpp}/examples/`, and the module READMEs it draws
its vocabulary from (`00-oop-foundations/`, `01-solid-principles/`, `03-design-patterns/`, `04-concurrency/`).
