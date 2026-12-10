"""Factory Method (GoF): a creator owns a FIXED algorithm that needs a product;
each subclass decides WHICH product, by overriding one method.

Port of ../../java/01_factory_method/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    The gate and the CSV importer each carry a copy of the same type switch. EV is added
    to one copy and forgotten in the other, so the importer silently bills an EV as a car.

THE FIX
    A  registry-backed simple factory (NOT a GoF pattern): one place, fails loudly.
       Right when DATA picks the class.
    B  Factory Method: EntryGate.admit() is fixed; BikeGate / CarGate / EvGate decide the
       Vehicle. Right when WHICH SUBCLASS YOU INSTANTIATED already says what to build.
    Pitfall: calling the factory method from the creator's constructor. Fixed two ways below.

PYTHON DETAIL
    * `@final` on admit() is checker-only. Python still lets a subclass override it
      (SneakyGate below does); mypy reports it, the interpreter does not.
    * Pitfall, different failure: Java fields default to null, so the plate came out as
      "nullSAMPLE". A Python attribute that was never assigned does not exist, so the
      same bug is an AttributeError. A class-level default (None) brings the silent
      version back.
    * Idiomatic alternative: classes and functions are values, so the creator can be a
      parameter (FnGate) or a dict of callables (the registry). No subclass per variant.
    * The pitfall has two structural exits, both kept below next to the trap
      (PrefixedGate / DefaultedPrefixGate):
        - ProductGate   = Java's fix 1: pass the product FACTORY up, so the base never
          calls a subclass method. Eager, and no null window. In Python this also
          deletes the hierarchy: ProductGate(lambda p: Car("KA-" + p)).
        - SampledGate   = Java's fix 2: build nothing in the constructor, build the
          sample on first use. `cached_property` keeps the attribute call site
          (gate.sample, not gate.sample()) and needs no base __init__ at all.
      A third exit is cheaper but not structural -- the one this file already uses for
      EntryGate: reorder the two statements, super().__init__() after self.prefix =
      prefix. Python allows it (PrefixedGate below cannot use it -- EagerGate owns the
      call), Java cannot (JLS 8.8.7.1: super(...) must be the constructor's first
      statement). It fixes the failure, not the design: subclass state is still read
      while incomplete.
    * Fix 1 is COMPILER-ENFORCED in Java and convention-only here: `this` may not appear
      in a super() argument in Java (JLS 8.8.7.1), whereas Python's `self` is a live
      reference by the time super().__init__(...) is evaluated, so
      `lambda p: Car(self.prefix + p)` is legal and fails at runtime (SelfCapturingGate).
    * cached_property caveats: it is a NON-DATA descriptor, so `gate.sample = x` silently
      shadows the cache (no `final` equivalent); it needs __dict__, so it breaks under
      __slots__; and 3.12's implementation stores without a lock, so two threads can
      both build the sample. The explicit `_sample: Vehicle | None` + sample() method
      costs the call site (gate.sample()) and is the sturdier variant.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from enum import Enum
from functools import cached_property
from typing import Self, final, override


class VehicleType(Enum):
    BIKE = "BIKE"
    CAR = "CAR"
    TRUCK = "TRUCK"
    EV = "EV"


@dataclass(frozen=True)
class Vehicle(ABC):
    plate: str

    @property
    @abstractmethod
    def kind(self) -> VehicleType: ...


@dataclass(frozen=True)
class Bike(Vehicle):
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.BIKE


@dataclass(frozen=True)
class Car(Vehicle):
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.CAR


@dataclass(frozen=True)
class Truck(Vehicle):
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.TRUCK


@dataclass(frozen=True)
class EvCar(Vehicle):
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.EV


@dataclass(frozen=True)
class Ticket:
    id: int
    vehicle: Vehicle


class Before:
    """The wrong first design: the same switch, copied."""

    @staticmethod
    def from_gate(kind: str, plate: str) -> Vehicle:          # copy 1: EV was added here
        match kind:
            case "BIKE": return Bike(plate)
            case "CAR": return Car(plate)
            case "TRUCK": return Truck(plate)
            case "EV": return EvCar(plate)
            case _: raise ValueError(f"unknown type {kind}")

    @staticmethod
    def from_csv(kind: str, plate: str) -> Vehicle:           # copy 2: "default to car" hides the omission
        match kind:
            case "BIKE": return Bike(plate)
            case "TRUCK": return Truck(plate)
            case _: return Car(plate)


class VehicleFactory:
    """After A: one registry. Adding a type is one register() call; a missing one fails loudly."""

    def __init__(self) -> None:
        self._creators: dict[VehicleType, Callable[[str], Vehicle]] = {}

    def register(self, kind: VehicleType, creator: Callable[[str], Vehicle]) -> Self:
        self._creators[kind] = creator
        return self

    def create(self, kind: VehicleType, plate: str) -> Vehicle:
        creator = self._creators.get(kind)
        if creator is None:
            raise ValueError(f"no creator registered for {kind.name}")
        return creator(plate)


class EntryGate(ABC):
    """After B: the Creator. admit() is the invariant algorithm; create_vehicle() is the factory method."""

    def __init__(self) -> None:
        self._next_ticket_id = 1
        self._audit: list[str] = []

    @final
    def admit(self, plate: str) -> Ticket:
        if not plate.strip():
            raise ValueError("plate required")
        vehicle = self.create_vehicle(plate)                  # <- the factory method
        self._audit.append(f"{type(self).__name__} admitted {vehicle.kind.name} {plate}")
        ticket = Ticket(self._next_ticket_id, vehicle)
        self._next_ticket_id += 1
        return ticket

    @abstractmethod
    def create_vehicle(self, plate: str) -> Vehicle: ...      # subclasses decide the product

    def audit(self) -> list[str]:
        return list(self._audit)


class BikeGate(EntryGate):
    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return Bike(plate)


class CarGate(EntryGate):
    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return Car(plate)


class EvGate(EntryGate):
    """Added later: one new class. EntryGate, BikeGate and CarGate are not edited."""

    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return EvCar(plate)


class SneakyGate(CarGate):
    """@final is checker-only: this runs. mypy flags the override; the ignore keeps the file clean."""

    @override  # type: ignore[misc]
    def admit(self, plate: str) -> Ticket:
        return Ticket(0, Car(plate))


class FnGate(EntryGate):
    """Idiomatic alternative: pass the creating function instead of writing a subclass per variant."""

    def __init__(self, create: Callable[[str], Vehicle]) -> None:
        super().__init__()
        self._create = create

    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return self._create(plate)


class EagerGate(ABC):
    """Pitfall: the constructor calls the factory method before the subclass is initialised."""

    def __init__(self) -> None:
        self.sample = self.create_vehicle("SAMPLE")

    @abstractmethod
    def create_vehicle(self, plate: str) -> Vehicle: ...


class PrefixedGate(EagerGate):
    def __init__(self, prefix: str) -> None:
        super().__init__()                                    # the factory method runs here...
        self.prefix = prefix                                  # ...before this line

    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return Car(self.prefix + plate)


class DefaultedPrefixGate(EagerGate):
    prefix: str | None = None                                 # class-level default: Python's "null"

    def __init__(self, prefix: str) -> None:
        super().__init__()
        self.prefix = prefix

    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return Car(f"{self.prefix}{plate}")


class ProductGate:
    """Fix 1 (Java: ProductGate). Eager, but the base calls a FUNCTION it was handed, not an override.

    Whatever the product needs travels UP through super(), because the base constructor runs
    first. Nothing is read from the subclass before the subclass body has run, so there is no
    null window to observe. In Python the abstract hook disappears with it:
    ProductGate(lambda plate: Car("KA-" + plate)) is the whole eager, prefixed creator.
    """

    def __init__(self, product: Callable[[str], Vehicle]) -> None:
        self.sample = product("SAMPLE")                       # a function, not create_vehicle()


class ProductPrefixedGate(ProductGate):
    def __init__(self, prefix: str) -> None:
        super().__init__(lambda plate: Car(prefix + plate))   # closes over the PARAMETER, not self
        self.prefix = prefix


class SelfCapturingGate(ProductGate):
    """Fix 1's discipline is unenforced here: the same line that works in Java is legal and dies."""

    def __init__(self, prefix: str) -> None:
        super().__init__(lambda plate: Car(self.prefix + plate))  # captures self -> AttributeError
        self.prefix = prefix


class SampledGate(ABC):
    """Fix 2 (Java: SampledGate). EagerGate with its __init__ deleted.

    The constructor builds nothing, so the first read of `sample` can only happen on a fully
    initialised object. cached_property keeps the attribute call site (`gate.sample`), and since
    no base __init__ exists, a rigid super() chain has nothing to get wrong.

    Costs: the sample is no longer built at construction time (the failure moves to first use),
    and `sample` gets none of Java's `final` protection -- see the module docstring.
    """

    @cached_property
    def sample(self) -> Vehicle:
        return self.create_vehicle("SAMPLE")

    @abstractmethod
    def create_vehicle(self, plate: str) -> Vehicle: ...


class LazyPrefixGate(SampledGate):
    def __init__(self, prefix: str) -> None:
        super().__init__()                                    # ordering no longer matters
        self.prefix = prefix

    @override
    def create_vehicle(self, plate: str) -> Vehicle:
        return Car(self.prefix + plate)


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
    # Before: the two copies drift
    from_gate = Before.from_gate("EV", "KA01EV0001").kind
    from_csv = Before.from_csv("EV", "KA01EV0001").kind
    print(f"before: gate says {from_gate.name}, CSV importer says {from_csv.name}")
    check(from_gate is VehicleType.EV and from_csv is VehicleType.CAR, "before: the copies should drift")

    # After A: one registry, data-driven, fails loudly
    factory = VehicleFactory().register(VehicleType.BIKE, Bike).register(VehicleType.CAR, Car)
    check(factory.create(VehicleType.CAR, "A").kind is VehicleType.CAR, "A: car")
    error = expect_error(ValueError, lambda: factory.create(VehicleType.EV, "B"))
    print(f"after A: {error}")
    factory.register(VehicleType.EV, EvCar)                   # the whole change for EV
    check(factory.create(VehicleType.EV, "B").kind is VehicleType.EV, "A: ev after register")

    # After B: Factory Method
    car_gate, ev_gate = CarGate(), EvGate()
    check(car_gate.admit("KA01AB1234").vehicle.kind is VehicleType.CAR, "B: car gate builds a car")
    check(ev_gate.admit("KA01EV0001").vehicle.kind is VehicleType.EV, "B: ev gate builds an ev")
    check(ev_gate.admit("KA01EV0002").id == 2, "B: the shared algorithm numbers tickets")
    check(len(ev_gate.audit()) == 2, "B: the shared algorithm audits every admission")
    error = expect_error(ValueError, lambda: car_gate.admit(" "))
    print(f"after B: {error}")

    # Python only: @final does not stop a subclass at runtime; FnGate replaces one-subclass-per-variant
    check(SneakyGate().admit("X").id == 0, "@final is checker-only: the override ran")
    fn_ticket = FnGate(EvCar).admit("KA01EV0003")
    check(fn_ticket.vehicle.kind is VehicleType.EV and fn_ticket.id == 1, "FnGate: shared algorithm, no subclass")

    # Pitfall
    attribute_error = expect_error(AttributeError, lambda: PrefixedGate("KA-"))
    print(f"pitfall: factory method called from the constructor -> AttributeError: {attribute_error}")
    sample = DefaultedPrefixGate("KA-").sample.plate
    print(f"pitfall: with a class-level default the plate is '{sample}' (Java printed 'nullSAMPLE')")
    check(sample == "NoneSAMPLE", "pitfall: prefix was still the class default")

    # Fix 1: the product factory travels up through super(), so nothing is read too early
    product_gate = ProductPrefixedGate("KA-")
    print(f"fix 1: eager sample from a function passed to super() -> '{product_gate.sample.plate}'")
    check(product_gate.sample.plate == "KA-SAMPLE", "fix 1: the base built the sample correctly")
    plain_gate = ProductGate(lambda plate: Car("KA-" + plate))    # no subclass needed at all
    check(plain_gate.sample.plate == "KA-SAMPLE", "fix 1: one class and one lambda is enough")
    capture_error = expect_error(AttributeError, lambda: SelfCapturingGate("KA-"))
    print(f"fix 1: capturing self instead compiles and fails at runtime -> AttributeError: {capture_error}")

    # Fix 2: nothing is built during construction; the sample is built on first use
    lazy_gate = LazyPrefixGate("KA-")
    print(f"fix 2: sample built after construction -> '{lazy_gate.sample.plate}'")
    check(lazy_gate.sample.plate == "KA-SAMPLE", "fix 2: the sample was built on a finished object")
    check(lazy_gate.sample is lazy_gate.sample, "fix 2: the sample is built once, then cached")

    print("01_factory_method: all checks passed")


if __name__ == "__main__":
    main()
