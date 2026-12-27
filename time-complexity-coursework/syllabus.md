# Syllabus Blueprint — Asymptotic Analysis & Time Complexity Foundations

> **Course Title:** Asymptotic Analysis & Time Complexity Foundations: From Mathematical Bounds to Algorithmic Proofs  
> **Target Audience:** Software Engineers, Computer Scientists, Systems Architects, and Self-Study Learners  
> **Reference Stack:** `NONE` *(Justification: This is a fundamental Computer Science theory coursework spanning mathematical growth rates, set-theoretic notations, recurrence relations, and algorithm complexity proofs. Claims are grounded directly in classical Computer Science literature and mathematical treatises rather than an SDK framework.)*  
> **Backends:** `NONE`  
> **Domain Spine:** Algorithmic Performance Engine & Execution Analyzer (tracing, bounding, and proving asymptotic growth rates for searching, sorting, matrix operations, recurrences, and number-theoretic algorithms).

---

## Course Overview & Module Table

| Module | Title | Core Focus | Status |
| :--- | :--- | :--- | :--- |
| **M01** | [Foundations of Asymptotic Analysis & Big-O Upper Bounds](./modules/m01-foundations-and-big-o/README.md) | Formal $O(g(n))$ upper bound definition, growth hierarchy, algebraic properties, nested loops & logarithmic steps | ✅ verified |
| **M02** | [Tight Bounds ($\Theta$), Lower Bounds ($\Omega$), and Strict Bounds ($o, \omega$)](./modules/m02-omega-theta-small-o/README.md) | Big-$\Omega$ lower bounds, Big-$\Theta$ tight envelope bounds, small-$o$ & small-$\omega$ limits, best vs worst-case analysis | ✅ verified |
| **M03** | [Recurrences, Master Theorem, and Structural Complexity Classes](./modules/m03-recurrences-and-complexity-classes/README.md) | Divide-and-conquer recurrences, Substitution, Recursion Trees, Master Theorem (3 cases), sub-logarithmic growth, P vs NP intro | ✅ verified |
| **M04** | [Algorithmic Case Analysis & Mathematical Proofs (Euclidean GCD & Beyond)](./modules/m04-algorithmic-proofs-and-euclidean-gcd/README.md) | Euclidean GCD (subtraction vs division), Lamé's Theorem & Fibonacci bound proof, log-log loops (`pow(i,c)`), space vs time trade-offs | ✅ verified |

---

## Repository Structure

```
time-complexity-coursework/
├── syllabus.md
├── modules/
│   ├── m01-foundations-and-big-o/
│   │   └── README.md
│   ├── m02-omega-theta-small-o/
│   │   └── README.md
│   ├── m03-recurrences-and-complexity-classes/
│   │   └── README.md
│   └── m04-algorithmic-proofs-and-euclidean-gcd/
│       └── README.md
└── discussions/
    └── README.md
```

---

## Cross-Cutting Threads

Every module in this coursework integrates three recurring analysis frameworks:

1. **Failure Modes Taxonomy:** A named catalog of asymptotic reasoning errors (e.g., Worst-Case vs Big-O Confusion, Constant-Factor Blindness, Lower-Bound Overshoot, Recurrence Misapplication, Asymptotic Dominance Reversal).
2. **Tradeoff Ledger:** Explicit recording of algorithmic decisions (e.g., Space Complexity vs Time Complexity, Worst-Case Guarantee vs Average-Case Speed, Exact Formula vs Asymptotic Approximation).
3. **Runtime Mechanics at a Glance:** The underlying mathematical definition or operation count executing for that module's complexity paradigm.

---

## Recurring Claim Ownership Map

To avoid redundant literature citations across modules, specific foundational topics and papers are owned by designated modules:

| Topic / Claim Domain | Owning Module | Key Source |
| :--- | :--- | :--- |
| Big-O notation, $f(n) \le c \cdot g(n)$ formalization & asymptotic growth hierarchy | **M01** | Knuth (1976) *Big Omicron and Big Omega and Big Theta* / Cormen et al. (2009) |
| Big-$\Omega$, Big-$\Theta$, small-$o$, and small-$\omega$ formal limit definitions & set intersections | **M02** | Bachmann (1894) *Die Analytische Zahlentheorie* / Cormen et al. (2009) *Introduction to Algorithms* |
| Divide-and-conquer recurrence trees & Master Theorem cases | **M03** | Bentley, Haken, & Saxe (1980) *A General Method for Solving Divide-and-Conquer Recurrences* |
| Euclidean GCD logarithmic proof & Lamé's Fibonacci bound theorem | **M04** | Lamé (1844) *Note sur la limite du nombre des divisions dans la recherche du plus grand commun diviseur* |

---

## Frozen Bibliography Format

All modules strictly follow this unified citation format:

- **Key Format:** `authorYearTopic` (e.g. `knuth1976bigO`, `cormen2009algorithms`, `bachmann1894analytische`, `bentley1980master`, `lame1844gcd`).
- **Section Order:**
  1. Primary Conceptual / Literature Sources
  2. `### Unsupported — this module's own synthesis (no located source)` (if applicable)
- **Entry Template:**
  `- [<title>](<url>) — \`<key>\` · accessed: 2026-12-27 · owns <specific claim owned>`

---

## Module Sketches

### M01 · Foundations of Asymptotic Analysis & Big-O Upper Bounds
- **Core Question:** How does Big-O notation mathematically define upper bounds on algorithmic growth rates, and how do algebraic rules simplify complexity analysis?
- **Content Bullets:** Formal definition of $f(n) = O(g(n))$ with constants $c > 0$ and threshold $n_0 > 0$; Asymptotic behavior as $n \to \infty$; Graphing $f(n)$ vs $c \cdot g(n)$; Growth rate hierarchy ($O(1) < O(\log \log n) < O(\log n) < O(\sqrt{n}) < O(n) < O(n \log n) < O(n^2) < O(2^n) < O(n!)$); Algebraic properties (constant multiplication, polynomials, summation max rule, logarithm base invariance); Code loop analysis (linear, nested, quadratic, logarithmic step loops).
- **Domain Spine Application:** Performance Engine Execution Profiler & Operation Count Analyzer.
- **Design Exercise:** Deriving formal Big-O bounds and finding explicit $(c, n_0)$ constant pairs for non-trivial iterative code blocks.

### M02 · Tight Bounds ($\Theta$), Lower Bounds ($\Omega$), and Strict Bounds ($o, \omega$)
- **Core Question:** How do $\Omega$, $\Theta$, small-$o$, and small-$\omega$ complete asymptotic classification, and how do we distinguish worst-case scenarios from upper bounds?
- **Content Bullets:** Formal definition of Big-$\Omega$ lower bounds ($f(n) \ge c \cdot g(n)$ for $n \ge n_0$); Formal definition of Big-$\Theta$ tight bounds ($c_1 g(n) \le f(n) \le c_2 g(n)$); Small-$o$ strict upper bound ($\lim_{n\to\infty} f(n)/g(n) = 0$); Small-$\omega$ strict lower bound ($\lim_{n\to\infty} f(n)/g(n) = \infty$); Set-theoretic interpretation ($\Theta(g(n)) = O(g(n)) \cap \Omega(g(n))$); Sorting algorithm case analysis (Insertion Sort: Best case $\Omega(n)$, Worst case $O(n^2)$, Tight worst case $\Theta(n^2)$); Visual comparative bound graphs.
- **Domain Spine Application:** Sorting & Searching Algorithm Bound Classifier.
- **Design Exercise:** Proving set inclusion and constructing tight-bound ($\Theta$) vs loose-bound ($O$) proofs for custom data structure operations.

### M03 · Recurrences, Master Theorem, and Structural Complexity Classes
- **Core Question:** How do we model, visualize, and solve recursive algorithm time complexities, and how are problems categorized into structural complexity classes?
- **Content Bullets:** Recurrence relation formulation $T(n) = a T(n/b) + f(n)$; Substitution method (mathematical induction); Recursion Tree method (work per level, tree depth, total leaf work); Master Theorem (Case 1: leaf dominated, Case 2: balanced work, Case 3: root dominated, regularity condition); Sub-logarithmic recurrences ($T(n) = T(\sqrt{n}) + O(1) \implies O(\log \log n)$); Introduction to structural complexity classes ($P$, $NP$, $NP\text{-Complete}$, $EXP$).
- **Domain Spine Application:** Recursive Divide-and-Conquer Engine & Scheduler.
- **Design Exercise:** Analyzing a multi-branch recursive matrix partition algorithm using Recursion Trees and the Master Theorem.

### M04 · Algorithmic Case Analysis & Mathematical Proofs (Euclidean GCD & Beyond)
- **Core Question:** How do formal mathematical proofs establish exact asymptotic runtime bounds for arithmetic algorithms like Euclidean GCD?
- **Content Bullets:** Euclidean Algorithm for Greatest Common Divisor (GCD); Subtraction-based GCD ($O(a+b)$ worst case); Division-based GCD ($O(\log(\min(a,b)))$ worst case); Mathematical proof of Euclidean Division GCD using Fibonacci sequence ($b_k \ge F_{k+1}$, Lamé's Theorem); Advanced nested loop analysis (log-log iterations `for (int i=2; i<=n; i=pow(i,c))` and `i = sqrt(i)`); Space complexity vs Time complexity trade-offs (auxiliary space, call stack depth, in-place vs out-of-place).
- **Domain Spine Application:** Cryptographic & Arithmetic Algorithm Verifier.
- **Design Exercise:** Authoring a rigorous step-by-step inductive proof for the time and space complexity of a Fibonacci-bounded reduction algorithm.
