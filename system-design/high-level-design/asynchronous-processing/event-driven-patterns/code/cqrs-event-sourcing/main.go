// Command: go run ./cqrs-event-sourcing
//
// Event Sourcing + CQRS for a bank account, in one small demo.
//
// EVENT SOURCING: the immutable, append-only event log is the ONLY truth.
// State is never stored — it is DERIVED by replaying the events through a
// projector (project()), so it can be rebuilt from scratch any time, and a
// projector bug can be fixed without touching a single event.
//
// CQRS (Command Query Responsibility Segregation): commands append events
// (write side); queries read a separate, denormalized view
// (AccountStatementView) fed by the SAME events — a different shape than
// the write model, which is the whole point of the separation.
package main

import "fmt"

// --- 1. Events: the immutable, append-only log ---

// Event is the sealed set of past-tense facts we record: appended once,
// never edited or deleted.
type Event interface{ event() }

// AccountOpened{id} — an account with this id came into existence.
type AccountOpened struct{ ID string }

// MoneyDeposited{amount} — this amount was put into the account.
type MoneyDeposited struct{ Amount int }

// MoneyWithdrawn{amount} — this amount was taken out of the account.
type MoneyWithdrawn struct{ Amount int }

// unexported marker methods keep the event set closed (no foreign events).
func (AccountOpened) event()  {}
func (MoneyDeposited) event() {}
func (MoneyWithdrawn) event() {}

// describeEvent renders one event for printing.
func describeEvent(e Event) string {
	switch ev := e.(type) {
	case AccountOpened:
		return fmt.Sprintf("AccountOpened{id: %q}", ev.ID)
	case MoneyDeposited:
		return fmt.Sprintf("MoneyDeposited{amount: %d}", ev.Amount)
	case MoneyWithdrawn:
		return fmt.Sprintf("MoneyWithdrawn{amount: %d}", ev.Amount)
	}
	return "unknown"
}

// --- 2. The projector: a pure function events -> state ---

// AccountState is the DERIVED write-side state.  It is never stored; it is
// recomputed whenever needed by replaying events.
type AccountState struct {
	ID      string
	Balance int
}

// applyOne folds a single event into a state.  Both the full replay and the
// snapshot+tail replay use it, so the projection logic lives in one place.
func applyOne(s *AccountState, e Event) {
	switch ev := e.(type) {
	case AccountOpened:
		s.ID = ev.ID
	case MoneyDeposited:
		s.Balance += ev.Amount
	case MoneyWithdrawn:
		s.Balance -= ev.Amount
	}
}

// project replays events[from:] and returns the state they imply.  from=0
// is a full replay from genesis; from>0 is used by snapshot-based replays
// (see the "Snapshot" section in main).
func project(events []Event, from int) AccountState {
	var s AccountState
	for _, e := range events[from:] {
		applyOne(&s, e)
	}
	return s
}

// projectBuggyV1 is a hypothetical first release of the projector with a
// sign bug (deposits subtracted, withdrawals added).  It demonstrates that
// fixing the projector changes derived state while events stay untouched.
func projectBuggyV1(events []Event, from int) AccountState {
	var s AccountState
	for _, e := range events[from:] {
		switch ev := e.(type) {
		case AccountOpened:
			s.ID = ev.ID
		case MoneyDeposited:
			s.Balance -= ev.Amount // BUG: should be +=
		case MoneyWithdrawn:
			s.Balance += ev.Amount // BUG: should be -=
		}
	}
	return s
}

// --- 3. Write side: the aggregate that guards invariants and appends ---

// Account is the write-side aggregate.  It owns the event log and enforces
// business rules BEFORE an event is allowed onto the log.
type Account struct {
	Events   []Event
	ReadSide *AccountStatementView // CQRS: the same events feed the read model
}

// open creates a fresh account.
func (a *Account) open(id string) { a.append(AccountOpened{ID: id}) }

// deposit appends a MoneyDeposited event.
func (a *Account) deposit(amount int) { a.append(MoneyDeposited{Amount: amount}) }

// withdraw enforces the invariant "balance never goes negative" BEFORE
// appending: the withdrawal is rejected (nothing appended) if it overdrafts.
func (a *Account) withdraw(amount int) error {
	if project(a.Events, 0).Balance < amount {
		return fmt.Errorf("overdraft rejected: balance %d < withdrawal %d",
			project(a.Events, 0).Balance, amount)
	}
	a.append(MoneyWithdrawn{Amount: amount})
	return nil
}

// append is the ONLY way events enter the log: append to the immutable log,
// then feed the event to the CQRS read model.
func (a *Account) append(e Event) {
	a.Events = append(a.Events, e)
	a.ReadSide.apply(e)
}

// --- 4. Read side: a denormalized CQRS projection of the same events ---

// Txn is one line of a bank statement.
type Txn struct {
	Op     string // "DEPOSIT" or "WITHDRAWAL"
	Amount int
}

// AccountStatementView is the READ-side model: a DIFFERENT shape from the
// write-side AccountState — besides the balance it denormalizes the last 3
// transactions, ready to answer a statement query without replay.  In real
// systems this view lives elsewhere and is updated asynchronously by an
// event consumer (eventual consistency); here we apply events inline.
type AccountStatementView struct {
	AccountID string
	Balance   int
	Last3Txns []Txn
}

// apply folds one event into the view, keeping only the latest 3 txns.
func (v *AccountStatementView) apply(e Event) {
	switch ev := e.(type) {
	case AccountOpened:
		v.AccountID = ev.ID
	case MoneyDeposited:
		v.Balance += ev.Amount
		v.Last3Txns = append(v.Last3Txns, Txn{"DEPOSIT", ev.Amount})
	case MoneyWithdrawn:
		v.Balance -= ev.Amount
		v.Last3Txns = append(v.Last3Txns, Txn{"WITHDRAWAL", ev.Amount})
	}
	if len(v.Last3Txns) > 3 { // denormalized: keep only the latest 3
		v.Last3Txns = v.Last3Txns[len(v.Last3Txns)-3:]
	}
}

// --- 5. The demo ---

func main() {
	fmt.Println("=== Event Sourcing + CQRS: bank account demo ===")

	// (a) Append events; withdrawals pass the invariant check first.
	view := &AccountStatementView{}
	acct := &Account{ReadSide: view}

	acct.open("ACC-1234")
	acct.deposit(500)
	acct.deposit(200)
	acct.withdraw(300)
	acct.withdraw(100)
	if err := acct.withdraw(600); err != nil {
		// 600 would overdraw (balance is 300): rejected, NO event appended.
		fmt.Printf("withdraw(600) -> %v\n", err)
	}
	acct.withdraw(250)

	fmt.Println("\n--- Event stream (the append-only log) ---")
	for i, e := range acct.Events {
		fmt.Printf("  [%d] %s\n", i, describeEvent(e))
	}
	fmt.Printf("  (the rejected withdrawal left no trace in the log)\n")

	// (b) Derive the current balance by replaying the events.
	fmt.Println("\n--- Current state, derived by replay ---")
	state := project(acct.Events, 0)
	fmt.Printf("  project(events, 0) -> id=%s balance=%d\n", state.ID, state.Balance)

	// (c) Full replay from scratch: rebuild the same state step by step, as
	//     a fresh process would after a restart (events are all that survive).
	fmt.Println("\n--- Full replay from scratch (log is the source of truth) ---")
	replayed := AccountState{}
	for i, e := range acct.Events {
		applyOne(&replayed, e)
		fmt.Printf("  after event [%d]: id=%s balance=%d\n", i, replayed.ID, replayed.Balance)
	}
	fmt.Printf("  rebuilt from scratch == derived earlier: %v\n", replayed == state)

	// (d) Snapshot concept: replaying from genesis is O(n) forever, so
	//     production systems materialize a SNAPSHOT at some event index and
	//     replay only the TAIL on top of it (state = snapshot + tail replay,
	//     instead of a full replay from genesis).  Here: snapshot after
	//     event [3] (balance 400), then replay the remaining tail events.
	const snapAt = 3
	snapshot := project(acct.Events[:snapAt+1], 0) // state up to and incl. [3]
	fromSnapshot := snapshot                       // copy, then apply the tail
	for _, e := range acct.Events[snapAt+1:] {
		applyOne(&fromSnapshot, e)
	}
	fmt.Println("\n--- Snapshot concept (replay from snapshot + tail) ---")
	fmt.Printf("  snapshot after event [%d]: balance=%d\n", snapAt, snapshot.Balance)
	fmt.Printf("  snapshot + tail replay -> balance=%d (matches full replay: %v)\n",
		fromSnapshot.Balance, fromSnapshot.Balance == state.Balance)

	// (e) Bug fix: the events are immutable; only the projection code
	//     changes, and the same log now derives the CORRECT balance.
	fmt.Println("\n--- Bug fix: corrected projector, untouched events ---")
	buggy := projectBuggyV1(acct.Events, 0)
	fixed := project(acct.Events, 0)
	fmt.Printf("  buggy v1 projector -> balance=%d (WRONG: sign error)\n", buggy.Balance)
	fmt.Printf("  fixed  v2 projector -> balance=%d (correct)\n", fixed.Balance)
	fmt.Printf("  events unchanged (len=%d): only the projector changed.\n", len(acct.Events))

	// (f) CQRS read model: the same events also fed a denormalized view with
	//     a different shape (balance + last 3 transactions).
	fmt.Println("\n--- Read model (CQRS view) ---")
	fmt.Printf("  AccountStatementView{account: %s, balance: %d}\n",
		view.AccountID, view.Balance)
	fmt.Println("  last 3 transactions:")
	for _, t := range view.Last3Txns {
		fmt.Printf("    %-9s %d\n", t.Op, t.Amount)
	}

	// Summary of the two patterns demonstrated above.
	fmt.Println("\n=== Summary ===")
	fmt.Println("EVENT SOURCING: the event log is the source of truth — append-only,")
	fmt.Println("immutable, replayable; state is derived by projection, never stored.")
	fmt.Println("CQRS: commands append events (write side); queries hit a separate,")
	fmt.Println("denormalized read model fed by the same events (read side).")
	fmt.Println("FINAL LINE: events are facts you can always replay — rebuild the read")
	fmt.Println("model from the log any time it needs to be.")
}
