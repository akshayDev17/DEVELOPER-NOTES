-- Scratch tables for the normalisation walk-through. NOT the real schema (that is schema.sql).
-- demo.py loads each "PART" into its own in-memory database.
-- Functional dependencies (FDs) assumed from the requirements:
--   (plate, entry_ts) -> exit_ts, spot_id          the stay itself
--   plate             -> owner_name, owner_phone   a vehicle has one owner contact
--   spot_id           -> floor_no, spot_type       a spot sits on one floor and has one type
--   spot_type         -> hourly_rate_cents         one rate per type

-- ==== PART 1nf ====
-- 1NF smell: a list stuffed into one column. No per-element CHECK, no FK, no reliable predicate.
CREATE TABLE ticket_bad (
  ticket_id       INTEGER PRIMARY KEY,
  payment_methods TEXT NOT NULL                 -- 'CARD,UPI'
);
INSERT INTO ticket_bad VALUES (1, 'CARD,UPI'), (2, 'GIFTCARD'), (3, 'UPI');

-- 1NF fix: one row per (ticket, method).
CREATE TABLE ticket_payment (
  ticket_id INTEGER NOT NULL,
  method    TEXT    NOT NULL CHECK (method IN ('CARD', 'UPI', 'CASH')),
  PRIMARY KEY (ticket_id, method)
);

-- ==== PART flat ====
-- 1NF but violates 2NF (plate -> owner_*) and 3NF (spot_id -> floor_no, spot_type; spot_type -> rate).
-- Key columns are NOT NULL as in any correct design (SQLite alone would allow NULLs in this PK).
CREATE TABLE flat_record (
  plate             TEXT    NOT NULL,
  entry_ts          TEXT    NOT NULL,
  exit_ts           TEXT,
  owner_name        TEXT    NOT NULL,
  owner_phone       TEXT    NOT NULL,
  spot_id           INTEGER NOT NULL,
  floor_no          INTEGER NOT NULL,
  spot_type         TEXT    NOT NULL,
  hourly_rate_cents INTEGER NOT NULL,
  PRIMARY KEY (plate, entry_ts)
);
INSERT INTO flat_record VALUES
  ('KA01AB1234', '2026-12-01 09:00:00', '2026-12-01 11:00:00', 'Asha',  '90000-00001', 11, 1, 'COMPACT', 3000),
  ('KA01AB1234', '2026-12-02 09:00:00', '2026-12-02 10:00:00', 'Asha',  '90000-00001', 12, 1, 'COMPACT', 3000),
  ('KA01AB1234', '2026-12-03 09:00:00', NULL,                  'Asha',  '90000-00001', 11, 1, 'COMPACT', 3000),
  ('KA05XY9999', '2026-12-01 10:00:00', '2026-12-01 12:00:00', 'Ravi',  '90000-00002', 21, 2, 'LARGE',   6000),
  ('KA05XY9999', '2026-12-03 08:00:00', NULL,                  'Ravi',  '90000-00002', 21, 2, 'LARGE',   6000),
  ('MH12ZZ0001', '2026-12-02 14:00:00', '2026-12-02 15:00:00', 'Meera', '90000-00003', 12, 1, 'COMPACT', 3000);

-- ==== PART 3nf ====
-- Each FD above becomes a table whose key is the FD's left-hand side.
CREATE TABLE spot_type (
  spot_type         TEXT    NOT NULL PRIMARY KEY,
  hourly_rate_cents INTEGER NOT NULL
);
CREATE TABLE spot (
  spot_id   INTEGER NOT NULL PRIMARY KEY,
  floor_no  INTEGER NOT NULL,
  spot_type TEXT    NOT NULL REFERENCES spot_type(spot_type)
);
CREATE TABLE vehicle (
  plate       TEXT NOT NULL PRIMARY KEY,
  owner_name  TEXT NOT NULL,
  owner_phone TEXT NOT NULL
);
CREATE TABLE stay (
  plate    TEXT    NOT NULL REFERENCES vehicle(plate),
  entry_ts TEXT    NOT NULL,
  exit_ts  TEXT,
  spot_id  INTEGER NOT NULL REFERENCES spot(spot_id),
  PRIMARY KEY (plate, entry_ts)
);
INSERT INTO spot_type SELECT DISTINCT spot_type, hourly_rate_cents FROM flat_record;
INSERT INTO spot      SELECT DISTINCT spot_id, floor_no, spot_type FROM flat_record;
INSERT INTO vehicle   SELECT DISTINCT plate, owner_name, owner_phone FROM flat_record;
INSERT INTO stay      SELECT plate, entry_ts, exit_ts, spot_id FROM flat_record;

-- ==== PART bcnf ====
-- Extra FDs for a shift roster:  (floor_no, shift) -> attendant   one attendant per floor per shift
--                                (attendant, shift) -> floor_no
--                                attendant -> floor_no            an attendant always works one floor
-- Candidate keys: (floor_no, shift) and (attendant, shift). Every attribute is in some key, so the
-- table is in 3NF, but "attendant -> floor_no" has a left side that is not a key: not BCNF.

-- A. 3NF, not BCNF: attendant -> floor_no is stated nowhere the engine can enforce.
CREATE TABLE a_roster (
  shift     TEXT    NOT NULL,
  floor_no  INTEGER NOT NULL,
  attendant TEXT    NOT NULL,
  PRIMARY KEY (floor_no, shift),
  UNIQUE (attendant, shift)
);

-- B. Textbook BCNF decomposition: attendant -> floor_no is now a key. The FD
--    (floor_no, shift) -> attendant has no home any more (dependency not preserved).
CREATE TABLE b_attendant (
  attendant TEXT    NOT NULL PRIMARY KEY,
  floor_no  INTEGER NOT NULL
);
CREATE TABLE b_roster (
  shift     TEXT NOT NULL,
  attendant TEXT NOT NULL REFERENCES b_attendant(attendant),
  PRIMARY KEY (shift, attendant)
);

-- C. Keep floor_no in the roster and guard both FDs: a UNIQUE for one, a composite FK for the other.
CREATE TABLE c_attendant (
  attendant TEXT    NOT NULL PRIMARY KEY,
  floor_no  INTEGER NOT NULL,
  UNIQUE (attendant, floor_no)
);
CREATE TABLE c_roster (
  shift     TEXT    NOT NULL,
  attendant TEXT    NOT NULL,
  floor_no  INTEGER NOT NULL,
  PRIMARY KEY (shift, attendant),
  UNIQUE (floor_no, shift),
  FOREIGN KEY (attendant, floor_no) REFERENCES c_attendant(attendant, floor_no)
);
