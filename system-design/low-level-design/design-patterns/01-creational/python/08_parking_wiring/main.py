"""Worked example: the parking lot, with the five creational patterns put where they earn their place.

Port of ../../java/08_parking_wiring/Main.java. Needs Python 3.12+ (typing.Self, typing.override).

    Builder           LotConfig        many parameters, rules across fields, validated once
    Prototype         Floor            the layout is expensive to load, so load once and copy per floor
    Abstract Factory  RegionFactory    plate rules, tariff and receipt must belong to the same region
    Simple factory    VehicleFactory   the vehicle type arrives as DATA (a sensor code), so no subclass can decide it
    Singleton         DECLINED         "one lot" is a decision made in assemble(), the composition root

PYTHON DETAIL
    * Java's two Floor constructors become a constructor plus a classmethod (no overloading).
    * Java's anonymous RegionFactory of lambdas becomes a small ABC whose methods return
      callables. A frozen record of functions would do too (see 02_abstract_factory).
    * Idiomatic alternative (LotConfigKw, bottom of the file): a keyword-only frozen dataclass
      validating in __post_init__ replaces the builder. See 03_builder for why that is stronger.
    * Nothing here is a Singleton: ParkingLot is a plain class. assemble() called twice gives
      two independent lots, which is what a test needs.

Run:  python3 main.py
"""
import re
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import asdict, dataclass
from enum import Enum
from typing import ClassVar, Self, override


class VehicleType(Enum):
    BIKE = "BIKE"
    CAR = "CAR"
    EV = "EV"


@dataclass(frozen=True)
class Vehicle:
    plate: str
    kind: VehicleType


class VehicleFactory:
    """Simple factory: data (a sensor code) picks the type. Unknown codes fail loudly."""
    _CODES: ClassVar[dict[str, VehicleType]] = {"B": VehicleType.BIKE, "C": VehicleType.CAR, "E": VehicleType.EV}

    @staticmethod
    def from_sensor(code: str, plate: str) -> Vehicle:
        kind = VehicleFactory._CODES.get(code)
        if kind is None:
            raise ValueError(f"unknown sensor code {code}")
        return Vehicle(plate, kind)


# ---------------------------------------------------------------- Abstract Factory

class RegionFactory(ABC):
    """One region = one consistent family of plate rule, tariff and receipt layout."""

    @abstractmethod
    def plate_validator(self) -> Callable[[str], bool]: ...

    @abstractmethod
    def tariff(self) -> Callable[[int], int]: ...                       # hours -> fee in minor units

    @abstractmethod
    def receipt(self) -> Callable[[str, int], str]: ...

    @staticmethod
    def for_region(code: str) -> "RegionFactory":
        if code != "IN":
            raise ValueError(f"unknown region {code}")
        return IndiaFactory()


class IndiaFactory(RegionFactory):
    _PLATE = re.compile(r"[A-Z]{2}\d{2}[A-Z]{1,2}\d{4}")

    @override
    def plate_validator(self) -> Callable[[str], bool]:
        return lambda plate: self._PLATE.fullmatch(plate) is not None

    @override
    def tariff(self) -> Callable[[int], int]:
        return lambda hours: 2000 * hours

    @override
    def receipt(self) -> Callable[[str, int], str]:
        return lambda plate, fee: f"{plate}: Rs {fee // 100}.{fee % 100:02d} incl. GST @18%"


# ---------------------------------------------------------------- Builder

@dataclass(frozen=True, kw_only=True)
class LotConfig:
    name: str
    region: str
    floors: int
    spots_per_floor: int
    ev_spots_per_floor: int = 0

    @staticmethod
    def builder(name: str, region: str, floors: int, spots_per_floor: int) -> "LotConfigBuilder":
        return LotConfigBuilder(name, region, floors, spots_per_floor)


class LotConfigBuilder:
    def __init__(self, name: str, region: str, floors: int, spots_per_floor: int) -> None:
        self._name, self._region, self._floors, self._spots_per_floor = name, region, floors, spots_per_floor
        self._ev_spots_per_floor = 0

    def ev_spots_per_floor(self, n: int) -> Self:
        self._ev_spots_per_floor = n
        return self

    def build(self) -> LotConfig:
        if self._floors < 1 or self._spots_per_floor < 1:
            raise ValueError("need at least one floor and one spot")
        if self._ev_spots_per_floor > self._spots_per_floor:
            raise ValueError("ev_spots_per_floor exceeds spots_per_floor")
        return LotConfig(name=self._name, region=self._region, floors=self._floors,
                         spots_per_floor=self._spots_per_floor, ev_spots_per_floor=self._ev_spots_per_floor)


# ---------------------------------------------------------------- Prototype

@dataclass(eq=False)                                                    # identity equality, like a Java object
class Spot:
    ev: bool
    parked: Vehicle | None = None

    def copy_empty(self) -> "Spot":                                     # a copy starts empty
        return Spot(self.ev)


class Floor:
    def __init__(self, name: str, spots: list[Spot]) -> None:
        self.name = name
        self._spots = list(spots)

    @classmethod
    def from_prototype(cls, prototype: "Floor", new_name: str) -> "Floor":
        return cls(new_name, [s.copy_empty() for s in prototype._spots])

    @property
    def spot_count(self) -> int:
        return len(self._spots)

    @property
    def occupied(self) -> int:
        return sum(1 for s in self._spots if s.parked is not None)

    def first_free(self, needs_ev: bool) -> Spot | None:
        return next((s for s in self._spots if s.parked is None and (not needs_ev or s.ev)), None)


class LayoutLoader:
    """Stand-in for the expensive layout load."""
    loads: ClassVar[int] = 0

    @classmethod
    def load(cls, cfg: LotConfig) -> Floor:
        cls.loads += 1
        return Floor("template", [Spot(i < cfg.ev_spots_per_floor) for i in range(cfg.spots_per_floor)])


# ---------------------------------------------------------------- the lot itself: a plain class

@dataclass(frozen=True)
class Ticket:
    id: int
    spot: Spot
    vehicle: Vehicle


class ParkingLot:
    def __init__(self, floors: list[Floor], region: RegionFactory) -> None:   # everything it needs comes in
        self.floors = floors
        self._is_valid_plate = region.plate_validator()
        self._fee_minor = region.tariff()
        self._format_receipt = region.receipt()
        self._next_ticket_id = 1

    def park(self, v: Vehicle) -> Ticket | None:
        if not self._is_valid_plate(v.plate):
            raise ValueError(f"invalid plate {v.plate}")
        for floor in self.floors:
            free = floor.first_free(v.kind is VehicleType.EV)
            if free is not None:
                free.parked = v
                ticket = Ticket(self._next_ticket_id, free, v)
                self._next_ticket_id += 1
                return ticket
        return None

    def exit(self, t: Ticket, hours: int) -> str:
        t.spot.parked = None
        return self._format_receipt(t.vehicle.plate, self._fee_minor(hours))


def assemble(cfg: LotConfig) -> ParkingLot:
    """The composition root: the one place that decides what exists and how it is connected."""
    template = LayoutLoader.load(cfg)                                   # expensive: once
    floors = [Floor.from_prototype(template, f"F{i}") for i in range(1, cfg.floors + 1)]
    return ParkingLot(floors, RegionFactory.for_region(cfg.region))


# ---- Idiomatic alternative to the builder: keyword-only frozen dataclass, rules in __post_init__ ----
@dataclass(frozen=True, kw_only=True)
class LotConfigKw:
    name: str
    region: str
    floors: int
    spots_per_floor: int
    ev_spots_per_floor: int = 0

    def __post_init__(self) -> None:
        if self.floors < 1 or self.spots_per_floor < 1:
            raise ValueError("need at least one floor and one spot")
        if self.ev_spots_per_floor > self.spots_per_floor:
            raise ValueError("ev_spots_per_floor exceeds spots_per_floor")


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def required[T](value: T | None) -> T:
    if value is None:
        raise AssertionError("expected a value")
    return value


def expect_error[E: BaseException](exc_type: type[E], fn: Callable[[], object]) -> E:
    try:
        fn()
    except exc_type as error:
        return error
    raise AssertionError(f"expected {exc_type.__name__}")


def main() -> None:
    cfg = LotConfig.builder("Mall", "IN", 3, 4).ev_spots_per_floor(1).build()
    lot = assemble(cfg)

    check(LayoutLoader.loads == 1 and len(lot.floors) == 3 and lot.floors[2].spot_count == 4, "built from config, one load")

    # 3 floors x 1 EV spot: the first three EVs fill one EV spot per floor; a fourth has nowhere to go
    e1 = required(lot.park(VehicleFactory.from_sensor("E", "KA01EV0001")))
    e2 = required(lot.park(VehicleFactory.from_sensor("E", "KA01EV0002")))
    e3 = required(lot.park(VehicleFactory.from_sensor("E", "KA01EV0003")))
    check(lot.park(VehicleFactory.from_sensor("E", "KA01EV0004")) is None, "a fourth EV finds no EV spot")
    check(lot.floors[0].occupied == 1 and lot.floors[1].occupied == 1, "copied floors are independent")
    check(e1.id == 1 and e3.id == 3 and e2.spot is not e1.spot, "tickets and spots")

    # a car still fits in an ordinary spot, then leaves; the region's tariff and receipt format apply
    car = required(lot.park(VehicleFactory.from_sensor("C", "KA01AB1234")))
    receipt = lot.exit(car, 2)
    print(receipt)
    check(receipt == "KA01AB1234: Rs 40.00 incl. GST @18%", "region receipt")

    # failures are loud
    print(expect_error(ValueError, lambda: lot.park(Vehicle("bad plate", VehicleType.CAR))))
    print(expect_error(ValueError, lambda: VehicleFactory.from_sensor("Z", "X")))
    print(expect_error(ValueError, lambda: LotConfig.builder("Mall", "IN", 3, 4).ev_spots_per_floor(9).build()))

    # no Singleton: assembling twice gives two independent lots, which is what a test needs
    another = assemble(cfg)
    check(another is not lot and another.floors[0].occupied == 0, "assemble() twice -> independent lots")

    # idiomatic alternative: same rules, no builder class
    kw = LotConfigKw(name="Mall", region="IN", floors=3, spots_per_floor=4, ev_spots_per_floor=1)
    check(asdict(kw) == asdict(cfg), "alt: kw-only dataclass holds the same values as the built config")
    expect_error(ValueError, lambda: LotConfigKw(name="Mall", region="IN", floors=3, spots_per_floor=4, ev_spots_per_floor=9))

    print("08_parking_wiring: all checks passed")


if __name__ == "__main__":
    main()
