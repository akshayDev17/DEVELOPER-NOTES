"""State (GoF): the same object behaves differently depending on where it is in its lifecycle, and the
object itself moves between phases. Each phase becomes a class (one COLUMN of the
state x operation table); the context forwards every call to the current one.

Port of ../../java/03_state/Main.java. Needs Python 3.12+ (PEP 695 generics).

The domain is a parking TICKET (ISSUED -> PAID -> EXITED, or LOST); three designs run the SAME
scenario, and the last two contrast State against Strategy:

  A  enum + match in every operation   (the state x operation table smeared across methods)
  B  State pattern                     (one class per state)
  C  transition table                  (enum + dict; fine while states differ only in which
                                        transitions are allowed)

The rule that separates C from B: in LOST, pay() needs the penalty fee; in ISSUED any positive
amount will do. That is state-specific BEHAVIOUR, not just an allowed transition, and C has to
smuggle it back in as an `if status == LOST`.

PYTHON DETAIL
    * Java's `static final IssuedState INSTANCE` becomes a module-level singleton (ISSUED_STATE),
      the same spelling 04_singleton uses for EAGER. Stateless states are shared, so one instance
      serves every ticket. The forward references (IssuedState.pay returns PAID_STATE) are fine:
      names in a method body are resolved at call time, not at class creation.
    * Java's `default` methods on TicketState become concrete methods on an ABC that raise
      IllegalTransition; a state overrides only what it allows. The abstract status() is what the
      default methods use to name the state in the error.
    * Python's match (3.10+) is a statement like Java's switch; a case that is not listed still
      falls to `case _`, so the "a NEW status silently lands here" hazard is identical.
    * The context (TicketWithStates) exposes no way to set the state: only operations move it,
      exactly as in Java.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from enum import Enum
from typing import Protocol, override

LOST_FEE_CENTS = 2000


class Status(Enum):
    ISSUED = "ISSUED"
    PAID = "PAID"
    EXITED = "EXITED"
    LOST = "LOST"


class IllegalTransition(Exception):
    def __init__(self, op: str, status: Status, why: str = "") -> None:
        message = f"{op} not allowed in {status.name}"
        if why:
            message += f" ({why})"
        super().__init__(message)


class TicketLifecycle(Protocol):
    """The three designs share this shape so one scenario can drive all of them."""

    def pay(self, cents: int) -> None: ...
    def exit(self) -> None: ...
    def report_lost(self) -> None: ...
    def status(self) -> Status: ...


# ---------------------------------------------------------------- A: enum + switch

class TicketWithSwitch:
    """A: the state x operation table, smeared across three methods."""

    def __init__(self) -> None:
        self._status = Status.ISSUED

    def pay(self, cents: int) -> None:
        match self._status:
            case Status.ISSUED:
                if cents <= 0:
                    raise IllegalTransition("pay", self._status, "amount must be positive")
                self._status = Status.PAID
            case Status.LOST:
                if cents < LOST_FEE_CENTS:
                    raise IllegalTransition("pay", self._status, f"lost-ticket fee is {LOST_FEE_CENTS}")
                self._status = Status.PAID
            case _:
                raise IllegalTransition("pay", self._status)   # a NEW status silently lands here

    def exit(self) -> None:
        if self._status is not Status.PAID:
            raise IllegalTransition("exit", self._status)
        self._status = Status.EXITED

    def report_lost(self) -> None:
        if self._status is not Status.ISSUED:
            raise IllegalTransition("reportLost", self._status)
        self._status = Status.LOST

    def status(self) -> Status:
        return self._status


# ---------------------------------------------------------------- B: State pattern

class TicketState(ABC):
    """Every operation defaults to "not allowed"; a state overrides only what it allows."""

    @abstractmethod
    def status(self) -> Status: ...

    def pay(self, cents: int) -> "TicketState":
        raise IllegalTransition("pay", self.status())

    def exit(self) -> "TicketState":
        raise IllegalTransition("exit", self.status())

    def report_lost(self) -> "TicketState":
        raise IllegalTransition("reportLost", self.status())


class IssuedState(TicketState):
    @override
    def status(self) -> Status:
        return Status.ISSUED

    @override
    def pay(self, cents: int) -> "TicketState":
        if cents <= 0:
            raise IllegalTransition("pay", self.status(), "amount must be positive")
        return PAID_STATE                                       # the state names its successor

    @override
    def report_lost(self) -> "TicketState":
        return LOST_STATE


ISSUED_STATE = IssuedState()                                   # no per-ticket data: one shared instance


class PaidState(TicketState):
    @override
    def status(self) -> Status:
        return Status.PAID

    @override
    def exit(self) -> "TicketState":
        return EXITED_STATE


PAID_STATE = PaidState()


class LostState(TicketState):
    @override
    def status(self) -> Status:
        return Status.LOST

    @override
    def pay(self, cents: int) -> "TicketState":
        if cents < LOST_FEE_CENTS:
            raise IllegalTransition("pay", self.status(), f"lost-ticket fee is {LOST_FEE_CENTS}")
        return PAID_STATE


LOST_STATE = LostState()


class ExitedState(TicketState):
    @override
    def status(self) -> Status:
        return Status.EXITED                                    # terminal: everything stays illegal


EXITED_STATE = ExitedState()


FeeRule = Callable[[int], int]                                 # a Strategy, held next to the state


class TicketWithStates:
    """Context for B. There is NO public way to set the state; only operations move it."""

    def __init__(self, fee_rule: FeeRule) -> None:
        self._state: TicketState = ISSUED_STATE
        self._fee_rule = fee_rule

    def pay(self, cents: int) -> None:
        self._state = self._state.pay(cents)

    def exit(self) -> None:
        self._state = self._state.exit()

    def report_lost(self) -> None:
        self._state = self._state.report_lost()

    def status(self) -> Status:
        return self._state.status()

    def set_fee_rule(self, rule: FeeRule) -> None:
        self._fee_rule = rule                                    # Strategy: the CLIENT replaces it, on purpose

    def fee_rule(self) -> FeeRule:
        return self._fee_rule

    def current_state(self) -> TicketState:
        return self._state

    def fee_for(self, minutes: int) -> int:
        return self._fee_rule(minutes)


# ---------------------------------------------------------------- C: transition table

class Event(Enum):
    PAY = "PAY"
    EXIT = "EXIT"
    REPORT_LOST = "REPORT_LOST"


class TicketWithTable:
    """C: which transitions exist is data; behaviour that varies per state is not."""

    NEXT: dict[Status, dict[Event, Status]] = {
        Status.ISSUED: {Event.PAY: Status.PAID, Event.REPORT_LOST: Status.LOST},
        Status.PAID: {Event.EXIT: Status.EXITED},
        Status.LOST: {Event.PAY: Status.PAID},
        Status.EXITED: {},
    }

    def __init__(self) -> None:
        self._status = Status.ISSUED

    def _fire(self, event: Event, op: str, cents: int) -> None:
        nxt = self.NEXT[self._status].get(event)
        if nxt is None:
            raise IllegalTransition(op, self._status)
        # The table cannot express this. It is the `if (status == ...)` coming back:
        if event is Event.PAY and self._status is Status.ISSUED and cents <= 0:
            raise IllegalTransition(op, self._status, "amount must be positive")
        if event is Event.PAY and self._status is Status.LOST and cents < LOST_FEE_CENTS:
            raise IllegalTransition(op, self._status, f"lost-ticket fee is {LOST_FEE_CENTS}")
        self._status = nxt

    def pay(self, cents: int) -> None:
        self._fire(Event.PAY, "pay", cents)

    def exit(self) -> None:
        self._fire(Event.EXIT, "exit", 0)

    def report_lost(self) -> None:
        self._fire(Event.REPORT_LOST, "reportLost", 0)

    def status(self) -> Status:
        return self._status


# ---------------------------------------------------------------- harness

def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def expect_error[E: BaseException](exc_type: type[E], fn: Callable[[], object]) -> E:
    try:
        fn()
    except exc_type as error:
        return error
    raise AssertionError(f"expected {exc_type.__name__}")


def run_scenario(label: str, factory: Callable[[], TicketLifecycle]) -> None:
    """The same scenario against any implementation."""
    # happy path
    t = factory()
    check(t.status() is Status.ISSUED, f"{label}: starts ISSUED")
    check(expect_error(IllegalTransition, t.exit).args[0] == "exit not allowed in ISSUED",
          f"{label}: cannot exit before paying")
    t.pay(300)
    check(t.status() is Status.PAID, f"{label}: paid")
    check(expect_error(IllegalTransition, lambda: t.pay(300)).args[0] == "pay not allowed in PAID",
          f"{label}: no double payment")
    t.exit()
    check(t.status() is Status.EXITED, f"{label}: exited")
    check(expect_error(IllegalTransition, t.exit).args[0] == "exit not allowed in EXITED",
          f"{label}: terminal")
    check(expect_error(IllegalTransition, t.report_lost).args[0] == "reportLost not allowed in EXITED",
          f"{label}: terminal")

    # lost path: pay() behaves differently in LOST than in ISSUED
    lost = factory()
    check("amount must be positive" in expect_error(IllegalTransition, lambda: lost.pay(0)).args[0],
          f"{label}: ISSUED rejects 0")
    lost.report_lost()
    check(lost.status() is Status.LOST, f"{label}: lost")
    check("lost-ticket fee is 2000" in expect_error(IllegalTransition, lambda: lost.pay(300)).args[0],
          f"{label}: LOST needs the penalty, 300 is not enough")
    lost.pay(2000)
    check(lost.status() is Status.PAID, f"{label}: penalty accepted")
    check(expect_error(IllegalTransition, lost.report_lost).args[0] == "reportLost not allowed in PAID",
          f"{label}: cannot lose a paid ticket")
    lost.exit()
    check(lost.status() is Status.EXITED, f"{label}: exited after penalty")


def main() -> None:
    def hourly(minutes: int) -> int:
        return (minutes + 59) // 60 * 200

    run_scenario("A switch", TicketWithSwitch)
    run_scenario("B state ", lambda: TicketWithStates(hourly))
    run_scenario("C table ", TicketWithTable)

    # ---- Strategy vs State: identical shape, different owner of the change ----
    ticket = TicketWithStates(hourly)
    state_before = ticket.current_state()
    rule_before = ticket.fee_rule()
    ticket.pay(300)
    ticket.exit()
    check(ticket.current_state() is not state_before,
          "State: the held object changed as a SIDE EFFECT of operations")
    check(ticket.fee_rule() is rule_before,
          "Strategy: the held object did not change; nothing the client did asked for it")
    check(ticket.fee_for(90) == 400, "strategy still computes")
    ticket.set_fee_rule(lambda minutes: 0)                     # only a deliberate client call replaces a strategy
    check(ticket.fee_rule() is not rule_before and ticket.fee_for(90) == 0,
          "Strategy: replaced only by an explicit set")

    # States know each other (Issued names Paid); strategies never name their siblings.
    check(ISSUED_STATE.pay(300) is PAID_STATE, "state objects name their successors")

    # stateless states are shared, so one instance serves every ticket
    check(TicketWithStates(hourly).current_state() is TicketWithStates(hourly).current_state(),
          "shared state instance")

    print("03_state: all checks passed")


if __name__ == "__main__":
    main()
