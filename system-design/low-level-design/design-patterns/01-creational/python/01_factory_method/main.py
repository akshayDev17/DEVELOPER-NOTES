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
    Pitfall: calling the factory method from the creator's constructor.

PYTHON DETAIL
    * `@final` on admit() is checker-only. Python still lets a subclass override it
      (SneakyGate below does); mypy reports it, the interpreter does not.
    * Pitfall, different failure: Java fields default to null, so the plate came out as
      "nullSAMPLE". A Python attribute that was never assigned does not exist, so the
      same bug is an AttributeError. A class-level default (None) brings the silent
      version back.
    * Idiomatic alternative: classes and functions are values, so the creator can be a
      parameter (FnGate) or a dict of callables (the registry). No subclass per variant.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from enum import Enum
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

    print("01_factory_method: all checks passed")


if __name__ == "__main__":
    main()
