# Data Modeling & Transactions (Normalization, ACID, Isolation, MVCC)

**Status:** 🟡 written, not verified (see the [Verification note](#verification-note))

> **Module question:** How do you arrange data so each fact stays true, and what does the database promise when many people change it at once?
> **Cross-cutting threads:** Failure modes · Tradeoff ledger · PostgreSQL at a glance
> **Domain spine:** a concert-ticketing platform: venues, events, seats, orders. The schema and numbers are our own assumptions.

🔙 [Back to Phase 2](../README.md)

---

## Contents

1. [Opening scene](#opening-scene--two-buyers-ten-tickets)
2. [Data modeling: keys and anomalies](#1-data-modeling-one-fact-one-place)
3. [Normal forms](#2-normal-forms)
4. [Denormalization](#3-denormalization)
5. [Transactions and ACID](#4-transactions-and-acid)
6. [Isolation: what goes wrong](#5-isolation-what-goes-wrong-under-concurrency)
7. [Isolation levels](#6-isolation-levels)
8. [MVCC and locks](#7-how-the-database-does-it-mvcc-and-locks)
9. [The trade-off between modeling and transactions](#8-where-modeling-meets-transactions)
10. [Failure modes](#failure-modes)
11. [Worked example](#worked-example-the-ticketing-schema)
12. [Design exercise](#design-exercise)

---

## Opening scene — two buyers, ten tickets

An event has `tickets_left = 10`. The checkout code reads the number, subtracts one, and writes the result, all inside a transaction.

Asha and Bruno press **Buy** together. Both transactions read `10`. Both write `9`. Both commit.

Two tickets are sold and the counter says one. No error was raised, nothing crashed, and the code did use a transaction. It ran at PostgreSQL's default isolation level, which allows exactly this.

> **Failure mode (the module in one line):** treating "it runs in a transaction" as "it is safe from other transactions".

---

## 1. Data modeling: one fact, one place

- **A data model** says which tables exist, what each row means, and how rows point to each other.
- **Keys**
  - **Primary key:** the column or columns that identify one row (`event.id`).
  - **Foreign key:** a column that must match a key in another table (`orders.event_id → event.id`).
    - The database rejects a row that points at nothing (`postgres-constraints`).
- **Redundancy:** the same fact stored in more than one row.
- **What redundancy breaks**, with this one wide table:

  | order_id | buyer | event_id | event_name | venue | venue_city |
  | :-- | :-- | :-- | :-- | :-- | :-- |
  | 1 | Asha | 7 | Monsoon Tour | Palace Grounds | Bengaluru |
  | 2 | Bruno | 7 | Monsoon Tour | Palace Grounds | Bengaluru |

  - **Update anomaly:** the event is renamed.
    - Every order row for it must change.
    - Miss one, and the data now gives two names for event 7 (`kent1983normalforms`).
  - **Insertion anomaly:** a new event has no orders yet.
    - There is no row to hold its venue.
  - **Deletion anomaly:** the last order for an event is cancelled and deleted.
    - The event's name and venue disappear with it.

---

## 2. Normal forms

- **Normalization:** splitting tables so that redundancy, and with it the three anomalies, goes away (`kent1983normalforms`).
  - It grew out of the relational model, which set out to protect users from how data is stored and to deal with redundancy and consistency (`codd1970relational`).
- **The rule of thumb for 2NF and 3NF:** every non-key column states a fact about the key, the whole key, and nothing but the key (`kent1983normalforms`).

| Form | Rule | Violation | Fix |
| :-- | :-- | :-- | :-- |
| **1NF** | every row has the same fields; no repeating groups | `orders.seats = "B7,B8"` | one row per seat in `booking` |
| **2NF** | 1NF, and no column is a fact about only *part* of a composite key | `seat_price(event_id, seat_no, price, event_name)`: `event_name` depends on `event_id` alone | move `event_name` to `event` |
| **3NF** | 2NF, and no column is a fact about another non-key column | `event(id, venue_id, venue_city)`: `venue_city` depends on `venue_id` | move `city` to `venue` |

- **Functional dependency:** `X → Y` means two rows with the same `X` can never have different `Y`.
  - 2NF and 3NF are formally defined with it (`kent1983normalforms`).
  - Example: `venue_id → city`.
- **The normalized result**

  ```mermaid
  erDiagram
      VENUE ||--o{ EVENT : hosts
      EVENT ||--o{ SEAT : has
      EVENT ||--o{ ORDERS : receives
      ORDERS ||--|{ BOOKING : contains
      SEAT ||--o| BOOKING : "sold by"
  ```

- **Higher forms (4NF, 5NF)** deal with many-to-many facts packed into one table (`kent1983normalforms`).
  - In most interviews, reaching 3NF is enough.
- **A copy is not always redundancy**
  - `orders.price_paid` looks like a copy of the seat's price.
  - It is a different fact: what *this buyer paid at that moment*.
  - It must **not** change when the price list changes.
  - Test: "if the source changes, should this value change too?" Yes means redundancy. No means a new fact.

> **Tradeoff (the ledger entry):** normalizing costs JOINs at read time; accepted because each fact is then written in one place.

---

## 3. Denormalization

- **Denormalization:** storing a copy or a computed value on purpose, to make a read cheaper.
- **Why:** a normalized read may need several tables where an unnormalized one needed one.
  - Normalization tends to penalize retrieval, and there is no obligation to normalize fully when performance says otherwise (`kent1983normalforms`).
- **Common shapes**

| Shape | Example | What must be kept in step |
| :-- | :-- | :-- |
| copied column | `orders.event_name` | every rename |
| stored count or sum | `event.tickets_left` | every sale, refund, cancellation |
| precomputed view | "events in your city" list | every event change |
| one table per query | orders stored once by buyer, again by event | every order write, twice |

- **Three ways to keep a copy correct**

| Method | How | Staleness | Cost |
| :-- | :-- | :-- | :-- |
| same transaction | update the source and the copy together | none | slower writes; writers queue on a popular row |
| asynchronous update | a queue or change stream updates the copy later | seconds or more | a consumer to run; handle retries and ordering |
| periodic rebuild | recompute on a schedule | up to one period | simple; wasteful for large sets |

- **When to do it**
  - A measured read path is too slow **and** indexes did not fix it.
  - Reads far outnumber writes.
  - You can name who updates the copy and how stale it may be.

> **Tradeoff (the ledger entry):** a denormalized copy costs extra writes and a risk of drift; accepted only for a read path that was measured and found too slow.

---

## 4. Transactions and ACID

- **Transaction:** several steps bundled into one all-or-nothing operation (`postgres-transactions`).

  ```sql
  BEGIN;
  INSERT INTO orders (id, event_id, buyer) VALUES (1, 7, 'asha');
  INSERT INTO booking (seat_id, order_id) VALUES ('B7', 1);
  COMMIT;
  ```

- **ACID** names four properties; the name comes from Haerder and Reuter (`haerder1983recovery`).

| Letter | Promise | Ticketing example | Who does the work |
| :-- | :-- | :-- | :-- |
| **A**tomicity | all steps happen, or none | no order without its booked seat | the database |
| **C**onsistency | a committed transaction leaves declared rules true | one seat is never booked twice | you declare the rules; the database enforces them |
| **I**solation | concurrent transactions do not interfere, to the degree the level promises | two buyers do not both get B7 | the database, at the level you choose |
| **D**urability | a committed transaction survives a crash | a confirmed ticket is still there after a restart | the database and its disk |

- **Atomicity**
  - A failure partway means none of the steps affect the database (`postgres-transactions`).
  - It is about **failure**, not about concurrency.
- **Consistency**
  - The database checks only what you declared: `PRIMARY KEY`, `UNIQUE`, `FOREIGN KEY`, `CHECK`, `NOT NULL` (`postgres-constraints`).
  - A rule that exists only in your head, or only in application code, is not protected.
  - It is **not** the C of CAP. CAP's C is about what a read returns across replicas.
- **Isolation**
  - Other transactions do not see an open transaction's updates (`postgres-transactions`).
  - That alone does **not** stop two transactions from deciding on the same old value. See the next section.
- **Durability**
  - The updates are logged on disk before the commit is reported done (`postgres-transactions`).
  - **Write-ahead log (WAL):** the change is flushed to the log before the data files are written; after a crash the log is replayed (`postgres-wal`).
  - Flushing one sequential log is cheaper than flushing every changed data page (`postgres-wal`).
  - Limit: a log on one disk does not survive losing that disk. That needs replication.

---

## 5. Isolation: what goes wrong under concurrency

- **Serial execution:** transactions run one at a time. Always correct, but slow.
- **Serializable:** they run together, with the same result as *some* one-at-a-time order (`postgres-isolation`).
- **Anomalies:** results that no one-at-a-time order could produce.

| Anomaly | What happens | Ticketing example |
| :-- | :-- | :-- |
| **Dirty read** | read another transaction's uncommitted write | you see a seat as sold; that sale then rolls back |
| **Non-repeatable read** | read a row twice, get two values | price is 100, then 120, inside one checkout |
| **Phantom** | run a query twice, the set of rows changes | "free seats in row B" returns 3 rows, then 2 |
| **Lost update** | two read-modify-writes; one overwrites the other | the opening scene: two sales, counter drops by one |
| **Write skew** | two transactions read the same rows, then write *different* rows, jointly breaking a rule | two door staff each see two on duty, each signs off; nobody is at the door |

- Dirty read, non-repeatable read and phantom are the SQL standard's three phenomena (`postgres-isolation`).
- Lost update and write skew are not among those three; the standard's definitions miss them (`berenson1995critique`).

**Lost update, step by step**

![Eight numbered frames at a concert box office. 1: ten tickets are left and Asha and Bruno press Buy. 2: Asha's transaction reads 10. 3: Bruno's transaction also reads 10. 4: Asha updates the value to 9, not yet committed. 5: Asha commits and the database shows 9. 6: Bruno updates the value to 9, worked out from the earlier 10. 7: Bruno commits, replacing 9 with 9, with no error. 8: two tickets are sold but the counter fell by only 1, so Asha's update is lost.](diagrams/lost-update.gif)

---

## 6. Isolation levels

- A stronger level allows fewer anomalies, and aborts or blocks more.
- **PostgreSQL's levels** (`postgres-isolation`; the last two columns follow `berenson1995critique` and were run by us)

| Level | Dirty read | Non-repeatable read | Phantom | Lost update (read, then write) | Write skew |
| :-- | :-: | :-: | :-: | :-: | :-: |
| Read uncommitted (acts as Read committed) | no | possible | possible | possible | possible |
| **Read committed** (default) | no | possible | possible | possible | possible |
| Repeatable read | no | no | no | no (one txn aborts) | **possible** |
| Serializable | no | no | no | no | no |

- **Read committed**
  - Each statement sees what was committed before that statement began (`postgres-isolation`).
  - Two statements in one transaction can see different data.
- **Repeatable read**
  - The whole transaction reads one **snapshot** (`postgres-isolation`).
  - This is **snapshot isolation**: reads are not blocked, and of two writers to the same row only one succeeds (`berenson1995critique`).
  - The loser gets `could not serialize access due to concurrent update` and must retry (`postgres-isolation`).
  - Write skew passes, because the two writers touch different rows (`berenson1995critique`).
- **Serializable**
  - Same effect as some serial order (`postgres-isolation`).
  - PostgreSQL uses **Serializable Snapshot Isolation (SSI):** run on snapshots, watch for dangerous read/write dependencies, abort one transaction (`ports2012ssi`).
  - Its authors report performance only slightly below snapshot isolation in their benchmarks, and well above two-phase locking on read-heavy ones (`ports2012ssi`).
  - **Your code must retry** aborted transactions (`postgres-isolation`).
- **The same level name can mean different things in different databases** (`berenson1995critique`). Check your engine's documentation.

### Fixing the lost update

| Fix | SQL | Level needed | Cost |
| :-- | :-- | :-- | :-- |
| let the database do the arithmetic | `UPDATE event SET tickets_left = tickets_left - 1 WHERE id = 7 AND tickets_left > 0` | Read committed | only for logic that fits in one statement |
| lock the row first | `SELECT tickets_left FROM event WHERE id = 7 FOR UPDATE` | Read committed | others wait; possible deadlock |
| version check | `UPDATE … SET version = 6 … WHERE id = 7 AND version = 5` | Read committed | retry when 0 rows change |
| raise the level | `BEGIN ISOLATION LEVEL REPEATABLE READ` | Repeatable read | retry on abort |

- **Order of preference:** one atomic statement, then a constraint, then a lock or version check, then a stronger level.
- **Version check** is also called **optimistic locking**: assume no conflict, detect it at write time.
- **`FOR UPDATE`** is **pessimistic locking**: the row is locked until the transaction ends (`postgres-locking`).

---

## 7. How the database does it: MVCC and locks

- **MVCC (Multiversion Concurrency Control):** keep several versions of a row, so each statement or transaction reads a snapshot (`postgres-mvcc`).
  - Reading never blocks writing, and writing never blocks reading (`postgres-mvcc`).
- **How a version chain reads**

  ```mermaid
  flowchart LR
      v1["tickets_left = 10<br/>older version"] --> v2["tickets_left = 9<br/>newer version"]
      old["snapshot taken before<br/>the writer committed"] -.reads.-> v1
      new["snapshot taken after<br/>the writer committed"] -.reads.-> v2
  ```

- **The bill:** an `UPDATE` or `DELETE` leaves the old version behind (`postgres-vacuum`).
  - `VACUUM` (normally automatic) reclaims it (`postgres-vacuum`).
  - A long-running transaction can still need old versions, so they cannot be removed; tables bloat.
- **Writers still block writers** on the same row.
- **Deadlock:** two transactions each hold a lock the other wants.
  - PostgreSQL detects it and aborts one (`postgres-locking`).
  - Prevent it by locking rows in the same order everywhere (`postgres-locking`): book `B7` before `B8`, always.

> **PostgreSQL at a glance:** default level Read committed · Repeatable read is snapshot isolation · Serializable is SSI · MVCC + `VACUUM` · WAL for durability · `FOR UPDATE` for row locks.

---

## 8. Where modeling meets transactions

- **Normalization** keeps one copy of a fact, so one write keeps it true.
- **Denormalization** makes copies, so you must choose:
  - **Update the copies in one transaction:** correct at once; the transaction is longer and popular rows become queues.
  - **Update them later:** fast writes; readers see old values for a while.
- **A transaction has a home**
  - It is cheap inside one database.
  - Once data is split across shards or services, one change needs a distributed protocol (two-phase commit) or a chain of local transactions with undo steps (a saga).
  - So: **keep data that must change together in the same database, and on the same shard.**
- **Decide per fact**

| Question | If yes | If no |
| :-- | :-- | :-- |
| Would a stale value cost money or break a promise? | normalized, or updated in the same transaction | a stale copy is fine |
| Is the read path hot and measured as slow? | consider a copy | stay normalized |
| Does the copy live in another store? | update it asynchronously; state the staleness | same transaction is possible |

---

## Failure modes

| Failure mode | What it looks like | Guard |
| :-- | :-- | :-- |
| **"In a transaction" means safe** | lost update at Read committed | atomic statement, lock, or stronger level |
| **Rule kept only in code** | two requests both pass the `if`, both insert | `UNIQUE`, `CHECK`, `FOREIGN KEY` |
| **Unguarded cross-row rule** | write skew; `CHECK` cannot look at other rows (`postgres-constraints`) | Serializable, or lock the rows you read |
| **No retry** | users see serialization errors | retry the **whole** transaction |
| **Side effect inside a retried transaction** | card charged twice | call outside the transaction, with an idempotency key |
| **Long transaction** | lock queues, table bloat | never wait for a user or a payment provider inside one |
| **Copy with no owner** | counts drift for weeks | name the updater; reconcile periodically |

---

## Worked example: the ticketing schema

- **Source of truth (normalized)**

  ```sql
  CREATE TABLE venue   (id int PRIMARY KEY, name text NOT NULL, city text NOT NULL);
  CREATE TABLE event   (id int PRIMARY KEY, venue_id int NOT NULL REFERENCES venue, name text NOT NULL);
  CREATE TABLE seat    (id text NOT NULL, event_id int NOT NULL REFERENCES event,
                        price numeric(10,2) NOT NULL, held_by text,
                        PRIMARY KEY (event_id, id));
  CREATE TABLE orders  (id int PRIMARY KEY, event_id int NOT NULL REFERENCES event, buyer text NOT NULL);
  CREATE TABLE booking (event_id int NOT NULL, seat_id text NOT NULL,
                        order_id int NOT NULL REFERENCES orders,
                        price_paid numeric(10,2) NOT NULL,
                        PRIMARY KEY (event_id, seat_id),            -- a seat is sold once
                        FOREIGN KEY (event_id, seat_id) REFERENCES seat (event_id, id));
  ```

- **Hold a seat:** one conditional statement.

  ```sql
  UPDATE seat SET held_by = 'asha'
  WHERE event_id = 7 AND id = 'B7' AND held_by IS NULL;   -- 1 row: yours. 0 rows: taken.
  ```

- **Take payment:** **outside** any database transaction, with an idempotency key.
- **Confirm:** one transaction inserts the order and the booking.
  - The primary key on `booking` rejects a second sale even if the code is wrong.
- **One deliberate copy:** `event_page.seats_left`, shown to browsers.
  - Updated asynchronously; "a few seconds old" is acceptable (our assumption).
  - Checkout never trusts it. Checkout reads `seat`.

### See the anomaly yourself

Open two `psql` sessions.

```sql
-- once
CREATE TABLE oncall (staff text PRIMARY KEY, on_duty bool);
INSERT INTO oncall VALUES ('a', true), ('b', true);
```

| Step | Session 1 | Session 2 |
| :-- | :-- | :-- |
| 1 | `BEGIN ISOLATION LEVEL REPEATABLE READ;` | `BEGIN ISOLATION LEVEL REPEATABLE READ;` |
| 2 | `SELECT count(*) FROM oncall WHERE on_duty;` → 2 | same → 2 |
| 3 | `UPDATE oncall SET on_duty = false WHERE staff = 'a';` | `UPDATE oncall SET on_duty = false WHERE staff = 'b';` |
| 4 | `COMMIT;` | `COMMIT;` → succeeds: **nobody on duty** |

Reset both rows to `true` and repeat with `SERIALIZABLE`: one of the two is rejected.

---

## Design exercise

> *Paper-based. Think, then write.*

**Task.** Add a **waitlist** and **refunds** to the ticketing schema. A refunded seat must go to exactly one person, the first in the queue.

1. Draw the tables. Name each key and each constraint.
2. Pick the isolation level or locking for "give the freed seat to the next person", and name the anomaly it prevents.
3. Product wants "your place in the queue" on screen. Store it or compute it? State who updates it and how stale it may be.

**Why this exercise matters.** It forces both halves of the module into one decision: which facts must never disagree, and which may lag.

---

## Where the literature disagrees

- **"The SQL isolation levels are well defined."**
  - This module uses the standard's level names.
  - `berenson1995critique` says the standard's phenomena "fail to characterize several popular isolation levels".
  - Change: name the anomaly you must prevent, then check what your engine's level does.
- **"Repeatable read prevents anomalies by keeping reads stable."**
  - PostgreSQL's version also blocks phantoms, which the standard permits at that level (`postgres-isolation`).
  - It still allows write skew (`berenson1995critique`).
  - Change: none; the table in §6 shows both.
- **"Always normalize."**
  - `kent1983normalforms`: "There is no obligation to fully normalize all records when actual performance requirements are taken into account."
  - Change: none; §3 gives the conditions.

---

## Sources

- [The PostgreSQL Tutorial: Transactions](https://www.postgresql.org/docs/current/tutorial-transactions.html) — `postgres-transactions` · accessed: 2026-12-31 · owns the all-or-nothing, visibility and permanence descriptions
- [PostgreSQL: Transaction Isolation](https://www.postgresql.org/docs/current/transaction-iso.html) — `postgres-isolation` · accessed: 2026-12-31 · owns PostgreSQL's level behaviour
- [PostgreSQL: MVCC Introduction](https://www.postgresql.org/docs/current/mvcc-intro.html) — `postgres-mvcc` · accessed: 2026-12-31 · owns the snapshot and non-blocking statements
- [PostgreSQL: Write-Ahead Logging](https://www.postgresql.org/docs/current/wal-intro.html) — `postgres-wal` · accessed: 2026-12-31 · owns the log-before-data rule
- [PostgreSQL: Explicit Locking](https://www.postgresql.org/docs/current/explicit-locking.html) — `postgres-locking` · accessed: 2026-12-31 · owns row locks and deadlock handling
- [PostgreSQL: Constraints](https://www.postgresql.org/docs/current/ddl-constraints.html) — `postgres-constraints` · accessed: 2026-12-31 · owns constraint behaviour and the `CHECK` limit
- [PostgreSQL: Routine Vacuuming](https://www.postgresql.org/docs/current/routine-vacuuming.html) — `postgres-vacuum` · accessed: 2026-12-31 · owns dead row versions and `VACUUM`
- [A Relational Model of Data for Large Shared Data Banks](https://www.seas.upenn.edu/~zives/03f/cis550/codd.pdf) — E. F. Codd. Communications of the ACM 13(6):377–387, 1970. `codd1970relational` · accessed: 2026-12-31 · owns the relational model and first normal form
- [A Simple Guide to Five Normal Forms in Relational Database Theory](https://www.bkent.net/Doc/simple5.htm) — William Kent. Communications of the ACM 26(2):120–125, 1983. `kent1983normalforms` · accessed: 2026-12-31 · owns the plain-language normal forms and their anomalies
- [Principles of Transaction-Oriented Database Recovery](https://doi.org/10.1145/289.291) — Theo Haerder, Andreas Reuter. ACM Computing Surveys 15(4):287–317, 1983. `haerder1983recovery` · accessed: 2026-12-31 · owns the name ACID. Only the publisher's metadata record was fetched; the text was not read in this pass
- [A Critique of ANSI SQL Isolation Levels](https://arxiv.org/abs/cs/0701157) — Hal Berenson, Phil Bernstein, Jim Gray, Jim Melton, Elizabeth O'Neil, Patrick O'Neil. SIGMOD 1995. `berenson1995critique` · accessed: 2026-12-31 · owns lost update and write skew as named anomalies, and snapshot isolation
- [Serializable Snapshot Isolation in PostgreSQL](https://arxiv.org/abs/1208.4179) — Dan R. K. Ports, Kevin Grittner. PVLDB 5(12), 2012. `ports2012ssi` · accessed: 2026-12-31 · owns PostgreSQL's SSI design and its measurements

### Unsupported — this module's own synthesis (no located source)

- The ticketing schema, its examples and its staleness allowance.
- The "should the copy change when the source changes?" test.
- "3NF is usually enough in interviews."
- The denormalization shapes, the three ways to keep a copy correct, and the conditions for denormalizing.
- The order of preference for fixing lost updates, and the version-check technique.
- The failure-modes table and the "decide per fact" table.
- Long transactions causing bloat, and the advice on side effects and idempotency keys.
- CAP's C being different from ACID's C; the single-disk limit of durability; the two-phase commit and saga summary.

---

## Verification note

- **Sources:** all pages above fetched on 2026-12-31; `haerder1983recovery` is metadata only.
- **Run on PostgreSQL 14:** non-repeatable read, lost update at all three levels, the atomic and `FOR UPDATE` fixes, write skew at all three levels, `UNIQUE`/`CHECK` rejection, and the worked-example schema with its seat hold (first attempt 1 row, second 0). The cited documentation pages are for the current release, not 14.
- **Not run:** the version-check fix, dirty reads, phantoms, deadlock.
- **Not done:** no independent memory-less review, so the module is not marked verified.

---

**Next module:** [Storage Engines Under the Hood](../02-storage-engines/README.md) — how the bytes, indexes and log behind these promises are laid out on disk.
