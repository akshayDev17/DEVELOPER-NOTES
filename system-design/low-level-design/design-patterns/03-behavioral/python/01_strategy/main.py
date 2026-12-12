"""Strategy (GoF): put each interchangeable algorithm behind one interface; the caller holds
the interface and is never edited when a new algorithm arrives.

Port of ../../java/01_strategy/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    ExitGate.fee(...) switches on a rule tag. Every new pricing rule edits the gate, and the
    gate (which every exit passes through) must be re-tested.

THE FIX
    PricingStrategy + one class per rule. FirstHourFree is added as a NEW class; ExitGate is
    not touched. The one remaining `if` (weekday vs weekend) lives in one small strategy that
    is allowed to know both.

Also shown: a bare function is a strategy (no class, no adapter); two hourly rates are ONE
class with data, not two classes; the parameter object (ParkingSession) that keeps rules
independent of the gate; a second strategy family (slot allocation).

PYTHON DETAIL
    * The strategy method is __call__, not Java's priceCents(). A strategy is just "a
      callable", so a bare lambda is a strategy with no class -- Python's structural answer
      to Java's @FunctionalInterface + lambda. ExitGate therefore holds
      Callable[[ParkingSession], int], and the ABC below only documents the class-based
      strategies (Hourly/Flat/...); nothing does isinstance(...) on it.
    * Java's Objects.requireNonNull at wiring time -> an eager `if pricing is None: raise
      TypeError`. Without the guard Python would not fail until the first exit (a bare None
      is callable-checked only when called), moving the failure from wiring to first use.
    * Optional<Slot> -> Slot | None, with min(...)/max(... default=None) replacing
      stream().min/max.
    * Duration.ofMinutes + DayOfWeek -> a plain int of minutes plus an Enum with is_weekend
      (Python has no java.time).

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from enum import Enum
from typing import override


class VehicleType(Enum):
    BIKE = "BIKE"
    CAR = "CAR"
    EV = "EV"


class DayOfWeek(Enum):
    MONDAY = "MONDAY"
    TUESDAY = "TUESDAY"
    WEDNESDAY = "WEDNESDAY"
    THURSDAY = "THURSDAY"
    FRIDAY = "FRIDAY"
    SATURDAY = "SATURDAY"
    SUNDAY = "SUNDAY"


@dataclass(frozen=True)
class ParkingSession:
    """Everything any pricing rule may need. Adding a field here does not edit existing rules."""

    type: VehicleType
    stay_minutes: int
    day: DayOfWeek

    def billable_hours(self) -> int:
        return (self.stay_minutes + 59) // 60   # round up: 61 min -> 2 h

    def is_weekend(self) -> bool:
        return self.day in (DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)


class Rule(Enum):
    HOURLY = "HOURLY"
    WEEKEND_FLAT = "WEEKEND_FLAT"


class Before:
    """The wrong first design: the gate switches on a rule tag."""

    class ExitGate:
        def fee(self, rule: Rule, s: ParkingSession) -> int:
            match rule:
                case Rule.HOURLY:
                    return s.billable_hours() * 200
                case Rule.WEEKEND_FLAT:
                    return 500
                case _:
                    return -1
            # "First hour free" means a new Rule constant AND a new case here: the gate is edited.


class PricingStrategy(ABC):
    """The interface the gate holds. A strategy is a callable: implement __call__."""

    @abstractmethod
    def __call__(self, s: ParkingSession) -> int: ...


@dataclass(frozen=True)
class HourlyPricing(PricingStrategy):
    """Data, not a subclass: 200 and 300 cents/hour are the same rule with a different number."""

    cents_per_hour: int

    @override
    def __call__(self, s: ParkingSession) -> int:
        return s.billable_hours() * self.cents_per_hour


@dataclass(frozen=True)
class FlatPricing(PricingStrategy):
    cents: int

    @override
    def __call__(self, s: ParkingSession) -> int:
        return self.cents


@dataclass(frozen=True)
class DayBasedPricing(PricingStrategy):
    """A strategy may be built from strategies; this is the single place that knows about weekends."""

    weekday: PricingStrategy
    weekend: PricingStrategy

    @override
    def __call__(self, s: ParkingSession) -> int:
        return (self.weekend if s.is_weekend() else self.weekday)(s)


class ExitGate:
    """The context. It depends on the interface only and is never edited for a new rule."""

    def __init__(self, pricing: Callable[[ParkingSession], int]) -> None:
        if pricing is None:                              # fail at wiring time, not at the first exit
            raise TypeError("pricing")
        self._pricing = pricing

    def charge(self, s: ParkingSession) -> int:
        return self._pricing(s)


@dataclass(frozen=True)
class FirstHourFreePricing(PricingStrategy):
    """v2: the new requirement. Nothing above this line changes."""

    cents_per_hour: int

    @override
    def __call__(self, s: ParkingSession) -> int:
        return max(0, s.billable_hours() - 1) * self.cents_per_hour


@dataclass(frozen=True)
class Slot:
    id: str
    distance_from_entrance: int
    free: bool


# A second strategy family: which slot to hand out. Optional<Slot> -> Slot | None.
SlotAllocation = Callable[[list[Slot]], Slot | None]


def nearest(slots: list[Slot]) -> Slot | None:
    free = [s for s in slots if s.free]
    return min(free, key=lambda s: s.distance_from_entrance, default=None)


def farthest(slots: list[Slot]) -> Slot | None:
    free = [s for s in slots if s.free]
    return max(free, key=lambda s: s.distance_from_entrance, default=None)


def session(day: DayOfWeek, minutes: int) -> ParkingSession:
    return ParkingSession(VehicleType.CAR, minutes, day)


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
    # ---- before: works, but a new rule means editing the gate ----
    old_gate = Before.ExitGate()
    check(old_gate.fee(Rule.HOURLY, session(DayOfWeek.MONDAY, 90)) == 400, "before: hourly")
    check(old_gate.fee(Rule.WEEKEND_FLAT, session(DayOfWeek.SUNDAY, 90)) == 500, "before: flat")

    # ---- after ----
    weekday_hourly = HourlyPricing(200)
    standard = DayBasedPricing(weekday_hourly, FlatPricing(500))
    gate = ExitGate(standard)

    check(gate.charge(session(DayOfWeek.MONDAY, 60)) == 200, "60 min is exactly 1 hour")
    check(gate.charge(session(DayOfWeek.MONDAY, 61)) == 400, "61 min rounds up to 2 hours")
    check(gate.charge(session(DayOfWeek.SATURDAY, 600)) == 500, "weekend is flat however long")

    # v2: a new rule is a new class. The gate class is not edited; only the wiring line changes.
    promo_gate = ExitGate(FirstHourFreePricing(200))
    check(promo_gate.charge(session(DayOfWeek.MONDAY, 30)) == 0, "first hour free: 30 min")
    check(promo_gate.charge(session(DayOfWeek.MONDAY, 90)) == 200, "first hour free: 90 min = 1 paid hour")

    # two hourly rates are ONE class with different data, not two subclasses
    check(HourlyPricing(300)(session(DayOfWeek.MONDAY, 60)) == 300, "same rule, other rate")

    # a lambda is a strategy (the interface has one method)
    ev_night: Callable[[ParkingSession], int] = lambda s: 0 if s.type is VehicleType.EV else 300
    lambda_gate = ExitGate(ev_night)
    check(lambda_gate.charge(ParkingSession(VehicleType.EV, 180, DayOfWeek.MONDAY)) == 0, "lambda: EV free")
    check(lambda_gate.charge(session(DayOfWeek.MONDAY, 180)) == 300, "lambda: car pays")

    # wiring-time failure, not first-exit failure
    error = expect_error(TypeError, lambda: ExitGate(None))  # type: ignore[arg-type]
    print(f"wiring: {type(error).__name__}: {error}")

    # second family: allocation
    slots = [Slot("A1", 5, True), Slot("A2", 1, False), Slot("B1", 9, True), Slot("B2", 3, True)]
    nearest_slot = nearest(slots)
    farthest_slot = farthest(slots)
    check(nearest_slot is not None and nearest_slot.id == "B2", "nearest free skips occupied A2")
    check(farthest_slot is not None and farthest_slot.id == "B1", "farthest free")
    check(nearest([]) is None, "no slots: None, not a crash")

    print("01_strategy: all checks passed")


if __name__ == "__main__":
    main()
