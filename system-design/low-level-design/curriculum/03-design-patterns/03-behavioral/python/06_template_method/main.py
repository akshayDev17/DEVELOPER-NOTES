"""Template Method (GoF): a base class owns the ORDER of an algorithm (one final method);
subclasses supply only the steps that differ. "Don't call us, we'll call you": the base
calls the subclass.

Port of ../../java/06_template_method/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    Each (fee rule, payment method) pair is a subclass, and the collect body is
    written twice per method: 2 x 2 = 4 subclasses with duplicated steps.

THE FIX
    One ExitFlow owns validate -> computeFee -> collect -> afterPayment -> open. The
    subclasses fill only computeFee / collect (and optionally afterPayment), so the
    order and the failure policy live in ONE place.

PYTHON DETAIL
    * @final on process() is checker-only: Python still lets a subclass override it.
    * _validate is private by CONVENTION only; Python cannot stop a subclass from
      overriding it the way Java's `private` genuinely does.
    * Java's IllegalArgumentException/IllegalStateException map to ValueError/RuntimeError.
    * Pitfall 4, different failure: Java fields default to null, so Sub printed
      "label=null". A Python attribute that was never assigned does not exist, so the
      same bug is an AttributeError (Sub). A class-level default (None) brings the
      silent version back (DefaultedSub) and prints "label=None".
    * The 2x2 explosion is the same in Python; the strategy alternative
      (ConfigurableExit) collapses the axes into 2 + 2 injected parts, no subclassing.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from typing import final, override


@dataclass(frozen=True)
class Ticket:
    plate: str
    minutes: int


@dataclass(frozen=True)
class Receipt:
    plate: str
    fee_cents: int


class ExitFlow(ABC):
    def __init__(self) -> None:
        self.trace: list[str] = []

    @final
    def process(self, ticket: Ticket) -> Receipt:
        self._validate(ticket)                                     # invariant step: not overridable
        fee = self.compute_fee(ticket)                             # mandatory step
        self.collect(fee)                                          # mandatory step; if it raises, the gate stays shut
        try:
            self.after_payment(ticket, fee)                        # optional hook
        except RuntimeError as error:
            self.trace.append(f"hook failed: {error}")             # policy lives here, once: a paid car is not held up by an SMS
        self.trace.append("gate opens")
        return Receipt(ticket.plate, fee)

    def _validate(self, ticket: Ticket) -> None:
        if ticket.minutes < 0:
            raise ValueError("negative stay")
        self.trace.append("validated")

    @abstractmethod
    def compute_fee(self, ticket: Ticket) -> int: ...

    @abstractmethod
    def collect(self, fee_cents: int) -> None: ...

    def after_payment(self, ticket: Ticket, fee_cents: int) -> None:
        pass                                                       # hook: default does nothing


class HourlyCash(ExitFlow):
    @override
    def compute_fee(self, ticket: Ticket) -> int:
        return (ticket.minutes + 59) // 60 * 200

    @override
    def collect(self, fee_cents: int) -> None:
        self.trace.append(f"cash {fee_cents}")


class HourlyCard(ExitFlow):
    def __init__(self, sms_down: bool) -> None:
        super().__init__()
        self.sms_down = sms_down

    @override
    def compute_fee(self, ticket: Ticket) -> int:
        return (ticket.minutes + 59) // 60 * 200                  # duplicated from HourlyCash

    @override
    def collect(self, fee_cents: int) -> None:
        self.trace.append(f"card {fee_cents}")

    @override
    def after_payment(self, ticket: Ticket, fee_cents: int) -> None:
        if self.sms_down:
            raise RuntimeError("sms vendor down")
        self.trace.append("sms receipt")


class FlatCash(ExitFlow):
    @override
    def compute_fee(self, ticket: Ticket) -> int:
        return 500

    @override
    def collect(self, fee_cents: int) -> None:
        self.trace.append(f"cash {fee_cents}")                     # duplicated from HourlyCash


class FlatCard(ExitFlow):
    @override
    def compute_fee(self, ticket: Ticket) -> int:
        return 500                                                 # duplicated from FlatCash

    @override
    def collect(self, fee_cents: int) -> None:
        self.trace.append(f"card {fee_cents}")                     # duplicated from HourlyCard


class RefusingCollector(ExitFlow):
    @override
    def compute_fee(self, ticket: Ticket) -> int:
        return 100

    @override
    def collect(self, fee_cents: int) -> None:
        raise RuntimeError("card declined")

    @override
    def after_payment(self, ticket: Ticket, fee_cents: int) -> None:
        self.trace.append("should never run")


class ConfigurableExit:
    """The same skeleton with the varying parts passed in. Two axes -> 2 + 2 parts, 1 class."""

    def __init__(self, fee_rule: Callable[[Ticket], int], collector: Callable[[int], None]) -> None:
        self.trace: list[str] = []
        self._fee_rule = fee_rule
        self._collector = collector

    def process(self, ticket: Ticket) -> Receipt:
        fee = self._fee_rule(ticket)
        self._collector(fee)
        self.trace.append("gate opens")
        return Receipt(ticket.plate, fee)


class Base(ABC):
    """Pitfall 4: the base constructor calls an overridable method."""

    def __init__(self) -> None:
        self.log: list[str] = []
        self.init()                                                # dispatches to the SUBCLASS, which is not built yet

    @abstractmethod
    def init(self) -> None: ...


class Sub(Base):
    """Java's version prints "label=null" (fields default to null). Python: the attribute
    is never assigned, so the same bug is an AttributeError."""

    def __init__(self) -> None:
        super().__init__()                                         # init() runs here, reading self.label...
        self.label = "ready"                                       # ...which is assigned only after

    @override
    def init(self) -> None:
        self.log.append(f"label={self.label}")


class DefaultedSub(Base):
    label: str | None = None                                       # class-level default: Python's "null"

    def __init__(self) -> None:
        super().__init__()
        self.label = "ready"

    @override
    def init(self) -> None:
        self.log.append(f"label={self.label}")


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def expect_error[E: BaseException](exc_type: type[E], fn: Callable[[], object]) -> E:
    try:
        fn()
    except exc_type as error:
        return error
    raise AssertionError(f"expected {exc_type.__name__}")


def main() -> None:
    ninety_minutes = Ticket("KA-01", 90)

    # ---- the template fixes the order; subclasses fill the steps ----
    cash = HourlyCash()
    receipt = cash.process(ninety_minutes)
    check(receipt.fee_cents == 400, "hourly: 90 min = 2 hours = 400")
    check(cash.trace == ["validated", "cash 400", "gate opens"], "step order is fixed by the base class")

    # ---- failure policy lives once, in the template ----
    sms_down = HourlyCard(True)
    sms_down.process(ninety_minutes)
    check(sms_down.trace == ["validated", "card 400", "hook failed: sms vendor down", "gate opens"],
          "a failing hook is recorded and the gate still opens")

    sms_up = HourlyCard(False)
    sms_up.process(ninety_minutes)
    check(sms_up.trace == ["validated", "card 400", "sms receipt", "gate opens"], "hook ran")

    declined = RefusingCollector()
    expect_error(RuntimeError, lambda: declined.process(ninety_minutes))
    check(declined.trace == ["validated"], "a failing mandatory step aborts the flow, and the hook did not run")

    expect_error(ValueError, lambda: FlatCash().process(Ticket("KA-02", -5)))
    print("invariant: the validate step cannot be skipped by a subclass")

    # ---- two axes: four subclasses with duplicated bodies, versus 2 + 2 parts ----
    check(FlatCash().process(ninety_minutes).fee_cents == 500, "FlatCash")
    check(FlatCard().process(ninety_minutes).fee_cents == 500, "FlatCard")
    # (HourlyCash, HourlyCard, FlatCash, FlatCard above: 4 classes, and `collect` is written twice per method.)

    paid: list[str] = []
    hourly: Callable[[Ticket], int] = lambda t: (t.minutes + 59) // 60 * 200
    flat: Callable[[Ticket], int] = lambda t: 500
    cash_part: Callable[[int], None] = lambda fee: paid.append(f"cash {fee}")
    card_part: Callable[[int], None] = lambda fee: paid.append(f"card {fee}")
    check(ConfigurableExit(hourly, cash_part).process(ninety_minutes).fee_cents == 400, "hourly + cash")
    check(ConfigurableExit(hourly, card_part).process(ninety_minutes).fee_cents == 400, "hourly + card")
    check(ConfigurableExit(flat, cash_part).process(ninety_minutes).fee_cents == 500, "flat + cash")
    check(ConfigurableExit(flat, card_part).process(ninety_minutes).fee_cents == 500, "flat + card")
    check(paid == ["cash 400", "card 400", "cash 500", "card 500"], "4 combinations from 4 parts, 0 subclasses")

    # ---- pitfall 4: constructor calls an overridable method ----
    attribute_error = expect_error(AttributeError, lambda: Sub())
    print(f"pitfall: init() ran inside Base() -> AttributeError: {attribute_error}")
    defaulted = DefaultedSub()
    check(defaulted.log == ["label=None"], "init() ran inside Base() and saw label == None (Java printed 'null')")
    check(defaulted.label == "ready", "the field is set only after the base constructor returned")

    print("06_template_method: all checks passed")


if __name__ == "__main__":
    main()
