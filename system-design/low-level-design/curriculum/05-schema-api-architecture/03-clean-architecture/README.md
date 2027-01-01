# Phase 5 · Architecture 3: Clean Architecture & Layering

> **Module question:** How do you arrange code so that storage, transport and framework can change without anyone editing a business rule?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot (`Spot`, `Ticket`, `ParkVehicle`, `ExitVehicle`, `TicketRepository`), the same spine as [OOP](../../00-oop-foundations/README.md) and [SOLID](../../01-solid-principles/README.md).
> **Language:** Java ([java/](java/)): one small multi-package project, plus scripts that check the layering mechanically.

This is the third module behind the architecture half of **[Phase 5](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture)**. It applies [DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip) to a whole system, so DIP is linked here, not re-explained.

* Table design is [Architecture 1 · Schema Design](../01-schema-design/README.md)
* The wire contract (status semantics, error format, versioning) is [Architecture 2 · API Contracts](../02-api-contracts/README.md)
* This module only shows **where** those two plug in

**Runnable code** lives in [java/](java/). One command runs everything claimed below (needs JDK 17+, `bash`, `perl`):

```
cd java && scripts/check-all.sh        # writes build output to ./out (git-ignored)
```

| Section | Demonstrated in |
| :--- | :--- |
| Dependency Rule | [scripts/](java/scripts/): [build.sh](java/scripts/build.sh), [CheckDependencyRule.java](java/scripts/CheckDependencyRule.java), [check-bytecode-deps.sh](java/scripts/check-bytecode-deps.sh), [prove-checks-catch-violations.sh](java/scripts/prove-checks-catch-violations.sh) |
| Domain | [src/parking/domain/](java/src/parking/domain/) |
| Repository | [application/port/](java/src/parking/application/port/), [InMemoryPersistence](java/src/parking/infrastructure/InMemoryPersistence.java), [FilePersistence](java/src/parking/infrastructure/FilePersistence.java) |
| Service | [ParkVehicle](java/src/parking/application/ParkVehicle.java), [ExitVehicle](java/src/parking/application/ExitVehicle.java) |
| Controller, DTOs | [src/parking/api/](java/src/parking/api/) |
| Smells (anemic model, entity on the wire) | [smells/Main.java](java/smells/Main.java) |
| Tests and two-adapter proof | [test/parking/AllTests.java](java/test/parking/AllTests.java), [scripts/run-demo.sh](java/scripts/run-demo.sh) |

---

## Contents

1. [Opening scene](#opening-scene--the-follow-up-question)
2. [The layers at a glance](#the-layers-at-a-glance)
3. [The Dependency Rule](#1-the-dependency-rule)
4. [Five styles, one rule](#2-five-styles-one-rule)
5. [Domain layer](#3-domain-layer-entities-and-value-objects)
6. [Repository layer](#4-repository-layer)
7. [Service layer](#5-service-layer-use-cases-and-transactions)
8. [Controller / API layer](#6-controller--api-layer)
9. [DTOs vs domain entities](#7-dtos-vs-domain-entities)
10. [Interview payoff](#interview-payoff-point-at-the-seam)
11. [What not to do](#what-not-to-do)
12. [Worked example: the parking lot](#worked-example-the-parking-lot-spine)
13. [Design exercise](#design-exercise)
14. [Sources](#sources)

---

## Opening scene — the follow-up question

The interviewer likes your parking lot. It is one `ParkingService` with tickets in a `HashMap`, and the controller hands the `Ticket` object straight to the JSON serializer.

Then: **"Nice. What if we moved this to a real database?"** (A REST API and a gate that sends events on a queue come next.) *A scenario, not a run.*

* Count the edit list honestly
  * `ParkingService`: the `HashMap` becomes SQL, inside the method that also decides who may park
  * `Ticket`: gains persistence annotations, so a domain class now imports a database library
  * the JSON response: changes shape with every column you add
  * every test: needs a database to check a pricing rule
* The queue consumer is written next and copies the "a ticket cannot be closed twice" check
  * it copies it **without one condition**, and nothing fails until a message is redelivered ([run it](java/smells/Main.java): the fee goes from 2000 to 4000)

> **Failure mode (the module in one line):** letting business rules know *where they are stored and how they are called*.

The design that survives this question makes the follow-up **a new adapter plus a wiring change**, with an empty diff everywhere else.

---

## The layers at a glance

| Layer | Package | Owns | May import | In this project |
| :--- | :--- | :--- | :--- | :--- |
| **domain** | `parking.domain` | entities, value objects, business rules | JDK only (allow-list: `java.util`, `java.time`, `java.math`) | `Spot`, `Ticket`, `LicensePlate`, `Money`, `Tariff` |
| **application** | `parking.application` | use cases, **ports** (interfaces it needs) | domain | `ParkVehicle`, `ExitVehicle`, `TicketRepository`, `UnitOfWork` |
| **infrastructure** | `parking.infrastructure` | adapters that implement the ports | application, domain | `InMemoryPersistence`, `FilePersistence` |
| **api** | `parking.api` | DTOs, controller, queue consumer, mapping | application, domain | `ParkingController`, `Dtos`, `QueueConsumer` |
| **bootstrap** | `parking.bootstrap` | wiring: the only place that names concrete adapters | everything | `Wiring`, `Main` |

* `infrastructure` and `api` are **siblings**: neither may import the other
* At run time a call goes `api -> application -> domain`, then **out** through a port to an adapter; the adapter's **import** still points in

---

## 1. The Dependency Rule

**Definition.** **Source-code dependencies point inward only.** The domain imports nothing from the layers around it; each outer layer may import the ones inside it. Where an inner layer needs something outer (storage, time, ids), it declares an interface and the outer layer implements it ([DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip)).

```mermaid
flowchart LR
    subgraph Classic["Classic layered: arrows follow the calls"]
        direction LR
        U1["UI"] --> B1["Business logic"] --> D1["Data access"] --> DB1[("Database")]
    end
    subgraph Clean["Dependency rule: arrows follow the imports"]
        direction LR
        A2["api"] --> AP2["application: use cases + ports"]
        I2["infrastructure: adapters"] --> AP2
        AP2 --> DM2["domain: entities, values"]
        I2 --> DM2
    end
```

**The non-obvious trigger.** The box diagram can look layered while the **imports** are not. Ask three questions, in this order:

1. Can the domain package compile **alone**?
2. Does any inner file import an outer package?
3. Does a unit test of one business rule need the database or a framework on the classpath?

**Naive design.** Classic layering: business code calls `SqlTicketDao` directly. The business layer is built **on** the data layer's types, so you cannot test it, move it, or swap storage without editing it. That is the opening scene.

**Fix.** Flip the arrow with an interface owned by the inner layer. Then **prove the flip mechanically**, because a diagram proves nothing.

### Proof, run on this project

```
$ scripts/build.sh                    # excerpt, annotated: each ring sees ONLY the rings inside it
1. domain          (classpath: nothing)           <- the domain compiles ALONE
2. application     (classpath: domain)
3. infrastructure  (classpath: domain, application)
4. api             (classpath: domain, application)
5. bootstrap       (classpath: all four)
build OK (-Xlint:all -Werror)

$ java scripts/CheckDependencyRule.java src         # scans imports and inline names
dependency rule: scanned 27 files under src
  domain          depends on: -   JDK: java.time, java.util, java.util.regex
  application     depends on: domain   JDK: java.time, java.util, java.util.function
  infrastructure  depends on: application, domain
  api             depends on: application, domain
  bootstrap       depends on: api, application, domain, infrastructure
OK: no inner layer depends on an outer one, and siblings do not depend on each other
```

Those printed edges are the whole architecture. The same application code on two adapters is [shown later](#worked-example-the-parking-lot-spine).

### A check that has never failed proves nothing

[prove-checks-catch-violations.sh](java/scripts/prove-checks-catch-violations.sh) plants violations in a **copy** of `src/`:

| Planted change | Rings (`build.sh`) | One-shot `javac` | Source scan | jdeps (bytecode) |
| :--- | :-: | :-: | :-: | :-: |
| A. domain imports **and uses** infrastructure | caught | **missed** | caught | caught |
| B. domain imports infrastructure, never uses it | caught | **missed** | caught | **missed** |
| C. application names infrastructure inline (no import) | caught | **missed** | caught | caught |
| D. infrastructure uses api (siblings) | caught | **missed** | caught | caught |
| E. domain imports `java.nio.file` (outside the JDK allow-list) | **missed** | **missed** | caught | **missed** |
| F. a **comment** in domain mentions infrastructure | quiet | quiet | quiet | quiet |

* **A plain build accepts every violation.** "One-shot" compiles everything together, which is what a single-module Maven or Gradle project amounts to
  * the layering has to be enforced by **how you build** or by **a check**, never by hope
* **No single mechanism covers all of it**
  * unused imports leave no trace in bytecode (B): jdeps is blind, the scan is not
  * the JDK allow-list (E) is only in the scan; the compiler cannot know "domain must not touch files"
  * the scan cannot see reflection (`Class.forName`); neither can jdeps
* Row F is the false-positive test: comments and string literals are blanked before scanning

* **Not run here:** separate build modules (Maven, Gradle, Java modules) and ArchUnit-style tests would enforce the same rule inside a real build

### Rules people get wrong

* **"Inward" is about imports, not about who calls whom at run time**
  * at run time the call goes controller -> use case -> repository **implementation** -> storage
  * the **import** still points from the implementation up to the interface
* **A framework annotation on a domain class is an outward import**
  * `@Entity` or a JSON annotation on `Ticket` makes the domain depend on a library: it fails the allow-list above
  * a real tradeoff, not a sin: either keep a separate persistence model (and pay in mapping code, as `FilePersistence` does) or accept the annotations and **say so**
* **The interface lives with the consumer, not the implementation** ([DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip)): beside the implementation, the arrow still points down
* **Someone must still `new` the implementation**: `Wiring`, the only code allowed to see everything
* Invert only at **volatile** boundaries: storage, network, ids; not `String` or `List`
  * `Clock` is the JDK's own abstraction, so no port was written for it

> **Tradeoff (the ledger entry):** The Dependency Rule costs interfaces, wiring code and a check in the build; accepted because domain rules become testable with no infrastructure, and storage or transport changes stop touching them.

---

## 2. Five styles, one rule

Five answers to "where do I draw the boxes".

* **Onion, hexagonal and clean share the Dependency Rule** and differ mostly in vocabulary
* **Classic layered is the odd one out**: its arrows follow the calls
* **Vertical slice asks a different question**: how to cut by feature, not by technical role

| | Classic layered | Onion | Hexagonal (ports & adapters) | Clean | Vertical slice |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Optimises** | simple mental model: UI / business / data | domain model at the centre | swapping everything outside the app, with fakes in tests | use cases as the centre; rule enforced across rings | **change locality**: one feature's code in one place |
| **Arrows** | each layer depends on the one **below** | all point **inward** to the domain model | adapters depend on **ports the app owns**; driving adapters call in, driven adapters implement out | **inward** only: frameworks -> adapters -> use cases -> entities | slice -> shared kernel; slices do **not** call each other |
| **Where the storage interface lives** | nowhere: business calls the DAO | domain-services ring | application's outbound port | use-case ring ("gateway") | per slice, often none (use the data API directly) |
| **Over-engineering when** | rarely; the risk is the opposite: storage leaks upward | rings with nothing in them (CRUD with no rules) | a port and an adapter for something that will never have a second implementation or a fake | input and output boundaries, presenter and request model for every trivial call | many features mutate the **same rich model** and the rules get copied per slice |

* **The vertical-slice argument, stated fairly** (the [CodeOpinion talk](https://www.youtube.com/watch?v=L2Wnq0ChAIA) in the parent README; *not fetched, so this is my summary*)
  * layers group code by **technical role**, but requirements arrive by **feature**: one feature edits a file in every layer
  * a slice keeps a feature together and lets **each slice choose its depth**: a thin handler for CRUD, a rich domain where there are real rules
  * it is **not** "no architecture": a slice can still put a port in front of a volatile dependency
  * where it hurts: shared invariants. If three features mutate the same `Ticket`, the rule belongs in **one** domain object all slices use, or it gets copied three times
* **They compose:** domain objects and ports inside a slice is a legitimate hybrid
* **For an LLD round (my recommendation)**
  * draw **three boxes**, `api -> application <- infrastructure`, with the domain inside; write the in-memory adapter only; **say** the swap sentence
  * skip rings, input boundaries and presenters: 45 minutes cannot pay for them

> **Tradeoff (the ledger entry):** Choosing a style costs the style's ceremony; accepted only in proportion to how much your rules and your infrastructure will change independently. No second adapter and no rich rules: a plain three-layer split or a slice is enough.

---

## 3. Domain layer: entities and value objects

**Definition.**

* **Entity:** has an identity, state that changes, and rules about those changes (`Spot`, `Ticket`)
* **Value object:** no identity; equal when the values are equal; immutable; **cannot be built invalid** (`LicensePlate`, `Money`, `Tariff`, the two id types)
* "Zero dependencies" means **JDK only**: the scan above prints exactly which JDK packages the domain uses

**The non-obvious trigger.** A service contains `if (ticket.getExitedAt() != null)`. Or the same plate check exists in the controller, the service and the repository. Or `String plate` is a parameter everywhere. The **rule has escaped the object it is about**.

**Naive design.** The anemic model: entities with getters and setters, rules in a service. It passes review, then a second entry point is written. [Run](java/smells/Main.java):

```
anemic:  queue handler re-closed an already closed ticket, fee is now 4000
rich:    second close refused (already closed), fee still 2000
```

**Fix.** Put the rule on the object, so **every** caller goes through it:

```java
public Money close(Instant exitTime, Tariff tariff) {          // Ticket.java
    if (exitedAt != null) throw DomainException.ruleViolation("ticket " + id.value() + " is already closed");
    if (exitTime.isBefore(enteredAt)) throw DomainException.ruleViolation("exit time is before entry time");
    this.fee = tariff.feeFor(vehicleType, Duration.between(enteredAt, exitTime));
    this.exitedAt = exitTime;
    return fee;
}
```

* Domain tests need **no mocks and no setup** (5 of the 16 tests; see [AllTests](java/test/parking/AllTests.java))
* Invalid values never exist: `new LicensePlate("!!")` throws, so no later layer re-checks the format

### Rules people get wrong

* **Equality has two meanings** ([OOP §8](../../00-oop-foundations/README.md#8-equals-hashcode-and-clone))
  * entities: by **id** (`Spot` and `Ticket` override `equals`), value objects: by **value** (a `record` gives it for free)
* **Draw the aggregate boundary with the lifetime test** ([OOP lifetime test](../../00-oop-foundations/README.md#the-lifetime-test))
  * `Ticket` holds a `SpotId`, not a `Spot`: deleting a ticket does not delete a spot, so they are separate and saved separately
  * "dies with the whole" means one aggregate; otherwise **refer by id**
* **Rebuilding from storage must not re-run business rules**
  * `Spot.restore(...)` and `Ticket.restore(...)` skip them
  * they are `public` because Java packages cannot hide them from the infrastructure package: a real cost, which is why a build check matters
* **Domain exceptions carry a kind** (`INVALID_VALUE`, `RULE_VIOLATION`), so the API maps them without parsing messages
* This is [encapsulation](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation) at system scale: the class guards its own invariants

> **Tradeoff (the ledger entry):** A rich domain costs more small types and a restore factory; accepted because each rule exists once, and a new entry point (REST, queue, batch) cannot skip it.

---

## 4. Repository layer

**Definition.** A **collection-like port** that loads and saves entities in the domain's language, **declared by the application layer**, implemented by adapters outside.

```java
public interface TicketRepository {                      // application/port/TicketRepository.java
    Optional<Ticket> findById(TicketId id);
    Optional<Ticket> findOpenByPlate(LicensePlate plate);
    void save(Ticket ticket);
}
```

| Convention | The port lives in | Note |
| :--- | :--- | :--- |
| Onion / DDD | the domain ring | what the parent README's diagram says |
| Clean / hexagonal | the application ring | **used here**, so `domain/` holds only entities and values |

The Dependency Rule only requires that an **inner** layer owns it.

**The non-obvious trigger.** A use case knows **how** data is stored: `map.values().stream()...`, SQL text, `findByStatusAndExitTimeIsNullAndPlate...`. Or the interface sits in the same package as its only implementation. Or a test fake "works" but a real database behaves differently.

**Naive design.** A fast fake that hands out the objects it stores:

```java
Optional<Spot> findById(SpotId id) { return Optional.ofNullable(map.get(id)); }   // returns the stored instance
```

A caller mutates what it loaded and **never calls `save`**; the stored state changed anyway. Tests go green, and a real database behaves differently. This is what the contract test catches:

```
PASS in-memory adapter honours the contract
PASS file adapter honours the contract
PASS a fake that returns its stored instances FAILS the contract (aliasing)
   "aliasing: mutating a loaded spot without save() changed the stored spot"
```

**Fix.** Business-named narrow methods (`findFirstFreeFor(type)`, not `findAll()` plus a filter in the use case), copy-in and copy-out in the in-memory adapter, and **one contract test run against every adapter**. The contract is the executable definition of the port.

### Rules people get wrong

* **A fake must be as strict as the real thing, or it lies**
  * `ConcurrentHashMap` makes the *map* safe, not the entities inside it (concurrency: [Phase 4](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization))
* **A repository returns domain entities, not rows or DTOs**
  * a read-only report is a legitimate need: give it its **own query port** and name it as such
* **One repository per aggregate, not per table**
* **State what `save` means.** Here nothing persists without it (both adapters, tested); an ORM's dirty-checking changes that contract
* **Ids are a dependency too:** `TicketIdGenerator` is a port, so tests use `T-1, T-2` and the restart demo uses random ids
* Keep it a narrow **role** ([ISP](../../01-solid-principles/README.md#4-i--interface-segregation-principle-isp)), and remember the port can still be **wrong for the next store** ([interview payoff](#interview-payoff-point-at-the-seam))

> **Tradeoff (the ledger entry):** A repository port costs an interface, a mapping and a contract test per adapter; accepted because use cases then run against any storage, including a strict in-memory one.

---

## 5. Service layer: use cases and transactions

**Definition.** **One class per user intent** (`ParkVehicle`, `ExitVehicle`). It loads, calls the domain, saves, **inside one transaction boundary**. It orchestrates; it does not decide business rules and does not know HTTP or SQL.

```java
return unitOfWork.run(() -> {                                      // ParkVehicle.java
    if (tickets.findOpenByPlate(plate).isPresent()) throw UseCaseException.alreadyParked(plate);
    Spot spot = spots.findFirstFreeFor(type).orElseThrow(() -> UseCaseException.lotFull(type));
    spot.occupy(plate, type);                                      // rule: the domain's
    Ticket ticket = Ticket.issue(ids.next(), plate, type, spot.id(), clock.instant());
    spots.save(spot);
    tickets.save(ticket);
    return ticket;
});
```

**The non-obvious trigger.** `@Transactional` (or `begin/commit`) sits on the controller or inside a repository. Or a use-case method takes an HTTP type. Or the class is called `ParkingManager` and has fifteen methods. **"Manager" is the smell in the name:** name by what it does ([SRP](../../01-solid-principles/README.md#1-s--single-responsibility-principle-srp)).

**Naive design.** No transaction boundary. The spot is saved, then the ticket save fails (disk full, timeout):

```
PASS with a unit of work, a failure after the first save leaves no ghost-occupied spot (both adapters)
PASS WITHOUT a unit of work the same failure leaves a ghost-occupied spot (why the boundary exists)
```

* The second test asserts the bug: spot `S-1` stays occupied and no ticket exists for it

**Fix.** The use case owns the boundary through a `UnitOfWork` port. **Each adapter implements rollback its own way**: the in-memory one restores a snapshot, the file one restores the file as it was.

### Rules people get wrong

* **The boundary is the use case**
  * a repository cannot make *two* saves atomic, and the controller does not know which saves belong together
* Use cases take **domain values** (`LicensePlate`), not DTOs
  * so the REST controller and the queue consumer share one use case, and wire formats never leak inward
* **Side effects outside the store** (SMS, events) are not rolled back by the transaction
  * do them **after commit**, or through an outbox: a decision, left to the [design exercise](#design-exercise); **not built here**
* A use case that only forwards to a repository, with no rule and no second step, is a **pass-through**: delete the layer for that feature (see [what not to do](#what-not-to-do))
* This code is **single-threaded**; two cars racing for one spot is a different problem ([Phase 4](../../../README.md#phase-4-concurrency-thread-safety--state-synchronization))
* A use case **holds** its ports and `Clock` through its constructor ([composition](../../02-composition-over-inheritance/README.md)); tests pass a `ManualClock`, not `sleep`

> **Tradeoff (the ledger entry):** Use-case classes cost one class per intent and a transaction port; accepted because each flow has one obvious home and one place where "all or nothing" is decided.

---

## 6. Controller / API layer

**Definition.** The **driving adapter** for web-style input: **parse -> validate the shape -> map to domain values -> call one use case -> map the result -> translate failures into statuses**. No business rule is decided here.

```mermaid
sequenceDiagram
    participant C as Client
    participant API as ParkingController (api)
    participant UC as ParkVehicle (application)
    participant D as Spot, Ticket (domain)
    participant P as Repositories (port, adapter outside)
    C->>API: ParkRequest, plain strings
    API->>API: shape check, map to LicensePlate and VehicleType
    API->>UC: execute(plate, type)
    UC->>P: find open ticket, find free spot
    UC->>D: spot.occupy(), Ticket.issue()
    UC->>P: save spot, save ticket (one unit of work)
    UC-->>API: Ticket (entity)
    API-->>C: 201 ParkResponse, plain strings
```

**The non-obvious trigger.** The controller imports a repository, `if`s on domain state, returns an entity, catches `SQLException`, or **its unit test needs a database**.

**Naive design.** A fat controller that validates, loads, decides and serializes. Every new entry point re-implements all four.

**Fix.** Validation is **layered by what it needs to know**:

| Check | Example | Lives in | Result |
| :--- | :--- | :--- | :--- |
| **Shape**: present, parseable | plate missing, unknown `vehicleType` | controller | `400 invalid_request`, **all** problems listed at once |
| **Value**: a valid X | plate `!!` | domain value object | `400 invalid_value` |
| **State rule**: allowed now | exit a closed ticket | domain entity | `409 rule_violation` |
| **Needs a lookup**: exists, duplicate, capacity | lot full, already parked, unknown ticket | use case | `409 lot_full` / `409 already_parked` / `404 ticket_not_found` |
| **Unexpected** | disk unreadable | controller (last resort) | `500` generic; cause **logged, not returned** |

Every row appears in the [transcript](#worked-example-the-parking-lot-spine) or in the tests; the status and error format themselves are [Architecture 2](../02-api-contracts/README.md)'s business.

### Rules people get wrong

* **Do not copy the plate regex into the controller.** The controller checks "present"; the domain checks "valid"; one rule, one place, and the queue consumer gets it free
* **Never echo the exception text for unexpected errors**
  * the test throws `"/var/secret/path unreadable"` and asserts it is absent from the response
* **A second driving adapter is cheap when the use case is clean**
  * [QueueConsumer](java/src/parking/api/QueueConsumer.java) parses `ENTER|plate|type` and calls `ParkVehicle`
  * what "ack" means is the **adapter's** call: a redelivered `ENTER` becomes `ACK duplicate`, not a retry
* Controller tests need **no server and no database**: `ParkingController` returns an `ApiResponse(status, body)` and nothing else (no HTTP server was run; see the verification note)

> **Tradeoff (the ledger entry):** A thin controller costs a mapping step and an error table; accepted because transport, validation format and business rules each change on their own schedule.

---

## 7. DTOs vs domain entities

| | Domain entity / value | DTO |
| :--- | :--- | :--- |
| **Owner** | the business | the contract with a client |
| **Shape** | rich, rules, nested value objects | flat strings and numbers |
| **Changes when** | the rules change | the API changes (version it) |
| **Mutability** | guarded state | plain `record`, no behaviour |
| **Validated by** | itself, at construction | the controller, for shape only |

**The non-obvious trigger.** A new field on the entity shows up in the API response and nobody edited the controller. Or a client can send a field you never meant to accept.

**Naive design.** Serialise the entity, bind the request body onto the entity. [Run](java/smells/Main.java):

```
leak:    response of the entity = {plate=KA01AB1234, feeCents=2000, internalNote=waived by manager}
mass-assign: client body {plate, feeCents=0} bound onto the entity, fee is now 0
dto:     response = {plate=MH12XY9999}; the same body bound onto the request DTO sets only plate=MH12XY9999
```

**Fix.** One `record` per boundary shape ([Dtos](java/src/parking/api/Dtos.java)) and **plain mapping functions** ([Mapping](java/src/parking/api/Mapping.java)): input in, output out, no state. The contract is **pinned by a test** (`ExitResponse` has exactly the six fields the API promises).

| Direction | Where | What happens |
| :--- | :--- | :--- |
| in | `ParkingController.park` | `ParkRequest(String, String)` -> shape check -> `new LicensePlate(raw)` (the **domain** validates the format) + `Mapping.vehicleType(raw)` |
| out | `Mapping.parkResponse` | `Ticket` -> `ParkResponse` of strings (`TicketId.value()`, `Instant.toString()`) |
| out | `Mapping.exitResponse` | closed `Ticket` -> `ExitResponse`; the `Money` value object is flattened to `feeCents` |

### Rules people get wrong

* **Mapping lives in the API layer, never on the entity** (`ticket.toDto()` would make the domain import the API)
* **Two shapes are normally enough** (entity, DTO)
  * a third (the persistence row) appears **only** if the storage model really differs: it does for `FilePersistence` (a text row), and does not for the in-memory adapter
  * a DTO per layer, copied field by field, is [layers for their own sake](#what-not-to-do)
* A request DTO should hold **only what the client may set**
* Using an ORM entity as the domain entity is a **conscious trade**: fewer mapping classes, in exchange for framework imports in the domain (the allow-list above would reject it)
* Auto-mapping libraries hide the exact bug in the demo; if you use one, **pin the contract with a test**

> **Tradeoff (the ledger entry):** DTOs cost a record per shape and a mapping function; accepted because the wire contract and the domain model can then change without dragging each other.

---

## Interview payoff: point at the seam

When asked for a change, **name the seam, name what changes, name what does not, name the caveat**.

| They ask | The seam | Edited / added | Untouched | The honest caveat |
| :--- | :--- | :--- | :--- | :--- |
| **"Move to a real DB"** | `SpotRepository`, `TicketRepository`, `UnitOfWork` in `application/port/` | a new adapter in `infrastructure`; a factory method in `Wiring` | `domain/`, `application/`, `api/` | ids, isolation and **concurrency** (below) |
| **"Add a REST API"** | the use-case classes' public methods | a driving adapter in `api` (the framework glue) | domain, application, infrastructure | `ParkingController` is transport-agnostic; **no HTTP server was run** |
| **"Add a queue (inbound)"** | the same use cases | `QueueConsumer` (ran) | domain, application, infrastructure | delivery is at-least-once: the adapter decides what a duplicate means |
| **"Publish an event / send an SMS"** | a **new outbound port** owned by the application | the port, an adapter, one call in the use case | domain | before or after commit? **not built here** |
| **"Weekend pricing"** | `Tariff` | domain only | everything else | an OCP question ([SOLID](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp)) |
| **"Rename a JSON field"** | `Dtos`, `Mapping` | `api` only | domain, application | versioning: Architecture 2 |

* **Evidence for row 1 is a file, not a database.** The scripted day gives byte-identical transcripts on the in-memory and file adapters, and the file adapter survives a JVM restart. **No JDBC code was written or run**
* **A real database changes more than the adapter**, and an honest answer says so
  * **concurrency:** two cars arriving for the last spot. "Find a free spot, then occupy it" is two steps; a real store needs a lock, a unique constraint or a version check. That may **change the port** (an atomic "claim a free spot") because the old one assumed a single thread
  * **ids** come from a sequence or UUID instead of a counter
  * **the unit of work** becomes `BEGIN`/`COMMIT` with a real isolation level
  * **query cost and indexes** are [Architecture 1](../01-schema-design/README.md)'s business
* The 20-second answer: *"Persistence sits behind a repository interface owned by the application layer. I'd add a Postgres adapter and change the wiring. Domain and use cases don't change. The thing I'd design carefully is claiming a spot atomically, because that's where the in-memory version hides a race."*

---

## What not to do

| Smell | Why it hurts | Detect it by | Shown by |
| :--- | :--- | :--- | :--- |
| **Anemic domain model** | rules live in services; each new entry point re-implements them | entities are getters and setters; services full of `if (x.getY() ...)` | [run](java/smells/Main.java) |
| **Entity on the wire** (ORM entity as response or request) | schema change = API change; internal fields leak; clients set fields they should not | an entity class imported by a controller | [run](java/smells/Main.java) |
| **Repository returning DTOs or rows** | an inner layer now knows a shape owned by an outer concern | repository return types end in `Dto` or `Row` | advice, not run |
| **Domain object calling a repository** | the entity cannot be used or tested without storage | `ticketRepo` as a field of an entity | advice (see the Phase 2 note in the verification section) |
| **Layers for their own sake** | `ParkingService.park -> ParkingManager.park -> ParkingDao.park`: three classes, one signature, no boundary | a class where every method is one delegating line | advice, not run |
| **Interface per class** (`FooImpl` with one implementation) | indirection without a seam | an interface nobody fakes and nobody implements twice | advice, not run |

* **The test for every interface:** *is there a second real implementation, or a fake someone actually uses?* If not, you have bought indirection and no seam ([SOLID's DIP rule](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip): invert only at volatile boundaries)
* **Delete a layer when it adds nothing.** Pure CRUD with no rules does not need a domain layer; that is the vertical-slice argument in [section 2](#2-five-styles-one-rule)

---

## Worked example: the parking lot spine

```
java/
├── src/parking/
│   ├── domain/          Spot, Ticket, LicensePlate, Money, Tariff, SpotId, TicketId, VehicleType, DomainException
│   ├── application/     ParkVehicle, ExitVehicle, UseCaseException
│   │   └── port/        SpotRepository, TicketRepository, TicketIdGenerator, UnitOfWork
│   ├── infrastructure/  InMemoryPersistence, FilePersistence, ManualClock
│   ├── api/             ParkingController, QueueConsumer, Dtos, Mapping, ApiResponse
│   └── bootstrap/       Wiring (the only place that names adapters), Demo, Main
├── test/parking/        AllTests, Check
├── scripts/             build.sh, CheckDependencyRule.java, check-bytecode-deps.sh, prove-checks-catch-violations.sh, run-demo.sh, check-all.sh
└── smells/Main.java     anemic model, entity on the wire
```

```mermaid
flowchart LR
    BOOT["bootstrap"]
    API["api"]
    INFRA["infrastructure"]
    APP["application"]
    DOM["domain"]
    BOOT --> API
    BOOT --> INFRA
    BOOT --> APP
    BOOT --> DOM
    API --> APP
    API --> DOM
    INFRA --> APP
    INFRA --> DOM
    APP --> DOM
```

That diagram is the scan's printed edges, drawn.

### One application, two adapters

[run-demo.sh](java/scripts/run-demo.sh) runs the same scripted day through the real controller and queue adapter:

```
park  ka01ab1234 car   -> 201 ParkResponse[ticketId=T-1, spotId=S-1, plate=KA01AB1234, ...]
park  KA01AB1234 CAR   -> 409 ErrorResponse[code=already_parked, ...]
park  DL3CAB0001 CAR   -> 409 ErrorResponse[code=lot_full, message=no free spot for CAR, ...]
park  (blank) (blank)  -> 400 ErrorResponse[code=invalid_request, ... details=[plate is required, vehicleType is required]]
park  '!!' CAR         -> 400 ErrorResponse[code=invalid_value, message=plate must be 4-10 letters or digits: '!!', ...]
exit  T-1 after 125min -> 200 ExitResponse[... exitedAt=2026-01-01T11:05:00Z, feeCents=6000]
exit  T-1 again        -> 409 ErrorResponse[code=rule_violation, message=ticket T-1 is already closed, ...]
exit  T-99             -> 404 ErrorResponse[code=ticket_not_found, ...]
queue ENTER|KA02ZZ0002|BIKE -> ACK T-4
queue (redelivered)         -> ACK duplicate

-- same day, file adapter: diff against the in-memory transcript
IDENTICAL (15 lines). Nothing in domain/ or application/ changed between the two runs.
```

* `ParkVehicle`, `ExitVehicle`, the controller and every entity are the **same compiled classes** in both runs; only the `Wiring` call differs (`Wiring.inMemory()` or `Wiring.fileBacked(path)`)
* The 125-minute stay costs **3 hours** (part hours round up): 3 hours x 20.00 = 60.00 (6000 cents), a rule that lives in `Tariff` and was never in the controller
* The tests run the **same repository contract** on both adapters, plus the failing aliasing fake and the ghost-spot rollback case: **16 passed, 0 failed**
* **Restart test** (the file adapter stands in for "real persistence"; ids are random, so yours will differ):

```
JVM 1, file store:    ApiResponse[status=201, body=ParkResponse[ticketId=T-b1540350, spotId=S-1, plate=KA01AB1234, ...]]
JVM 2, file store:    ApiResponse[status=200, body=ExitResponse[ticketId=T-b1540350, ..., feeCents=2000]]
JVM 3, memory store:  ApiResponse[status=404, body=ErrorResponse[code=ticket_not_found, ...]]
```

* **What the file adapter is not:** single writer, no isolation, whole file re-read per call. It exists to prove the seam, not to be a database

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** The parking lot gets four requirements in one sprint:
* **(a)** tickets stored in Postgres
* **(b)** a gate controller publishes `VehicleEntered` on a queue; the lot publishes `TicketClosed` for billing
* **(c)** the exit flow sends the receipt by SMS or email, the driver's choice
* **(d)** finance wants a daily revenue CSV straight from the data

1. **Draw the boundaries.** Boxes for domain, application, infrastructure, api. Place every new class from (a) to (d) in one. Mark each arrow that crosses a boundary and say **which side owns the interface**.
2. **Name the interfaces.** For each: name, owning layer, one method signature. Label each **driving** (inbound) or **driven** (outbound).
3. **(c) is a transaction question.** Does the receipt go inside `ExitVehicle`'s unit of work or after it? If the SMS provider is down, what does the driver see and what does the database hold? Write a four-line ADR.
4. **(d) is a repository question.** Do you add `findAllClosedBetween(...)` to `TicketRepository`, or create a separate query port? What does your answer say about **who a repository is for**?
5. **Count the diff for (a).** List the files you would edit and the files that must stay untouched. Name the **one test** that proves the swap is safe (it already exists in this module).

**Why this exercise matters.** In an interview the first design usually works; the follow-up is where the marks are. Saying "that is a new adapter behind the port, and these three packages do not change" is the skill; being able to say *which caveat* breaks that sentence is the senior version.

---

## Sources

Recorded for orientation. **None of these were fetched during this rewrite** (see Verification note). Links are reused from the [Phase 5 resources](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture); lengths and view counts are deliberately not repeated, because they were not re-checked.

| Resource | Use it for (per the parent README) |
| :--- | :--- |
| [Drawing Boxes: Hexagonal, Onion & Clean Architecture](https://www.youtube.com/watch?v=JubdZIdLQ4M) | the three variants contrasted in one diagram; start here |
| [Amichai Mantinband: Understand Clean Architecture in 7 Minutes](https://www.youtube.com/watch?v=1OLSE6tX71Y) | the dependency rule and layer responsibilities |
| [Alex Hyett: Hexagonal Architecture: What You Need To Know](https://www.youtube.com/watch?v=bDWApqAUjEI) | ports and adapters framing |
| [Robert C. Martin: Clean Architecture and Design](https://www.youtube.com/watch?v=Nsjsiz2A9mg) | the original argument |
| [CodeOpinion: Vertical Slice Architecture, not Layers!](https://www.youtube.com/watch?v=L2Wnq0ChAIA) | the counter-argument in section 2 |
| [Daniel Smidstrup: Controller-Service-Repository in Spring Boot](https://www.youtube.com/watch?v=D44si7o4ndg) | the three-layer split, with code |
| [Patrick God: The Repository Pattern Explained](https://www.youtube.com/watch?v=Wiy54682d1w) | storage abstraction with code |
| [Java Guides: Understanding the DTO Pattern in 4 Minutes](https://www.youtube.com/watch?v=MAIkC9KctVw) | DTO vs entity |
| [CodeSnippet: Layered Architecture in Spring Boot](https://www.youtube.com/watch?v=Kzrm-BdLckE) | a longer walkthrough of the same stack |

* Books and articles, **cited from memory, no URLs, verify before quoting**
  * Martin, *Clean Architecture* (2017), and his earlier "The Clean Architecture" post (2012): the Dependency Rule
  * Cockburn, "Hexagonal architecture" (2005): ports and adapters
  * Palermo, "The Onion Architecture" (2008)
  * Evans, *Domain-Driven Design* (2003): entities, value objects, aggregates, repositories
  * Fowler, *Patterns of Enterprise Application Architecture* (2002), and the "Anemic Domain Model" article (2003)
  * Bogard, "Vertical Slice Architecture" (c. 2018): the name for the slice argument

---

**Verification note:** Status **🟡 written**. This is a module-only rewrite: no sources were fetched and no memory-less verifier rounds were run.

* **Run** (macOS, JDK 17.0.21, `scripts/check-all.sh`, all 8 steps passed)
  * every source file, test and script compiles with `-Xlint:all -Werror`; the domain compiles alone, then each ring with only its inner rings on the classpath
  * the source scan (27 files) and the jdeps check pass on the real tree; both are shown **failing** on planted violations in a copy
  * 16 tests pass: domain rules, the repository contract on both adapters, the aliasing fake being caught, rollback with and without a unit of work, controller mapping, the queue adapter
  * the scripted day gives identical transcripts on both adapters; the file adapter survives a JVM restart
  * the tests were also run against three deliberate breakages in a scratch copy (aliasing, no rollback, double close allowed); each was caught
* **Not run:** an HTTP server or any web framework; JDBC or a real database; concurrent callers (the code is single-threaded and says so); ArchUnit or Java modules; Maven or Gradle; any JDK other than 17; Linux or Windows
* **Refinements to the parent README's Phase 5 description**
  * "Layered / Onion Architecture" is one bullet, but the two have **opposite dependency directions**: classic layered points down at data access; only onion, hexagonal and clean satisfy the Dependency Rule
  * in the diagram, the dotted `Repository -.implemented by.-> InMemoryRepository` arrow reads as the interface depending on its implementation; the **import** runs from the implementation to the interface (flip it, or label it "implements")
  * "defined in the domain" is one valid convention (onion/DDD); clean and hexagonal put the port in the application layer. This module uses the application layer and explains both
  * "Controller: parameter validation" covers **shape** only; value and state rules belong to the domain and use case, or they get duplicated
  * "Service / Manager: business logic workflows" invites an anemic domain; the rules sit on entities and the service orchestrates and owns the transaction. "Manager" is a naming smell
  * "In-memory `Map` / `ConcurrentHashMap`" is fine only with copy-in/copy-out; otherwise the fake aliases entities (the contract test shows it)
  * "only the implementation changes" is true **if the port was not shaped by the old store**; atomically claiming a spot under concurrency may change it
  * the Phase 2 sequence diagram has `ParkingLot` calling `TicketRepository.createTicket(...)`: a domain object calling a repository, and a repository that constructs. This module's design has the use case load and save and the entity issue itself. **Not edited here**; that section is outside this module
* Out of scope: C++, Go and Python ports; an HTTP server; the persistence schema ([Architecture 1](../01-schema-design/README.md)) and the contract details ([Architecture 2](../02-api-contracts/README.md))

**Previous module:** [Architecture 2 · API Contracts](../02-api-contracts/README.md): the contract this layering carries.

**Next:** [Phase 6 — The 7-Step LLD Interview Execution Blueprint](../../../README.md#phase-6-the-7-step-lld-interview-execution-blueprint): using the seam under a 45-minute clock.
