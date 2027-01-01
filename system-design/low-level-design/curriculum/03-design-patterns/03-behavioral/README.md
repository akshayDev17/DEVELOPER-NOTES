# Phase 3 · GoF Behavioral Patterns (module 3 of 3)

> **Module question:** When behaviour varies (by case, by moment, by request), which object should own that decision, so the class that triggers it never has to be edited?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot (`ExitGate`, `Ticket`, pricing, events). The ATM cash dispenser is used where a pattern fits it better (Chain of Responsibility).
> **Language:** Java ([java/](java/)), Python ([python/](python/), 3.12+) and Go ([golang/](golang/)). C++ appears only in collapsible notes, where it genuinely differs.

This is the third and last module of **Phase 3** of the [LLD coursework](../../../README.md#phase-3-gang-of-four-gof-design-patterns), after [creational](../01-creational/README.md) and [structural](../02-structural/README.md) patterns. It leans on two earlier modules and links to them instead of re-explaining:

* [OOP](../../00-oop-foundations/README.md): composition ([over inheritance](../../02-composition-over-inheritance/README.md)), polymorphism ([§4](../../00-oop-foundations/README.md#4-polymorphism)), abstract classes ([§6](../../00-oop-foundations/README.md#6-abstract-classes)), interface vs abstract class ([§7](../../00-oop-foundations/README.md#7-interface-vs-abstract-class))
* [SOLID](../../01-solid-principles/README.md): Open/Closed ([§2](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)) is the principle that most of these patterns package

**Runnable code** lives in [java/](java/), [python/](python/) and [golang/](golang/): one folder per pattern in each, with a `Before`, an `After` and self-checks.

| Section | Demonstrated in |
| :--- | :--- |
| Strategy | [java/01_strategy](java/01_strategy/Main.java) · [python/01_strategy](python/01_strategy/main.py) · [golang/01_strategy](golang/01_strategy/main.go) |
| Observer | [java/02_observer](java/02_observer/Main.java) · [python/02_observer](python/02_observer/main.py) · [golang/02_observer](golang/02_observer/main.go) |
| State | [java/03_state](java/03_state/Main.java) · [python/03_state](python/03_state/main.py) · [golang/03_state](golang/03_state/main.go) |
| Command | [java/04_command](java/04_command/Main.java) · [python/04_command](python/04_command/main.py) · [golang/04_command](golang/04_command/main.go) |
| Chain of Responsibility | [java/05_chain_of_responsibility](java/05_chain_of_responsibility/Main.java) · [python/05_chain_of_responsibility](python/05_chain_of_responsibility/main.py) · [golang/05_chain_of_responsibility](golang/05_chain_of_responsibility/main.go) |
| Template Method | [java/06_template_method](java/06_template_method/Main.java) · [python/06_template_method](python/06_template_method/main.py) · [golang/06_template_method](golang/06_template_method/main.go) |

Run any Java example from its folder: `javac -Xlint:all -d out Main.java && java -cp out Main`

Run any Python example from its folder: `python3 main.py` (Python 3.12+)

Run any Go example from its folder: `go run main.go`

---

## Contents

1. [Opening scene](#opening-scene--the-exit-gate-that-would-not-open)
2. [The six at a glance](#the-six-at-a-glance)
3. [Strategy](#1-strategy)
4. [Observer](#2-observer)
5. [State](#3-state)
6. [Command](#4-command)
7. [Chain of Responsibility](#5-chain-of-responsibility)
8. [Template Method](#6-template-method)
9. [Look-alikes: which one is it?](#look-alikes-which-one-is-it)
10. [Which behavioral pattern do I need?](#which-behavioral-pattern-do-i-need)
11. [Not covered here](#not-covered-here)
12. [Worked example: the parking lot spine](#worked-example-the-parking-lot-spine)
13. [Design exercise](#design-exercise)
14. [Sources](#sources)

---

## Opening scene — the exit gate that would not open

`ParkingLot.exit()` is the busiest method in the lot. Over a year it collects:

* a fee rule (`if (weekend) ... else ...`)
* a status check on the ticket
* inline calls to the SMS vendor, the display board and analytics

On a Friday the SMS vendor times out. `exit()` throws **after** the card was charged and **before** the gate opens. Cars queue behind the barrier.

The fix means editing the one method every exit passes through. So did last month's pricing change, and so will the next one.

> **Failure mode (the module in one line):** hard-wiring *which behaviour runs, in what order, and who gets told* into the one class that has to stay stable.

---

## The six at a glance

| | Pattern | One line | Non-obvious trigger | Leans on | Run |
| :-: | :--- | :--- | :--- | :--- | :--- |
| 1 | **Strategy** | Swap *how* something is computed | A test for the **caller** has to list every variant | Interface + composition ([composition over inheritance](../../02-composition-over-inheritance/README.md)) | [01](java/01_strategy/Main.java) |
| 2 | **Observer** | Tell many, know none | Every "and also do X when this happens" edits the same method | Callback interface | [02](java/02_observer/Main.java) |
| 3 | **State** | Same object, behaviour depends on its phase | The same `status` is switched on in 3+ methods, each with `default: throw` | Composition + polymorphism ([OOP problem 5](../../00-oop-foundations/problems/05_parking_spot_lifecycle.md)) | [03](java/03_state/Main.java) |
| 4 | **Command** | Make a request an object | Anyone says *undo, redo, later, retry* or *what was done?* | Object per request | [04](java/04_command/Main.java) |
| 5 | **Chain of Responsibility** | Pass a request along until someone handles it | `if (!a(r)) return; if (!b(r)) return; ...` and the set or order varies per caller | Linked handlers | [05](java/05_chain_of_responsibility/Main.java) |
| 6 | **Template Method** | Base owns the order, subclasses fill the steps | Two classes share a step sequence and differ in one or two lines | Abstract class ([OOP §6](../../00-oop-foundations/README.md#6-abstract-classes)) | [06](java/06_template_method/Main.java) |

**Strategy, State and Command are all "a reference to an interface, with the real work in an implementation"** (Chain adds a `next` reference). They look alike on a class diagram, so the question is **who changes what, and when**: see [Look-alikes](#look-alikes-which-one-is-it).

---

## 1. Strategy

**Intent.** Put each interchangeable algorithm behind one interface. The caller holds the interface and is told which one to use.

**Vocabulary.** The **strategy** is the interface each algorithm implements (`PricingStrategy`); a **concrete strategy** is one algorithm (`HourlyPricing`, `FlatPricing`, `DayBasedPricing`, `FirstHourFreePricing`); the **context** is the caller that holds the strategy and is told which one to use (`ExitGate`). *"Pricing", "session" and "exit gate" are domain vocabulary, not GoF terms.*

**Trigger (non-obvious).**
* an `if`/`switch` on a *kind* that picks **how to compute**, and stakeholders keep asking for "one more rule"
* you notice the caller's tests enumerate every variant, so the caller changes whenever a variant does
* the requirement itself is phrased as alternatives: "weekday hourly, weekend flat"

**Naive design.** `ExitGate.fee(rule, session)` with a `switch (rule)` ([Before](java/01_strategy/Main.java))
* a new rule edits the gate, and the gate (every exit passes through it) is re-tested
* an unknown rule falls into `default: return -1` and nothing complains

**Fix.**

```java
interface PricingStrategy { long priceCents(ParkingSession s); }
record HourlyPricing(long centsPerHour) implements PricingStrategy { ... }
record FirstHourFreePricing(long centsPerHour) implements PricingStrategy { ... }   // v2: a NEW class
class ExitGate { ExitGate(PricingStrategy p) { this.pricing = Objects.requireNonNull(p); } ... }  // not edited
```

```mermaid
classDiagram
    direction LR
    class ExitGate
    class PricingStrategy {
        <<interface>>
        +priceCents(session) long
    }
    ExitGate --> PricingStrategy : holds
    PricingStrategy <|.. HourlyPricing
    PricingStrategy <|.. FlatPricing
    PricingStrategy <|.. FirstHourFreePricing
    PricingStrategy <|.. DayBasedPricing
    DayBasedPricing --> PricingStrategy : picks weekday or weekend
```

From [the run](java/01_strategy/Main.java):
* `FirstHourFreePricing` arrives as a new class; `ExitGate` is not edited, only the wiring line changes
* 60 min bills 1 hour, 61 min bills 2; the weekend rule is flat however long
* a lambda (`s -> s.type() == EV ? 0 : 300`) is accepted wherever a `PricingStrategy` is
* the same shape serves a second family, slot allocation ([SOLID's Python version](../../01-solid-principles/parking_lot/services/parking_strategy.py))

<details>
<summary><b>Lambdas and functions:</b> when a pattern is just a function (Strategy, listener, simple Command)</summary>

* A one-method interface *is* a function type, so **Strategy, an Observer listener and a fire-and-forget Command collapse to a lambda**
  * Java 8+: `PricingStrategy evNight = s -> ...`; `LotListener` lambdas ([02](java/02_observer/Main.java)); `Command.of(name, doIt, undoIt)` ([04](java/04_command/Main.java))
  * Python: pass a callable. `hourly = lambda m: (m + 59) // 60 * 200`; `hourly(90)` gave 400 (ran)
  * Go: a func type. `type Strategy func(minutes int) int` gave 400 for 90 (ran)
  * C++: `std::function<int(int)>` gave 400 for 90 (ran)
* Keep a named class when it has state, several methods, or a name worth reading in a stack trace
* The pattern is still a **design vocabulary** even when no class exists: "this parameter is the pricing strategy"
* Scratch programs for the three non-Java lines were run once on this machine and are not shipped

</details>

### Rules people get wrong

* **Two rates are data, not two strategies**
  * `new HourlyPricing(200)` and `new HourlyPricing(300)` are one class; a subclass per number is the over-built version
* **The `if` moves, it does not vanish**
  * weekday-vs-weekend lives in `DayBasedPricing`, a strategy built from strategies
  * keep it in one place ([SOLID §2](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp): "closed" is relative)
* **Pass a parameter object, not the context**
  * `ParkingSession` carries type, stay and day; adding a field edits no existing rule
  * a strategy that reaches back into `ExitGate` couples them and cannot be tested alone
* **Keep strategies stateless**, or create one per use
  * a shared instance with per-request fields is shared between every ticket (general guidance, not demonstrated)
* **Fail at wiring time**: `requireNonNull` in the constructor (checked in the run), not on the first exit
* **Do not create the interface for the first variant**; wait for the second ([SOLID §2](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp))
* **If the held object must replace itself as the object lives, you want State**, not Strategy

> **Tradeoff (the ledger entry):** Strategy costs an interface, a class per variant, and a wiring decision somewhere; accepted at points that have already varied, because a new variant then edits and re-tests nothing that exists.

---

## 2. Observer

**Intent.** A subject publishes events; any number of listeners react. The subject knows only the listener *interface*.

**Vocabulary.**
- **subject** (publisher) — owns the state; the one that *changes*, so it publishes.
  - here: `ParkingLot`
- **observer** (listener) — the one that *needs to know*; reacts through an interface, never a concrete class.
  - here: `LotListener`
- **event** — the message passed on each change.
  - here: `LotEvent` (`Parked` / `Exited` / `LotFull`)
- **subscribe / unsubscribe** — the registration calls.
  - `Subscription` is the handle that unregisters
- *"Parking lot", "parked" and "lot full" are domain vocabulary, not GoF terms.*

**Trigger (non-obvious).**
* every "and also do X when this happens" lands as another line in the same method
* a reaction's **failure** can break the operation that caused it (the opening scene)
* the sender should not know how many reactions exist, or that analytics exists at all

**Naive design.** `ParkingLot.park()` calls `sms.send(...)` and the analytics code inline ([Before](java/02_observer/Main.java))
* with the SMS vendor down, `park()` throws although **the car is parked**; analytics never ran

**Fix.** A subject with `subscribe`/`publish`; each reaction is a listener.

analytucs, smsAlert, DisplayBoard - all are listeners to whatever notification is pushed(sent) by the ParkingLot.

```mermaid
flowchart LR
    Lot["ParkingLot"] -- "publish(event)" --> Subject
    Subject --> Display["DisplayBoard"]
    Subject --> Sms["SmsAlert"]
    Subject --> Analytics["Analytics"]
```

The first version everyone writes (a plain `ArrayList` and a loop) has hazards. **Each one below was reproduced** in [the run](java/02_observer/Main.java).

| # | Hazard | What happens | Fix | Demonstrated in |
| :-: | :--- | :--- | :--- | :--- |
| 1 | A listener unsubscribes during delivery (`ArrayList`) | 3 listeners: `ConcurrentModificationException`. **2 listeners (the unsubscriber is second to last): the last one is silently skipped, no exception** | Iterate a snapshot (`CopyOnWriteArrayList`) | [python](python/02_observer/main.py) |
| 2 | One listener throws | The rest never run; the publisher sees the failure | `try/catch` per listener, report it | [python](python/02_observer/main.py) |
| 3 | Nobody unsubscribes | A closed screen stays reachable: a `WeakReference` to it is **not** cleared | `Subscription.close()`; `try`-with-resources for scoped listeners | [python](python/02_observer/main.py) |
| 4 | A listener publishes inside its callback | Listener B sees `LotFull` **before** the `Parked` that caused it (because within the publish call of event `Parked` a nested call for publishing the event `LotFull` was made and thus got answered first in the function-return-trail) | Queue nested events, drain in order (single-threaded `OrderedSubject`, all nested publish events housed in a DEque in their incoming order hence drained out in the same order) | [python](python/02_observer/main.py) |
| 5 | Concurrent `subscribe` on an `ArrayList` | 8000 subscribes left **2908 to 4198** in ten runs, with no exception (observed, not asserted) | `CopyOnWriteArrayList`: all 8000 kept (asserted) | [go](golang/02_observer/main.go) · Python's GIL hides it |
| 6 | The same listener subscribed twice | Called twice; one `close()` removes only one | Decide: dedupe, or document | [go](golang/02_observer/main.go) · also Java & Python (language-independent) |

### Rules people get wrong

* **The contract is part of the pattern.** Decide and document all of these
  * order of delivery (subscribe order is a convenience, not a promise)
  * which thread calls the listener (the publisher's, here)
  * whether a failure is isolated (here: yes, and reported)
  * whether a listener added during delivery sees the current event (here: no; it sees the next)
* **Delivery on the publisher's thread means a slow listener slows the gate**
  * the usual answer is an executor per listener or a queue; *not demonstrated here*
* **Calling listeners while holding the subject's lock can deadlock**
  * the listener is foreign code; it may take another lock or call back in
  * *not demonstrated here*; the lock and deadlock mechanics are in [thread fundamentals](../../04-concurrency/01-thread-fundamentals/README.md) and [synchronization primitives](../../04-concurrency/02-synchronization-primitives/README.md)
  * the copy-on-write list used above is introduced in [concurrent data structures](../../04-concurrency/04-concurrent-data-structures/README.md)
* **Push or pull?** The event can carry the data (push, used here) or the listener can query the subject (pull); push avoids a race between "notified" and "read"
* **`java.util.Observable` is not the model to copy**
  * compiling a class that extends it on JDK 17 with `-Xlint:all` prints `Observable in java.util has been deprecated` (checked)
  * it is also a class, not an interface, so it spends your one `extends` ([OOP §7](../../00-oop-foundations/README.md#7-interface-vs-abstract-class))
* **Observer is not Pub/Sub**: see [Look-alikes](#look-alikes-which-one-is-it)

> **Tradeoff (the ledger entry):** Observer costs visible control flow (you cannot see from `publish` who runs) and makes order, threading and unsubscribing your responsibility; accepted when the sender must not know its reactions, because they can then change independently and their failure can be contained.

---

## 3. State

**Intent.** The same object behaves differently depending on where it is in its lifecycle, and **the object itself moves between phases**. Each phase becomes a class.

**Vocabulary.** The **context** is the object whose behaviour changes (`TicketWithStates`); the **state** is the interface each phase implements (`TicketState`); a **concrete state** is one phase (`IssuedState`, `PaidState`, `LostState`, `ExitedState`); a **transition** moves the context from one state to the next. *"Ticket" and the status names are domain vocabulary, not GoF terms.*

**Trigger (non-obvious).**
* the same `status` field is `switch`ed on in **three or more** methods, and most branches are `default: throw`
* picture the **state × operation table**: 4 statuses × 3 operations is 12 cells smeared across 3 methods
* bug reports of the form "it let me do X while it was in Y"

**Naive design.** `enum Status` plus `switch` in `pay`, `exit`, `reportLost` ([A in the example](java/03_state/Main.java))
* correct, and for 2 or 3 statuses it is the right answer
* `default: throw` swallows a **new** status silently into "not allowed" in every method

**Fix.** One class per state; the context forwards each call and stores the returned state. The ticket lifecycle:

```mermaid
stateDiagram-v2
    [*] --> ISSUED
    ISSUED --> PAID : pay
    ISSUED --> LOST : reportLost
    LOST --> PAID : pay (penalty fee)
    PAID --> EXITED : exit
    EXITED --> [*]
```

```java
interface TicketState {
    default TicketState pay(long cents)  { throw new IllegalTransition("pay", status()); }  // illegal unless overridden
    default TicketState exit()           { throw new IllegalTransition("exit", status()); }
    Status status();
}
final class PaidState implements TicketState {
    public TicketState exit() { return ExitedState.INSTANCE; }       // the one thing PAID allows
    public Status status() { return Status.PAID; }
}
// context:  public void exit() { state = state.exit(); }
```

**Three designs, one scenario.** [The example](java/03_state/Main.java) runs the same happy path and lost-ticket path against all three.

| | A: enum + `switch` | B: State classes | C: transition table |
| :--- | :--- | :--- | :--- |
| Add a state | Edit every operation | Add a class; edit the states that lead to it | Add a row |
| Add an operation | Add one method | Edit interface, context and the states that allow it | Add an event |
| State-specific behaviour | A branch per state | Natural: it is the class | **`if (status == LOST)` creeps back in** |
| Illegal operations | `default:` hides new states | Interface default throws | A missing entry throws |
| Best when | 2-3 statuses | Behaviour differs per state, many states | States differ only in which transitions are allowed |

* **State favours adding states; the `switch` favours adding operations.** Pick by which one will grow
* The tie-breaker in the example: in `LOST`, `pay` needs the 2000 penalty; in `ISSUED` any positive amount works. That is *behaviour*, and C has to encode it as an `if` outside the table
* On JDK 17 (checked), a `switch` **expression** over an enum with no `default` refuses to compile when a constant is added (`error: the switch expression does not cover all possible input values`); an old-style `switch` statement compiles silently, even with `-Xlint:all`. **This narrows A's weakness**, it does not remove A's per-method scatter

### Rules people get wrong

* **No public `setState`**
  * only operations move the object; a client that can set the state turns this into a Strategy with extra steps
* **Unlisted operations throw, not no-op** (a silent no-op hides the bug; the interface default throws)
* **Stateless states are shared constants**; a state that carries data (who reserved, since when) is created per transition, as in [OOP example 5](../../00-oop-foundations/java/examples/05_parking_spot_lifecycle/Main.java)
* **Who names the successor?**
  * B: each state returns the next one (states know each other: `Issued` names `Paid`)
  * C: the table, in one place; centralised, so easier to audit
  * choose by how often the transitions change
* **Time-driven transitions** (a reservation expires) need an injected clock, as in OOP example 5
* **A transition is check-then-act**: two threads calling `pay()` can both pass the check. *Not demonstrated*; see [thread fundamentals](../../04-concurrency/01-thread-fundamentals/README.md)
* **Do not use State for two statuses and one operation**: that is a `boolean`

> **Tradeoff (the ledger entry):** State costs a class per state and spreads the transitions across them; accepted when behaviour differs per state in several operations, because each state can then be read, changed and tested on its own.

---

## 4. Command

**Intent.** Turn a request ("block A1", "set rate to 300") into an object. Once it is an object it can be **stored, queued, logged, retried and undone**.

**Vocabulary.** The **command** is the interface (`Command`, with `execute`/`undo`); a **concrete command** wraps one request plus its receiver (`SetRate`, `RaiseRate`, `BlockSpot`); the **receiver** is the object that does the work (`Lot`); the **invoker** triggers and records commands (`History`, `CommandQueue`); a **macro command** composes several into one (`MacroCommand`). *"Set rate", "block spot" and "lot" are domain vocabulary, not GoF terms.*

**Trigger (non-obvious).** Any need to **refer to an action after the call has returned**:
* *undo*, *redo*, *run it later*, *retry on failure*, *show me what was done*, *run these five as one step*

**Naive design.** The operator console edits the lot directly (`Before.setRate`). The old value is gone, so there is nothing to undo.

**Fix.** `Command { execute(); undo(); }` plus an invoker that keeps history.

```mermaid
flowchart LR
    Run["run(cmd)"] -- "execute, then push" --> U[("undo stack")]
    Run -- "clear" --> R[("redo stack")]
    U -- "undo: pop, cmd.undo()" --> R
    R -- "redo: pop, cmd.execute()" --> U
```

```java
final class SetRate implements Command {
    private int previous;                                                    // captured when EXECUTED
    public void execute() { previous = lot.rateCents; lot.rateCents = newRate; }
    public void undo()    { lot.rateCents = previous; }
}
```

From [the run](java/04_command/Main.java):
* three commands, undo, undo, redo, then a new command: **redo is cleared**; undoing everything restores the starting state
* `CommandQueue`: submitted commands do not run until `drain`; a failing one is recorded and **the queue keeps going**
* `MacroCommand`: one undo reverts the whole group in reverse order; a failure half-way rolls back what already ran

### Rules people get wrong

* **Capture the "before" value at execute time, not when the command is built**
  * reproduced: two commands built while the rate was 100, both executed, then undo of the second gave **100, not 200**
* **A new command after an undo must clear the redo stack** (the old future no longer applies)
* **Undo must be the exact inverse of what `execute` did**
  * `BlockSpot` on an already-blocked spot must not unblock it on undo (checked)
* **A retrying queue needs idempotent commands**
  * `SetRate(150)` run twice is 150; `RaiseRate(+50)` run twice is **200** (checked); prefer absolute values in anything queued
* **Some actions have no inverse** (an SMS sent, a gate opened): they are Commands for queueing and audit but not for undo; make `undo()` explicit about it
* **History is memory**: cap it, or snapshot instead (Memento, [not covered](#not-covered-here))
* **A command holds a reference to its receiver**: a queued command outlives the call, so check the receiver is still valid when it runs

<details>
<summary><b>Command in Java 8+:</b> a lambda is a Command without undo</summary>

* `Runnable` is the minimal command: store it, queue it, run it later (an `ExecutorService` queues them)
* For undo you need two actions, and the **"before" value has to live somewhere both lambdas can reach**
  * lambdas cannot assign a captured local, so the example uses a one-element array holder ([04_command](java/04_command/Main.java), `Command.of`)
  * once that appears, a small named class reads better
* Python and Go: the same holds with closures (a pair of functions); not run here

</details>

> **Tradeoff (the ledger entry):** Command costs a class (or two lambdas) per action and memory for history; accepted when actions must outlive the call (undo, queue, audit), because the request becomes data you can hold, order and replay.

---

## 5. Chain of Responsibility

**Intent.** A request passes along a line of handlers. Each one handles it, passes it on, or both. **The sender knows only the first link.**

**Vocabulary.** The **handler** is the interface each link implements (`Dispenser`, `GateMiddleware`); a **concrete handler** is one link (`GreedyNoteHandler`, `BacktrackingNoteHandler`; `AuditLog`, `Blacklist`, `CapacityCheck`); the **successor** is the next link it forwards to; the **client** knows only the first link (`Atm`, `Pipeline`). *"Dispenser", "note", "gate" and "blacklist" are domain vocabulary, not GoF terms.*

**Trigger (non-obvious).**
* you write `if (!a(r)) return; if (!b(r)) return; ...` and **the set or order of checks differs per caller or deployment** (the EV gate skips the ban list)
* "who handles this?" is decided by the data (which notes are left, what level this log line is)
* you want one link to act **before and after** the rest (timing, audit)

**Two shapes, both in [the example](java/05_chain_of_responsibility/Main.java).**

```mermaid
flowchart LR
    subgraph A["A. take your share, pass the rest (ATM, 270)"]
        direction LR
        N100["100s: take 2"] --> N50["50s: take 1"] --> N20["20s: take 1"] --> End["END: nothing left?"]
    end
    subgraph B["B. wrap the rest (gate middleware)"]
        direction LR
        Audit["audit"] --> Ban["blacklist"] --> Cap["capacity"] --> Issue["issue ticket"]
    end
```

* **A, ATM cash dispenser:** each handler takes what it can and passes the remainder; the chain returns a **plan**
* **B, middleware:** each link receives `(request, next)` and decides whether to call `next`, so it can short-circuit or run code after

**Naive design.** The first chain most people write has `next == null` at the end.
* reproduced: asking for **65** with notes 100/50/20 returns `{50: 1}`, a "success" with **15 vanished**
* the request fell off the end and was treated as handled

### Rules people get wrong

* **Define the end of the chain explicitly**
  * `Dispenser.END` succeeds only when the remainder is 0; 65 is refused (checked)
  * decide what "nobody handled it" means: error, default handler, or ignore
* **A greedy chain can refuse an amount that is payable**
  * 60 with notes 100/50/20: greedy takes a 50, 10 is left, refused; but **3 × 20 works** (reproduced)
  * the fix keeps the chain shape: a handler tries fewer notes if the rest cannot finish (`BacktrackingNoteHandler`). It is a search now, and if you need to optimise (fewest notes) that is a [Strategy](#1-strategy) problem
* **Speculating must not mutate shared state**
  * the `Atm` builds a fresh, pure chain per request and commits stock **only on success**; a refused request leaves stock untouched (checked)
* **Order is behaviour**
  * the same three links, audit placed *after* the blacklist: banned plates are never logged (checked)
  * put cross-cutting links (audit, timing) first
* **A link that forgets to call `next` swallows the request**; the compiler cannot see it, so test every link on its own
* **A wrapping link keeps its "after" code even when a later link throws** (`try/finally`, checked)
* **Two stop-rules exist.** The classic chain stops at the first handler that handles it; middleware chains run every link unless one short-circuits. Say which one you built
* Cycles (a link pointing back) loop forever; build chains from a list, as `Pipeline.of` does, instead of letting handlers set `next`

> **Tradeoff (the ledger entry):** Chain costs a hidden control flow ("who handled it?" is not visible at the call site) and makes order into behaviour; accepted when the set or order of handlers varies per deployment, because the sender and each handler stay ignorant of the others.

---

## 6. Template Method

**Intent.** A base class owns the **order** of an algorithm in one `final` method; subclasses supply only the steps that differ. The base calls the subclass ("don't call us, we'll call you").

**Vocabulary.** The **template method** is the one `final` method that owns the step order (`ExitFlow.run()`); the **primitive operations** are the steps subclasses supply (`computeFee`, `collect`) plus the optional **hook** (`afterPayment`); the **abstract class** is the base that calls the subclass — "don't call us, we'll call you" (`ExitFlow`); a **concrete class** fills the varying steps (`HourlyCash`, `HourlyCard`, `FlatCash`, `FlatCard`). *"Exit", "fee", "collect" and "receipt" are domain vocabulary, not GoF terms.*

**Trigger (non-obvious).**
* two classes with the same step sequence that differ in a line or two; **a bug fixed in one copy stays alive in the other**
* a framework needs to call *your* code at fixed points
* a cross-cutting rule (failure policy, logging, a move log) must apply to **every** variant, once

**Naive design.** Copy the sequence per class, or one class with `if (kind == ...)` per step. The model case is the board-game turn loop in [OOP problem 4](../../00-oop-foundations/problems/04_board_game_engine.md) ([code](../../00-oop-foundations/java/examples/04_board_game_engine/Main.java)); the abstract-class idea is [OOP §6](../../00-oop-foundations/README.md#6-abstract-classes).

**Fix** ([the example](java/06_template_method/Main.java) uses the exit gate):

```java
abstract class ExitFlow {
    final Receipt process(Ticket t) {                    // final: nobody reorders the steps
        validate(t);                                     // fixed step
        long fee = computeFee(t);                        // abstract: mandatory
        collect(fee);                                    // abstract: if it throws, the gate stays shut
        try { afterPayment(t, fee); }                    // hook: optional, default does nothing
        catch (RuntimeException e) { trace.add("hook failed: " + e.getMessage()); }
        trace.add("gate opens");
        return new Receipt(t.plate(), fee);
    }
}
```

From the run:
* **the failure policy lives once**: a card exit whose SMS hook throws still opens the gate; a declined card keeps it shut and the hook never runs
* the compiler enforces `final`: overriding `process` fails with `cannot override ...; overridden method is final` (checked)
* the opening scene's bug, fixed in one place for every variant

### Rules people get wrong

* **Abstract step vs hook**
  * abstract = every subclass must supply it; hook = a default (often no-op) that a subclass *may* override
  * keep the set of hooks small: each one is a promise about *when* it is called
* **Never call an overridable method from the base constructor**
  * reproduced: `init()` ran inside `Base()` and saw `label == null`; the field was assigned only after the base constructor returned
* **The step order becomes part of the subclasses' contract**, which is the fragile base class again ([composition over inheritance](../../02-composition-over-inheritance/README.md): `InheritedCountingLot` counted twice). Document which steps call which
* **One axis only**
  * 2 payment methods × 2 fee rules needed 4 subclasses, with `collect` and `computeFee` written twice
  * the same skeleton with injected parts needed 2 + 2 small parts and 1 class ([`ConfigurableExit`](java/06_template_method/Main.java)); see the next section
* **Prefer a lambda parameter for a one-step difference** (`process(ticket, feeRule)`) over a subclass

<details>
<summary><b>Template Method across languages:</b> the constructor trap, and why Go cannot do it by embedding</summary>

* The same trap (a virtual call from a base constructor) behaves **differently** by language; each was run once on this machine
  * Java: dispatches to the **subclass**; its fields are not initialised yet (`label=null`)
  * C++: resolves to the **base** version, because the derived part does not exist yet (printed `Base::init`)
  * Python: dispatches to the subclass; the attribute is not set yet (`hasattr` was `False`)
* Go has no inheritance, so there is no template method by embedding
  * with `type Sub struct{ Base }`, `Sub{}.Process()` printed `base calls: base step`, **not** `sub step`: the embedded `Base` never sees the outer `Step`
  * pass the steps in (an interface or funcs): `Process(Sub{})` printed `template calls: sub step`
  * the Go solution to OOP problem 4 does this: [golang/examples/04_board_game_engine](../../00-oop-foundations/golang/examples/04_board_game_engine/solution.go)
* Scratch programs, not shipped

</details>

> **Tradeoff (the ledger entry):** Template Method costs your single `extends` slot and couples every subclass to the base class's step order ([OOP §5](../../00-oop-foundations/README.md#why-inheritance-is-a-tradeoff-not-a-default)); accepted for **one** axis of variation with a shared skeleton, because the order and the policy are written once.

---

## Look-alikes: which one is it?

Several of these reduce to "a reference to an interface, with the real work in an implementation". **The class diagram cannot tell them apart.** The questions below can.

| Pair | Identical shape | The deciding question | Verdict |
| :--- | :--- | :--- | :--- |
| **Strategy vs State** | Context holds an interface and delegates | **Who replaces the held object?** | The client or config, deliberately: Strategy. The object itself, as a side effect of operations: State |
| **Command vs Strategy** | One-method interface, behaviour in an object | **Will I need this specific invocation after it ran?** (undo, log, queue, retry) | Yes, arguments bound inside it: Command. No, it is an algorithm called many times with arguments passed per call: Strategy |
| **Template Method vs Strategy** | Fixed skeleton, varying steps | **One axis or several? Fixed per class or swapped at runtime?** | One axis, shared protected state, compile-time: Template. Several axes or runtime swap: Strategy |
| **Strategy vs Decorator** | Both wrap behaviour behind an interface | **Does the new rule replace the old one, or stack on it?** | Replace (weekday *or* weekend): Strategy. Stack (EV surcharge *on top of* the base price): Decorator ([structural](../02-structural/README.md)) |
| **Chain vs Decorator** | Wrap and delegate to the next | **May a link stop the request?** | Yes: Chain. Always delegates and adds behaviour: Decorator ([structural](../02-structural/README.md)) |
| **Chain vs Observer** | One request, several receivers | **Does every receiver see it?** | Every one, none can stop it: Observer. Offered in order, one may handle or stop it: Chain |
| **Observer vs Pub/Sub** | Producers notify consumers | **Do they know each other?** | Subject holds its listeners directly (in-process): Observer. A broker with topics sits between them, often across processes: Pub/Sub |

### Strategy vs State, in detail

| | Strategy | State |
| :--- | :--- | :--- |
| Question it answers | *How* do I compute this? | *What can I do right now?* |
| Who replaces it | The client (a setter, config, wiring) | The object itself, inside its operations |
| Changes during the object's life | Rarely | Constantly, by events |
| Do variants know each other | No: siblings are independent | Yes: `Issued` names `Paid` |
| Illegal operations | Do not exist: every strategy supports the one operation | The point: most states reject most operations |
| Smell it fixes | `if (kind == ...)` choosing an algorithm | `if (status == ...)` repeated across methods |

In [03_state](java/03_state/Main.java), after `pay()` and `exit()` the held **state object changed** (nobody asked), while the held **fee rule is the same instance**; it changes only through the explicit `setFeeRule`.

### Template Method vs Strategy: inheritance vs composition

| | Template Method (inheritance) | Strategy (composition) |
| :--- | :--- | :--- |
| Where the variation lives | In a subclass | In an object passed in |
| When it is fixed | Compile time (the class you instantiate) | Wiring time, or swapped at runtime |
| Axes of variation | **One** (single inheritance) | **Many**, combined freely: 2 + 2 parts give 4 combinations |
| Shared state with the skeleton | Easy (protected fields) | Must be passed explicitly |
| Coupling | To the base class's step order and internals (fragile base class) | To one small interface |
| Testing | Instantiate a subclass | Pass a fake |
| Reach for it when | A framework calls you; the steps share state; one axis | Variation is independent, or must change at runtime |

The rule of thumb is [composition over inheritance](../../02-composition-over-inheritance/README.md) with one honest exception: **one axis plus a skeleton that must not be reordered** is what Template Method is for.

---

## Which behavioral pattern do I need?

| You see... | Reach for | First thing to check |
| :--- | :--- | :--- |
| A `switch` on a kind that picks **how to compute** something, and the list grows | **Strategy** | Is the difference only a number? Then it is data, not a strategy |
| A `switch` on a **status**, repeated across methods; some operations illegal in some statuses | **State** | Do states differ only in allowed transitions? A table may be enough |
| One event, several independent reactions; the sender should not know them | **Observer** | Unsubscribe, threads, and what a failing listener does |
| *Undo, redo, later, retry, audit* | **Command** | Is each action reversible and idempotent? |
| A request must pass several checks or handlers; set or order varies per caller | **Chain of Responsibility** | What happens at the end of the chain, and does order change meaning? |
| Several flows share the same step sequence and differ in some steps | **Template Method** | Only one axis of variation? Otherwise Strategy |
| Walk a collection, restore a snapshot, many objects tangled together, a new operation over a class tree, a tiny language | See [not covered](#not-covered-here) | |

---

## Not covered here

The other five GoF behavioral patterns, with one line each. The intent wording is paraphrased from the GoF book (from memory, not re-checked).

| Pattern | Intent in one line | A sighting (JDK or parking lot) |
| :--- | :--- | :--- |
| **Iterator** | Visit the elements of a collection in sequence without exposing how it is stored | Java's `for (x : collection)` uses `Iterator` |
| **Mediator** | Put the interaction between many objects in one object, so they stop referring to each other | A gate controller coordinating the display, entry and exit |
| **Memento** | Capture an object's state so it can be restored later, without breaking encapsulation | Snapshot-based undo (the alternative to inverse commands) |
| **Visitor** | Add a new operation over a class hierarchy without editing the classes (double dispatch) | A report that walks lots, floors and spots |
| **Interpreter** | Represent a small grammar as classes and evaluate sentences in it | A pricing-rule DSL, a filter expression |

---

## Worked example: the parking lot spine

Where each pattern would sit on the lot from [OOP](../../00-oop-foundations/README.md#worked-example-the-parking-lot-spine) and [SOLID](../../01-solid-principles/README.md#worked-example-the-parking-lot-spine), and what the existing Python code already does. Read from [parking_lot/](../../01-solid-principles/parking_lot/) (not re-run for this module; SOLID's run covered it).

| Pattern | Where it belongs | Already in the repo? |
| :--- | :--- | :--- |
| **Strategy** | Slot allocation; pricing | Allocation: yes, `SlotAllocationStrategy`. Pricing: **no**, `Ticket.bill_ticket()` hard-codes `self.bill = 50` |
| **Observer** | "Lot full", "vehicle parked", "vehicle exited" events | **No**: `ParkingLot.park()` and `unpark()` `print` directly |
| **State** | Spot lifecycle (available, reserved, occupied, out of service); ticket lifecycle | Spot: a boolean `is_occupied` plus `parked_vehicle`; `ParkingLot.unpark` writes them directly instead of calling `ParkingSlot.unpark()`. A worked State version: [OOP example 5](../../00-oop-foundations/java/examples/05_parking_spot_lifecycle/Main.java) |
| **Command** | Operator console: block a spot, change a rate, undo | No |
| **Chain of Responsibility** | Entry gate checks (plate, ban list, capacity) | No: `park()` has one inline `if not slot` |
| **Template Method** | Exit flow shared by cash and card | No |

**Restraint is part of the skill.** Naming all six on one lot is the over-built answer. Use a pattern where a **second variant has already appeared** (or the requirement says one will); until then the plain `if` is the better design ([SOLID §2](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)).

The six `Main` files each stand alone; no combined end-to-end program was written for this module.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The lot's operations team sends seven requests. For each, choose from *Strategy, State, Observer, Command, Chain of Responsibility, Template Method, or none*.

| # | Request |
| :-: | :--- |
| a | "Weekday: hourly. Weekend: flat. Ops can switch the active rule from an admin screen without a deploy." |
| b | "A reserved spot rejects walk-ins and frees itself after 10 minutes. A ticket cannot exit until it is paid." |
| c | "When the lot becomes full: update the display, text the manager, write an analytics row. Analytics adds a fourth reaction next quarter, and an analytics outage must never block the gate." |
| d | "Operator console: block a spot, change a rate, undo the last 5 actions. A nightly batch applies queued changes, and it retries on failure." |
| e | "Entry: check plate format, check the ban list, check capacity, issue a ticket. The EV gate skips the ban list; the VIP gate checks capacity first." |
| f | "Lot A charges 2.00 per hour, lot B charges 3.00 per hour." |
| g | "Cash and card exits share validate, fee, collect, open gate; card also texts a receipt. Pricing will vary per lot, as in (a)." |

1. For each of a-g, write the pattern, **the look-alike you rejected** and the **one question that decided it**. Exactly one needs no pattern.
2. Compare (a) and (b). Both are "an interface with several implementations behind a reference". Write the one method an operator may call in (a) and **must not be able to call in (b)**.
3. For (d), list what each command stores and **when** it captures it. Which of "block a spot", "set the rate to 3.00", "raise the rate by 0.50" is safe in a retrying nightly queue, and why?
4. For (e), choose between Chain and Template Method. State what differs between gates, **whether it is decided at build time or per request**, and what happens when a request reaches the end of the chain unhandled.
5. For (g), count the classes with Template Method for 2 payment methods × 3 lot pricing rules, and with Strategy. Decide, and say what new requirement would make you flip.
6. For (c), name two hazards from [section 2](#2-observer) that apply, and the one design line that answers each.

**Why this exercise matters.** In an interview the pattern names are the easy part. The marks are in saying *why not the look-alike* in one sentence, and in spotting the request (f) that needs no pattern at all.

---

## Sources

Recorded for orientation. **These links were not fetched during this rewrite** (see Verification note). They are the Phase 3 and Phase 7 resources already listed in the [parent README](../../../README.md#phase-3-gang-of-four-gof-design-patterns); no URL here is new.

* Gamma, Helm, Johnson, Vlissides, *Design Patterns* (1994): the eleven behavioral patterns, their intents and the "favor composition over inheritance" principle (book; not fetched)
* [Christopher Okhravi, Design Patterns in OOP](https://www.youtube.com/playlist?list=PLrhzvIcii6GNjpARdnO4ueTUAVR9eMBpc) (listed in the parent as the best conceptual intuition)
* [Derek Banas, Java Design Patterns Video Series](https://www.youtube.com/playlist?list=PLF206E906175C7E07)
* [Coder Army, Ultimate Design Patterns in LLD](https://youtube.com/playlist?list=PLQEaRBV9gAFvzp6XhcNFpk1WdOcyVo9qT)
* [codeWithAryan, Low Level Design & Design Patterns](https://www.youtube.com/playlist?list=PLpxM6m39X_t-Rk9lZVVD4U6JycAAIIEDW)
* [Refactoring.Guru, Design Patterns](https://refactoring.guru/design-patterns)
* Chain of Responsibility, from the parent's Phase 7: [Coder Army, Cash Dispenser ATM](https://www.youtube.com/watch?v=LXVKB6deQMo) and [Concept && Coding, Design Logging System](https://www.youtube.com/watch?v=gvIn5QBdGDk)
* State, from the parent's Phase 7: [Riddhi Dutta, Vending Machine, State Design Pattern in Java](https://www.youtube.com/watch?v=8CcB3xAt9p4) and [Coder Army, Vending Machine LLD using State Design Pattern](https://www.youtube.com/watch?v=bJPmvie_p4w)
* *Head First Design Patterns* (2nd ed.), as listed in the parent
* Bloch, *Effective Java* (3rd ed.): "Avoid excessive synchronization" (calling foreign code from inside a synchronized region; uses an observable set as the example) and "Design and document for inheritance or else prohibit it" (constructors must not call overridable methods). **Item numbers are from memory.**
* The [OOP](../../00-oop-foundations/README.md) and [SOLID](../../01-solid-principles/README.md) modules in this repo

---

**Verification note:** Status **🟡 written**. This is a module-only write-up: no sources were fetched and no memory-less verifier rounds were run.

*Run and checked.*
* All six Java examples compile with `javac -Xlint:all` (JDK 17.0.21) with **no warnings** and pass their own checks. Reproduced and asserted: the silent skipped listener, the self-unsubscribe `ConcurrentModificationException`, the starved listeners, the leak (a `WeakReference` is not cleared while subscribed), the reversed order of nested events, the stale-capture undo, the doubled retry, the 65-note chain "success", the greedy refusal of 60, the audit-order effect, the hook-failure policy in the template, and `label == null` in the base constructor
* **Observed but not asserted** (non-deterministic): plain `ArrayList` lost subscriptions (2908 to 4198 of 8000 over ten runs of the final file, no thread threw); whether the screen is collected after `close()` (it was in all ten runs, but `System.gc()` is a hint)
* Checked once in scratch, not shipped: `java.util.Observable` prints a deprecation warning on JDK 17; a `switch` expression over an enum without `default` fails to compile when a constant is added, while a `switch` statement compiles with no warning; overriding a `final` method is a compile error
* The Go, C++ and Python lines (lambda strategy gives 400; constructor trap; Go embedding) were each run once (Go 1.24.6, Apple clang 17, Python 3.13.3), not shipped

*Not run / not verified.*
* **Mermaid diagrams were not rendered** here; their syntax follows the diagrams in the sibling modules
* Not demonstrated: deadlock from notifying under a lock, a slow listener blocking the publisher, check-then-act races in State transitions, the C++ and Python or Go forms of Observer and Command (all stated as hazards or labelled "not run")
* From memory, not re-checked: the GoF intent wording in the "not covered" table, the *Effective Java* item references, framework analogies (`ExecutorService`, `Iterator` in for-each)
* The integrated "one exit through all six patterns" flow is described, not built

*Corrections and gaps in the parent README's description of these topics.* The parent was not edited.
* Phase 3 says "the 12 most frequently evaluated patterns", but the diagram below it names **16** (5 creational, 5 structural, 6 behavioral)
* The Observer bullet lists "Pub-Sub event bus" as an example. Pub/Sub with a broker is a related but different pattern ([Look-alikes](#look-alikes-which-one-is-it)); the Phase 7 Kafka-style problem lists "Observer Pattern, Topic Partitioning, Consumer Groups, Offset Tracking", and partitions and offsets are not Observer
* The Chain of Responsibility bullet says "until handled"; that is the classic chain, while its own example "Middleware" is the other shape (every link runs unless one short-circuits). Both are covered in section 5
* Phase 7 Tic-Tac-Toe lists "Strategy Pattern (Player Piece symbol, Board Grid N × N)". This is questionable: a symbol or a grid size is data, not a varying algorithm; Strategy would fit *move selection* (human vs bot). The [OOP example 4](../../00-oop-foundations/java/examples/04_board_game_engine/Main.java) header notes that Tic-Tac-Toe and Gomoku differ only in size and line length, which are parameters
* Phase 7 ATM lists the cash dispenser as a plain chain "2000 → 500 → 100". A greedy chain refuses payable amounts when a denomination is missing (reproduced: 60 with 100/50/20), so the end of the chain and backtracking need a sentence

**Previous module:** [Phase 3 · GoF Structural Patterns](../02-structural/README.md)

**Next module:** [Phase 4 · Thread Fundamentals](../../04-concurrency/01-thread-fundamentals/README.md)
