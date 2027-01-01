# Phase 5 · Architecture 1: Schema Design

> **Module question:** Which facts does the system store, where does each fact live exactly once, and what stops the data from ever contradicting itself?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger
> **Domain spine:** The parking lot (lots, floors, spots, vehicles, tickets, payments), the same running example as the [OOP module](../../00-oop-foundations/README.md) and the [SOLID module](../../01-solid-principles/README.md).
> **Language:** SQL on SQLite 3.51, driven by Python 3's `sqlite3` (needs SQLite ≥ 3.37 for `STRICT`). Java 17 for the in-memory indexing section.

This is the first of three modules behind **Phase 5** of the [LLD coursework](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture). It reuses the OOP ideas instead of re-explaining them: the [lifetime test](../../00-oop-foundations/README.md#the-lifetime-test) becomes `ON DELETE` rules, and [encapsulation](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation) becomes constraints.

**Runnable code** sits beside this file. Every behavioural claim below is a `check(...)` line in one of them.

| Section | Demonstrated in |
| :--- | :--- |
| 1 Cardinality, 2 Keys | [demo.py](demo.py) sections `[1]`, `[2]`, on [schema.sql](schema.sql) |
| 3 Normalisation (anomalies, BCNF) | [demo.py](demo.py) `[3a]`–`[3c]`, on [normalisation.sql](normalisation.sql) |
| 4 Denormalisation | [demo.py](demo.py) `[4]`; triggers at the bottom of [schema.sql](schema.sql) |
| 5 Constraints, `ON DELETE`, SQLite traps | [demo.py](demo.py) `[5]` |
| 6 Indexes | [demo.py](demo.py) `[6]`, on [indexes.sql](indexes.sql) |
| 7 Inheritance mapping | [demo.py](demo.py) `[7]` |
| 8 In-memory indexing | [java/](java/Main.java) |

```bash
python3 -I demo.py                                   # 79 checks, ~0.3 s
cd java && javac -d out *.java && java -cp out Main  # 16 checks, ~4 s (JDK 17)
```

---

## Contents

1. [Opening scene](#opening-scene--the-spot-that-held-two-cars)
2. [Entities, relationships and cardinality](#1-entities-relationships-and-cardinality)
3. [Keys: surrogate vs natural](#2-keys-surrogate-vs-natural)
4. [Normalisation: 1NF to BCNF](#3-normalisation-1nf-to-bcnf)
5. [Denormalising on purpose](#4-denormalising-on-purpose)
6. [Constraints are the schema's invariants](#5-constraints-are-the-schemas-invariants)
7. [Indexes](#6-indexes)
8. [From the OOP model to tables](#7-from-the-oop-model-to-tables)
9. [In-memory indexing](#8-in-memory-indexing)
10. [SQL or NoSQL: what changes if](#9-sql-or-nosql-what-changes-if)
11. [Worked example: the parking-lot schema](#worked-example-the-parking-lot-schema)
12. [Design exercise](#design-exercise)
13. [Sources](#sources)

---

## Opening scene — the spot that held two cars

Two entry gates. Both ask the app "is spot 42 free?" and both hear "yes", a millisecond apart. Both write a ticket for it. The table has no rule against that, so it accepts both, and two cars are waved towards one spot.

The next week an audit finds a second problem: one customer has two phone numbers across her tickets. The phone was copied onto every ticket, and a support agent updated only the open one.

Nothing crashed. The "check first, then insert" code was correct for one request at a time. The data was simply **allowed** to contradict itself.

> **Failure mode (the module in one line):** letting the schema permit states the domain forbids: a fact stored twice, or a rule kept only in application code.

---

## 1. Entities, relationships and cardinality

**Definition.**
* **Entity**: a thing the system remembers, with its own identity → a table
* **Relationship**: one entity refers to another → a foreign key (FK)
* **Cardinality**: how many on each side → where the FK lives, and whether it carries `UNIQUE`

```mermaid
erDiagram
    LOT ||--o{ FLOOR : "has (CASCADE)"
    FLOOR ||--o{ SPOT : "has (CASCADE)"
    SPOT_TYPE ||--o{ SPOT : "classifies"
    VEHICLE ||--o{ TICKET : "parks under (RESTRICT)"
    SPOT ||--o{ TICKET : "hosts (RESTRICT)"
    TICKET ||--o{ PAYMENT : "settled by (RESTRICT)"
    VEHICLE ||--o| SEASON_PASS : "may hold (CASCADE)"
    VEHICLE |o--o{ SPOT : "reserved for (SET NULL)"
    LOT {
        int lot_id PK
        text name UK
    }
    FLOOR {
        int floor_id PK
        int lot_id FK
        int floor_no
        int occupied_count "denormalised"
    }
    SPOT_TYPE {
        text spot_type PK
        int hourly_rate_cents
    }
    SPOT {
        int spot_id PK
        int floor_id FK
        int spot_no
        text spot_type FK
        real charger_kw "EV only"
        int reserved_for_vehicle_id FK "nullable"
    }
    VEHICLE {
        int vehicle_id PK
        text plate UK
        text vehicle_type
    }
    TICKET {
        int ticket_id PK
        int vehicle_id FK
        int spot_id FK
        text entry_ts
        text exit_ts "NULL while open"
        int rate_cents_applied "snapshot"
    }
    PAYMENT {
        int payment_id PK
        int ticket_id FK
        text method
    }
    SEASON_PASS {
        int pass_id PK
        int vehicle_id FK "UNIQUE"
    }
```

| Cardinality | SQL shape | Parking example |
| :--- | :--- | :--- |
| 1:N | FK on the **N** side (the child holds the parent's id) | floor → spots |
| 1:1 (or 0..1) | FK **plus `UNIQUE`** on the FK column | vehicle → season pass |
| M:N | its **own table** holding both FKs, plus the relationship's attributes | vehicle ↔ spot over time = **ticket** |

**Smell (the non-obvious trigger).**
* A relationship that has attributes of its own ("since when?", "at what rate?") is not a line, it is an **entity**
* Two columns that both say who is parked where (`spot.vehicle_id` and `vehicle.spot_id`) are one fact stored twice

**Naive → fix.** Store "who is parked where" on both sides and they drift. Store it once, as a `ticket` row; occupancy is *derived* from open tickets.

**Rules people get wrong.**
* **An FK enforces the "one" side, never "at least one" on the many side**
  * a lot with zero floors is accepted (checked in `[1]`)
  * so draw `||--o{`, not `||--|{`; "at least one floor" needs application code or a trigger
* 1:1 without `UNIQUE` is silently 1:N (checked)
  * with it, a second pass for the same vehicle is rejected, and a vehicle with no pass is still fine (checked)
* The ER diagram is the class diagram with the methods removed and the cardinalities added
  * `Ticket --> Vehicle` and `Ticket --> ParkingSpot` on a class diagram are exactly the two FKs on `ticket`
* A list of ids in one column is an M:N in disguise → [section 3](#3-normalisation-1nf-to-bcnf)

> **Tradeoff (the ledger entry):** Modelling costs a diagram and an early argument about cardinalities; accepted because a wrong cardinality is a data migration later, while a wrong method name is a refactor.

---

## 2. Keys: surrogate vs natural

**Definition.** A key is the column set that identifies a row. **Natural** keys come from the domain (the plate). **Surrogate** keys are invented (`vehicle_id INTEGER`).

| | Natural key (`plate`) | Surrogate key (`vehicle_id`) |
| :--- | :--- | :--- |
| Stability | as stable as the real world | never changes, means nothing |
| Correcting a value | rewrites every referencing row | one row |
| Duplicates | prevented by the key itself | prevented only if you add `UNIQUE` |
| Readability in joins and logs | meaningful | opaque |

**Smell.** A natural key that "never changes" but is typed by a person or read by a camera. Ask: **who can correct this value, and how many rows point at it?**

**Naive.** `plate` as the primary key. The gate camera reads `KA01A81234` instead of `KA01AB1234`.
* Fixing it is **refused** while tickets reference it (checked)
* With `ON UPDATE CASCADE` it works, by rewriting every child row (3 here; in production, every table and every other system holding a copy)

**Fix.** Surrogate primary key **and** `UNIQUE` on the natural key ([schema.sql](schema.sql)):

```sql
CREATE TABLE vehicle (
  vehicle_id INTEGER PRIMARY KEY,
  plate      TEXT NOT NULL UNIQUE CHECK (plate = upper(plate) AND length(plate) BETWEEN 4 AND 12),
  ...
```

* The same correction now touches **exactly one row**, and the tickets still point at the vehicle (checked)

**Rules people get wrong.**
* **A surrogate key adds to the natural key; it does not replace it**
  * without `UNIQUE(plate)` the same plate gets two identities (checked), and "one open ticket per vehicle" stops meaning one car
* `UNIQUE` compares bytes, so `ka01ab1234` and `KA01AB1234` are different
  * force one canonical form: the `CHECK` above rejects lower case (checked)
* Composite natural keys still belong in the schema: `UNIQUE (floor_id, spot_no)` is the natural key of a spot
* **SQLite-specific:** `INTEGER PRIMARY KEY` is the row id, and the id of a deleted *last* row is handed out again (checked)
  * `AUTOINCREMENT` prevents reuse; matters if ids leave the system as ticket numbers
* Adding a surrogate key makes every table trivially 2NF (a single-column key has no "part of the key"), so old partial dependencies reappear as transitive ones → [section 3](#3-normalisation-1nf-to-bcnf)

<details>
<summary><b>Other engines</b> (from memory, <b>not run here</b>)</summary>

* Auto-numbering is spelled differently: `GENERATED ... AS IDENTITY` in Postgres, `AUTO_INCREMENT` in MySQL
* Random UUID keys vs sequential integers is a locality-and-size tradeoff; treat as judgement, not tested

</details>

> **Tradeoff (the ledger entry):** A surrogate key costs an extra column, a second unique index, and opaque ids in logs; accepted because a key that never changes means foreign keys are never rewritten.

---

## 3. Normalisation: 1NF to BCNF

**Definition.** Arrange columns so **each fact is stored once**, driven by **functional dependencies** (FD): `A → B` means "knowing A, you know B". An *anomaly* is what goes wrong when a fact is stored twice.

| Form | Rule | It is violated when | Parking example |
| :-: | :--- | :--- | :--- |
| **1NF** | atomic values, no repeating groups | a list sits in one cell | `payment_methods = 'CARD,UPI'` |
| **2NF** | no column depends on **part** of a composite key | `plate → owner` while the key is `(plate, entry_ts)` | owner copied onto every stay |
| **3NF** | no column depends on **another non-key column** | `spot_id → spot_type → rate` | rate copied onto every stay |
| **BCNF** | every determinant is a key | `attendant → floor` but `attendant` is not a key | shift roster |

The usual mnemonic: every column depends on *the key, the whole key, and nothing but the key*.

**The flat table** (`flat_record` in [normalisation.sql](normalisation.sql)), key `(plate, entry_ts)`, with owner, spot, floor, type and rate on every row:

| Anomaly | Flat table (checked in `[3b]`) | After the split |
| :--- | :--- | :--- |
| **Update** | change the phone on the open ticket only → the plate has **2** phones; raise the COMPACT rate via spot 11 only → COMPACT has **2** rates | one row each, one answer |
| **Insert** | a new EV spot cannot be recorded until a car parks there | the spot row stands alone |
| **Delete** | erasing Ravi's tickets also erases the **only** record that spot 21 is LARGE at 6000 | spot and rate untouched |

* The fix is four tables, each keyed by an FD's left side: `vehicle(plate)`, `spot(spot_id)`, `spot_type(spot_type)`, `stay(plate, entry_ts)`
* **Lossless**: joining them back gives exactly the original 6 rows (checked, `EXCEPT` both ways is empty)

**Smell (the non-obvious trigger).**
* "Support updated it but the report still shows the old value": two copies of one fact
* A `WHERE x LIKE '%…%'` over a column that holds several values (1NF): `LIKE '%CARD%'` also matches `GIFTCARD` (checked)

### BCNF, and the dependency it can lose

Rules for a shift roster: one attendant per floor per shift; an attendant always works one floor. Keys: `(floor_no, shift)` and `(attendant, shift)`. `attendant → floor_no` is not a key, so it is 3NF but **not BCNF**.

| Design | Ravi on two floors? | Two attendants on floor 2, same shift? |
| :--- | :--- | :--- |
| **A** one table (3NF) | **accepted** (bad) | rejected |
| **B** textbook BCNF split (`attendant`, `roster`) | rejected | **accepted** (bad: that FD has no home) |
| **C** B + `UNIQUE(floor_no, shift)` + composite FK `(attendant, floor_no)` | rejected | rejected |

**Rules people get wrong.**
* **Start from the FDs, not from the tables**
  * a normal form is a check on dependencies you wrote down from the requirements
  * "split until it feels clean" is not normalisation
* **2NF can only be violated when the key is composite**; with a surrogate key `plate → owner` shows up as a 3NF violation (`ticket_id → plate → owner`)
* Splits must be lossless: always join back and compare
* **BCNF can lose a dependency** (design B); the textbook result is that 3NF always allows a lossless, dependency-preserving split and BCNF does not (not re-proved here). Design C is the pragmatic repair
* One fact, one place to change is the SRP instinct ([SOLID](../../01-solid-principles/README.md#1-s--single-responsibility-principle-srp)) applied to data
* The goal is **no anomalies**, not the highest form. 4NF and 5NF are out of scope (the Decomplexify video in [Sources](#sources) goes to 5NF)

> **Tradeoff (the ledger entry):** Normalising costs more tables and joins; accepted because each fact is stored once, so it cannot contradict itself.

---

## 4. Denormalising on purpose

**Definition.** Storing a derivable or duplicated value so a read is cheaper, and **taking over the job of keeping it true**.

**First ask whether it is really a copy:**

| If the source changes later, should this value change too? | Then it is a... |
| :--- | :--- |
| **No**: it records what was true at the time | **snapshot**, a different fact. `ticket.rate_cents_applied` (checked: raising the rate leaves a closed ticket at 3000) |
| **Yes** | **denormalisation**; you now own the sync. `floor.occupied_count` |

**Smell.** A **measured** hot read that must aggregate (an entrance display polling "free spots?"). "Joins look scary" is not a measurement.

**Naive.**
* Copy `owner_phone` onto the ticket "to save a join": never measured, and it is the update anomaly from section 3
* Or the reverse: recount on every poll, forever, without ever measuring

**Fix** (in [schema.sql](schema.sql)): one column, three triggers (ticket opened, closed, deleted), and a **reconcile query** that compares the column with the truth.

* Cost, seen in `[4]`
  * one open = **2** row changes (ticket + counter), not 1
  * a write path no trigger covers (moving an open ticket to another floor) makes the counter **drift on both floors**, and the reconcile query catches it
  * recomputing from the open tickets repairs it, because the source of truth stayed normalised
* **Honest finding:** on this data the denormalisation is **not justified**
  * the plain `COUNT` already runs off the partial index: **582** VM steps vs **10** for the counter, at 80 spots per floor
  * it is in the schema to show the mechanics and costs; keep one like it only when *your* measurement says so

**Rules people get wrong.**
* The source of truth stays normalised; the copy is derived and rebuildable
* **Name the single writer** of the copy (triggers or one service method), and ship the reconcile query as a test or a job
* Try the cheaper options first: an index, a covering index ([section 6](#6-indexes)), a cache

> **Tradeoff (the ledger entry):** Denormalising costs write amplification, drift risk and a trigger list that grows with every new write path; accepted only for a measured hot read, with a reconcile query shipped alongside.

---

## 5. Constraints are the schema's invariants

Same idea as [OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation): the `setWeight` guard puts a rule in **one** place. A class guards writes **that go through the class**. A constraint guards writes **that go through anything**: a second service, a migration script, hand-typed SQL.

| Constraint | States | OOP twin | Parking example |
| :--- | :--- | :--- | :--- |
| `NOT NULL` | the field is always present | required constructor argument | `ticket.vehicle_id` |
| `UNIQUE` | no two rows alike on these columns | identity | `plate`; `(floor_id, spot_no)` |
| `CHECK` | a rule about one row | the guard in the setter | `exit_ts > entry_ts`; EV spot ⇔ `charger_kw` set |
| `FOREIGN KEY` | a reference never dangles; what happens on delete | the lifetime test | `ticket → spot` |

**Keep both layers**: application code validates for friendly errors; the schema is the backstop nobody can bypass.

### The double-booking story

* **Smell:** "SELECT to see if free, then INSERT" in application code
* **Naive:** both gates saw "free", and 2 open tickets now exist for spot 42 (checked; the demo replays the *order* of events on one connection, it is not a multi-thread test)
* **Fix:** a **partial unique index**, so history stays unrestricted

```sql
CREATE UNIQUE INDEX ticket_one_open_per_spot    ON ticket(spot_id)    WHERE exit_ts IS NULL;
CREATE UNIQUE INDEX ticket_one_open_per_vehicle ON ticket(vehicle_id) WHERE exit_ts IS NULL;
```

* The second gate's insert fails; after exit the spot can be taken again; one car cannot be inside twice (all checked)
* The thread-level version of the same race is the subject of the concurrency modules

### Lifetime test → `ON DELETE`

The [OOP lifetime test](../../00-oop-foundations/README.md#the-lifetime-test) ("if the whole is deleted, does the part go with it?") decides the delete rule:

| OOP verdict | SQL shape | `ON DELETE` | Parking example | Checked |
| :--- | :--- | :--- | :--- | :--- |
| **Composition** (part dies with whole) | `NOT NULL` FK | `CASCADE` | lot → floor → spot | deleting a lot with no history removes floors and spots |
| **Aggregation** (part outlives whole) | **nullable** FK | `SET NULL` | `spot.reserved_for_vehicle_id` | deleting the vehicle clears the reservation; the spot survives |
| **Association we must keep** | `NOT NULL` FK | `RESTRICT` | ticket → vehicle, ticket → spot, payment → ticket | deleting a vehicle with history is refused |
| **Dependency** | no column at all | n/a | `PaymentService.pay(Ticket)` | n/a |

* **The lifetime test says whether the part may exist alone; for audit records also ask "may the whole ever be deleted?"**
  * `payment → ticket` is "owned" but `RESTRICT`: money is never silently deleted
* A `CASCADE` chain is stopped by a `RESTRICT` further down: deleting a lot that has tickets **fails as a whole** and removes nothing (checked)

### SQLite traps (each checked in `[5]`)

| Trap | What happens | Guard |
| :--- | :--- | :--- |
| Foreign keys are **off by default**, per connection | an orphan row is accepted | `PRAGMA foreign_keys = ON` on every connection; it is silently ignored inside a transaction |
| Type affinity is advisory | an `INTEGER` column stores the text `'free'` | `STRICT` tables (≥ 3.37) |
| A non-STRICT `PRIMARY KEY` may be `NULL` | `NULL` accepted in a `TEXT PRIMARY KEY` | declare `NOT NULL`, or `STRICT` |
| `CHECK` passes when the expression is `NULL` | `CHECK (x >= 0)` accepts `NULL` | pair with `NOT NULL` |
| `UNIQUE` allows many `NULL`s | two `NULL`s both fit | `NOT NULL`, or a partial index |
| No date type | store ISO-8601 text; `CHECK (datetime(x) = x)` keeps it canonical and sortable | as in `ticket` |
| A `CHECK` cannot be altered in place | `ALTER ... DROP CONSTRAINT` is a syntax error; rebuild the table | open sets get a lookup table, closed sets a `CHECK` |

* Lookup table vs `CHECK` list is the **open/closed** decision from [SOLID OCP](../../01-solid-principles/README.md#2-o--openclosed-principle-ocp): `spot_type` carries a rate, so a new type is an `INSERT`; `vehicle_type` is a closed list with no attributes

**What a declarative constraint cannot say** (so it lives in a trigger, a transaction, or code):
* "at least one child" ([section 1](#1-entities-relationships-and-cardinality))
* two **time ranges must not overlap**, the hotel-booking `DateRange` from [OOP problem 1](../../00-oop-foundations/problems/01_hotel_booking.md); a plain `UNIQUE` cannot express it (I found no declarative form in SQLite; not exhaustively checked)

<details>
<summary><b>Other engines</b> (from memory, <b>not run here</b>)</summary>

* Postgres has partial indexes too; I believe MySQL does not (unverified)
* Postgres has real date types and enforces foreign keys always; MySQL/InnoDB enforces them too
* Postgres has "exclusion constraints" aimed at overlapping ranges (unverified)

</details>

> **Tradeoff (the ledger entry):** Constraints cost a check on every write and a rejected-write path to handle; accepted because they are the only guard that every writer must pass through.

---

## 6. Indexes

**Definition.** An index is a **sorted second copy of some columns, pointing back at the rows**, so the engine can *seek* instead of *scan*. SQLite uses B-trees; a `UNIQUE` constraint creates one for free.

**Smell (the non-obvious trigger).**
* `EXPLAIN QUERY PLAN` says `SCAN` on a table that will grow
* **A parent `DELETE` is slow because the child's FK column has no index** (the engine scans the child to check it)

**Evidence** (20,300 tickets, 300 open; "steps" = SQLite VM instructions, a deterministic work count, **not** wall time):

| Query | Plan | Steps |
| :--- | :--- | :--- |
| tickets of a vehicle, no index | `SCAN ticket` | 61,101 |
| …add `AND exit_ts IS NULL` | `SEARCH ... USING INDEX ticket_one_open_per_vehicle (vehicle_id=?)` | n/a |
| tickets of a vehicle, `ticket_vehicle_idx` | `SEARCH ... USING INDEX ticket_vehicle_idx (vehicle_id=?)` | **276** |
| `DELETE` a vehicle with no tickets, FK column unindexed | scans `ticket` | 144,959 |
| …same, `ticket_vehicle_idx` present | seeks | **2,866** |

* A **partial index** serves only queries whose `WHERE` implies its predicate: plain `WHERE vehicle_id = ?` cannot use `ticket_one_open_per_vehicle`

### Composite order

Query: spot 17's tickets in a time window (about a third of the table).

| Index | Plan | Steps |
| :--- | :--- | :--- |
| `(spot_id, entry_ts)` | `SEARCH (spot_id=? AND entry_ts>? AND entry_ts<?)` | **188** |
| `(entry_ts, spot_id)`, forced | `SEARCH (entry_ts>? AND entry_ts<?)`, then filters `spot_id` row by row | 34,704 |

* **Equality columns first, the range column last**
* **Leftmost prefix**: `(spot_id, entry_ts)` serves `WHERE spot_id = ?` and `spot_id = ? AND entry_ts ...`, but `WHERE entry_ts >= ?` alone is a `SCAN` (checked on a database that was never `ANALYZE`d; I did not test SQLite's skip-scan)

### Covering

* `SELECT spot_id, entry_ts ... WHERE spot_id = ?` → `USING COVERING INDEX`: the table rows are never read
* `SELECT *` on the same predicate → plain `USING INDEX`

### Things that silently defeat an index (all checked)

| Query | Plan | Fix |
| :--- | :--- | :--- |
| `WHERE substr(entry_ts,1,10) = '2026-11-05'` | `SCAN` | `entry_ts >= '2026-11-05 00:00:00' AND entry_ts < '2026-11-06 00:00:00'` → `SEARCH` |
| `WHERE plate LIKE 'KA0000%'` | `SCAN ... COVERING INDEX` (no seek; I believe because SQLite's `LIKE` is case-insensitive by default, not tested) | `plate >= 'KA0000' AND plate < 'KA0001'` → `SEARCH` |

* The second row is the SQL version of the **prefix index** in [section 8](#8-in-memory-indexing)

**Cost.** Two secondary indexes grew the in-memory database from **1,323,008 B to 2,142,208 B (+61%)**. Every write must also update every index; I did **not** time that.

**Rules people get wrong.**
* **Index the query, not the column**: add one when a plan shows `SCAN` for a real query, drop it when no plan uses it ([indexes.sql](indexes.sql) is applied only after the evidence)
* **FK columns are not indexed for you in SQLite** (checked above)
* An index you cannot name a query for is pure cost

<details>
<summary><b>Other engines</b> (from memory, <b>not run here</b>)</summary>

* I believe MySQL/InnoDB creates an index on a foreign-key column automatically and Postgres does not; check before relying on it

</details>

> **Tradeoff (the ledger entry):** Each index costs space and work on every write; accepted per query, only after a plan shows a scan for something that runs often.

---

## 7. From the OOP model to tables

| OOP idea | Schema |
| :--- | :--- |
| Class / object / field | table / row / column |
| Field with an invariant | `NOT NULL`, `CHECK` |
| Enum | `CHECK ... IN (...)` if closed and attribute-free, else a lookup table |
| Value object (`DateRange`, money) | a few columns + a `CHECK` (`exit_ts > entry_ts`); money as **integer minor units** |
| Composition / aggregation / association / dependency | the table in [section 5](#lifetime-test--on-delete) |
| Association class, M:N | its own table (`ticket`) |
| **Inheritance** | one of three strategies below |
| Behaviour, strategies | not stored; store the *name or config* that selects them (judgement) |

**Inheritance mapping** (the spot hierarchy; EV spots add `charger_kw`):

| Strategy | Shape | `NULL`s | Enforcing subtype rules | "All spots" query |
| :--- | :--- | :--- | :--- | :--- |
| **Single table** (used in [schema.sql](schema.sql)) | one table, nullable subtype columns | yes | `CHECK ((spot_type='EV') = (charger_kw IS NOT NULL))` (checked both ways) | no join |
| **Table per type** (joined) | base table + one table per subtype | none | **composite FK** `(spot_id, spot_type)` | `JOIN` |
| **Table per concrete class** | one table per leaf, no base | none | each table alone | `UNION ALL`; `ticket.spot_id` cannot be an FK to several tables |

**Smell.** Columns that are "only for type X" and nullable otherwise, or a type column next to a growing set of subtype tables.

**Rules people get wrong.**
* **Table per type with a plain FK lets an `ev_spot` row hang off a COMPACT spot** (checked); carrying the discriminator in a composite FK rejects it
* **"Every EV spot has an `ev_spot` row" cannot be declared**: a bare EV spot is accepted (checked); the "at least one" gap again
* The class hierarchy does not have to mirror the tables; ORMs call these three strategies single-table, joined and table-per-class (JPA's `InheritanceType` names, from memory)
* Start with the single table when subtype columns are few; move to table per type when they multiply or need `NOT NULL` (judgement)

> **Tradeoff (the ledger entry):** A single table trades `NULL`s for no joins; table per type trades joins for no `NULL`s and a composite FK to keep it honest. Accepted per hierarchy, by how many subtype-only columns it has.

---

## 8. In-memory indexing

**Definition.** In a machine-coding round there is no database, so the index is **a map you maintain yourself**. The questions are the SQL ones: *what do I look up by, in what order, with which prefix?* Then pick the structure. This is the "In-Memory Indexing" topic of [Phase 5](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture).

| Query shape | SQL index | In-memory | Cost (standard, not measured) | In [java/](java/) |
| :--- | :--- | :--- | :--- | :--- |
| exact, unique | `UNIQUE` / PK | `HashMap<K,V>` | O(1) average | ticket by plate |
| exact, many | plain index | `HashMap<K,List<V>>` | O(1) + answer | the same list-valued idea, inside the time index below |
| range, order, nearest | B-tree range | `TreeMap` / `TreeSet` (`subMap`, `ceiling`) | O(log n) + answer | tickets in a window; nearest free spot |
| composite `(a, b)` | `(a, b)` index | key record that compares `a` then `b` | O(log n) | `SpotKey(floor, number)` |
| prefix | range on text | `Trie`, or `TreeSet.subSet` | O(L) + answer | plates starting `KA01` |

**Evidence** (200,000 tickets): each indexed answer is compared with a plain linear scan and must match: 400 plate probes, 100 time windows, 100 prefixes (Trie, `TreeSet` and scan all agree), 500 nearest-free-spot queries.
* Informational, **not asserted**, varies per run (three runs here): lookup ≈ 0.5 µs indexed vs ≈ 0.5–0.8 ms scanned; range query ≈ 17 µs vs ≈ 0.55–0.7 ms
* The parent README says "sub-millisecond". True of the indexed calls, but **even the scan was sub-millisecond on some runs at this size**, so the word does not separate the two
  * what separates them is the ratio (about 1,000×) and how it grows with *N*: O(1) / O(log n) / O(L) vs O(n)

**Smell.** A `for` loop over a list inside a method called per request: an unindexed query.

**Rules people get wrong** (each checked in [java/Main.java](java/Main.java)).
* **An index is derived data: it must change in the same method as the row**
  * updating the row and forgetting the indexes makes lookups answer with stale tickets
  * so one class owns the rows **and** their indexes ([OOP §1](../../00-oop-foundations/README.md#1-abstraction-and-encapsulation)); `TicketStore.updatePlate` moves all of them together
* **Never use a mutable object as a `HashMap` key**: mutate it and the entry is unreachable, though `size()` still counts it. This is the [`equals`/`hashCode` contract](../../00-oop-foundations/README.md#8-equals-hashcode-and-clone) again
* **`TreeMap<time, Ticket>` silently overwrites** the second ticket in the same second
  * a non-unique index maps the key to a **list**, or uses a composite key `(time, id)`
* **A Trie is not always needed**: `TreeSet.subSet` returns the same prefix answer
  * the Trie here needed 836,865 nodes for 200,000 plates
  * it earns its memory when you traverse character by character (autocomplete, longest prefix); judgement
* Trie `remove` must **prune** dead branches or memory only grows (checked)
* `HashMap` and `TreeMap` are not thread-safe. `ConcurrentHashMap` and `ConcurrentSkipListMap` are the swap-ins (the skip-list range view equals the `TreeMap` one, checked)
  * several concurrent maps still do not make *row plus index* atomic: that is a locking problem, see [concurrent data structures](../../04-concurrency/04-concurrent-data-structures/README.md)
* **Hide it behind the repository interface** from the Phase 5 [dependency rule](../../../README.md#phase-5-schema-design-api-contracts--clean-architecture) (that is [DIP](../../01-solid-principles/README.md#5-d--dependency-inversion-principle-dip))
  * `InMemoryRepository` owns the maps; `SqlRepository` owns `CREATE INDEX`; callers see `findByPlate`
  * each repository method the domain needs tells you which index to build

> **Tradeoff (the ledger entry):** Each in-memory index costs memory and an extra update on every write path; accepted per query pattern, and only behind one class that owns both the data and its indexes.

---

## 9. SQL or NoSQL: what changes if

> **Judgement, not verified fact.** Nothing in this section was run. Use it as interview framing, then check against the system in front of you.

Re-ask three questions, whatever the product: **which invariants span several entities? where are the transaction boundaries? what are the access patterns?**

| If... | then... |
| :--- | :--- |
| every read is "one ticket with its payments, by id" | a document or key-value store fits; the ticket plus its payments is one **aggregate** (the composition boundary from OOP) |
| you need "at most one open ticket per spot" | relational makes it one partial unique index; elsewhere you build it from conditional writes, transactions or locks |
| new ad-hoc questions keep arriving (revenue per floor per week) | relational: joins and aggregates are ready; a document store means pre-computing or exporting |
| writes outgrow one machine | partitioning becomes the main question; that is HLD territory ([parent Q1](../../../README.md#q1-what-makes-lld-distinct-from-hld-and-dsa)) |
| record shapes vary a lot and change weekly | schemaless helps, but every rule you wrote as a constraint now lives in code |

---

## Worked example: the parking-lot schema

The whole of [schema.sql](schema.sql) in one table of decisions. The richest table:

```sql
CREATE TABLE ticket (
  ticket_id          INTEGER PRIMARY KEY,
  vehicle_id         INTEGER NOT NULL REFERENCES vehicle(vehicle_id) ON DELETE RESTRICT,
  spot_id            INTEGER NOT NULL REFERENCES spot(spot_id)       ON DELETE RESTRICT,
  entry_ts           TEXT    NOT NULL CHECK (datetime(entry_ts) = entry_ts),
  exit_ts            TEXT             CHECK (datetime(exit_ts)  = exit_ts),
  rate_cents_applied INTEGER NOT NULL CHECK (rate_cents_applied >= 0),   -- snapshot
  amount_cents       INTEGER          CHECK (amount_cents >= 0),
  CHECK (exit_ts IS NULL OR exit_ts > entry_ts),
  CHECK ((exit_ts IS NULL) = (amount_cents IS NULL))                     -- billed exactly when closed
) STRICT;
```

| Design decision | Topic |
| :--- | :--- |
| `vehicle_id` surrogate, `plate` `UNIQUE` + canonical `CHECK` | keys (§2) |
| `ticket` is the M:N between vehicle and spot, with attributes | cardinality (§1) |
| `spot_type` split from `spot`; the rate lives in one row | 3NF (§3) |
| `rate_cents_applied` snapshot; `floor.occupied_count` + 3 triggers | denormalisation (§4) |
| two partial unique indexes: no double-booking, no car inside twice | constraints (§5) |
| lot→floor→spot `CASCADE`; ticket `RESTRICT`; reservation `SET NULL` | lifetime test (§5) |
| `STRICT`, `PRAGMA foreign_keys = ON`, canonical timestamps | SQLite traps (§5) |
| `ticket_vehicle_idx`, `ticket_spot_entry_idx`, added after a `SCAN` | indexes (§6) |
| `spot` as a single table with the EV `CHECK` | inheritance (§7) |
| `TicketStore`: map + `TreeMap` + Trie behind one class | in-memory counterpart (§8) |

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** A cinema-booking service (problem 10 in the [problem taxonomy](../../../README.md#3-booking--resource-allocation-systems-4-problems)): `Cinema`, `Screen`, `Seat`, `Movie`, `Show` (a movie on a screen at a time), `Booking`, `Payment`.
* A booking holds several seats of **one** show
* A cancelled booking frees its seats
* The home page lists "shows for movie M in city C in the next 7 days" and polls "seats left for show S" constantly

1. **Cardinality and lifetime.** Draw the ER diagram and name the cardinality of every pair. Say which table holds each M:N. For each relationship pick `CASCADE`, `SET NULL` or `RESTRICT` with the lifetime question, and defend `Booking` → `Payment`.
2. **Keys.** Give the natural key of `Seat` and of `Show`. Keep a surrogate or not? Write the `UNIQUE` that protects the natural key.
3. **The invariant.** "A seat is sold at most once per show, but a cancelled booking frees it." Which table carries the constraint, on which columns, plain or partial? Write it, and say what happens to it on cancellation.
4. **One deliberate denormalisation.** `seats_left` on `Show`: who writes it, which write path would you forget, what is the reconcile query, and **what measurement would justify it**? Which stored value is a *snapshot* (the price paid), and why is that not denormalisation?
5. **Index.** Write the index for the home-page query, with column order, and justify equality-before-range. What does a `TreeMap` need as its **value** type for the same query in a machine-coding round, and why?
6. **ADR.** One paragraph: the schema choice you are least sure of, and the evidence that would change your mind.

**Why this exercise matters.** When an interviewer asks "what if we moved this to a real database?", the answer is not the table list. It is the **constraint** that stops the double-booking, the **index** behind the busiest query, and the one place you chose to store a fact twice and why.

---

## Sources

Recorded for orientation. **These links were not fetched during this rewrite** (see Verification note). The first three are the Phase 5 schema resources from the [parent README](../../../README.md#schema-design--normalization); durations and view counts are in the parent and are unverified.

* 📺 Decomplexify, *Learn Database Normalization (1NF → 5NF)*: <https://www.youtube.com/watch?v=GFQaEYEc8_8>
* 📺 Gate Smashers, *Introduction to the ER Model*: <https://www.youtube.com/watch?v=gbVev8RuZLg>
* 📺 freeCodeCamp, *Database Design Full Course* (dip in by chapter): <https://www.youtube.com/watch?v=ztHopE5Wnpc>
* SQLite documentation, <https://www.sqlite.org/> : pages titled *Foreign Key Support*, *STRICT Tables*, *Partial Indexes*, *EXPLAIN QUERY PLAN*, *Datatypes In SQLite* (titles from memory)
* `java.util.TreeMap` API, same URL pattern as the OOP module's `Object` link: <https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/TreeMap.html>
* Codd, "A Relational Model of Data for Large Shared Data Banks" (CACM, 1970); Chen, "The Entity-Relationship Model" (ACM TODS, 1976); Kent, "A Simple Guide to Five Normal Forms in Relational Database Theory" (CACM, 1983)
* Kleppmann, *Designing Data-Intensive Applications* (data models; storage and indexes); Winand, *Use The Index, Luke* (composite index order, covering indexes). Both named only; no URL given
* Original context: [OOP](../../00-oop-foundations/README.md) and [SOLID](../../01-solid-principles/README.md) modules, and the [Java examples](java/)

---

**Verification note:** Status **🟡 written**. This is a module-only write-up: no source was fetched and no memory-less verifier rounds were run. **Ran, and passing:** [demo.py](demo.py) (79 checks, SQLite 3.51.0, Python 3.13) and [java/Main.java](java/Main.java) (16 checks, JDK 17, compiled with `-Xlint:all`). I broke the schema, the triggers, the range query and the Trie prune on purpose in scratch copies and confirmed the matching checks fail, so they can fail. **Not run or not verified:** anything about Postgres or MySQL (every such statement is marked "from memory"); concurrent writers (the double-booking demo replays the order of events on one connection); the write cost of indexes (only size was measured); SQLite skip-scan after `ANALYZE`; wall-clock timings (printed as information only, never asserted); the [Mermaid ER diagram](#1-entities-relationships-and-cardinality) was written by hand and **not rendered**. Section 9 is judgement.

**Previous module:** [Concurrency 5 — Classic Concurrency Patterns](../../04-concurrency/05-classic-concurrency-patterns/README.md).

**Next module:** [Architecture 2 — API Contracts](../02-api-contracts/README.md): the same data, seen from outside the service boundary.
