"""Builder has TWO shapes that share a name.

Port of ../../java/03_builder/Main.java. Needs Python 3.12+ (typing.Self, typing.override).

Part A, the fluent builder (Effective Java, Item 2): many parameters, some optional,
rules across fields.
  WRONG FIRST DESIGN  a 6-argument constructor. Two int arguments swapped: it runs, and is wrong.
  THE FIX             named setters, validation once in build(), immutable result.
  Pitfall             a builder that hands its own mutable list to the product lets later
                      builder calls change the "immutable" result.

Part B, the GoF Builder: ONE construction process (the Director), several representations
(the Builders). The result type is NOT on the Builder interface: builders return different types.

PYTHON DETAIL
    * No private constructors. LotConfig(...) can be called directly and skips build();
      the builder is a convention, not a gate. Java's `private LotConfig(Builder)` is
      what made build() the only door.
    * Idiomatic alternative (LotConfigKw): a keyword-only frozen dataclass whose
      __post_init__ validates. Named arguments replace the setters, and the rules hold
      for EVERY instance, not just the ones that came through a builder.
    * `frozen=True` is shallow: a list field stays mutable (LeakyConfig). Use a tuple,
      and copy in build().
    * Keyword arguments and defaults remove most of what the fluent builder was for. The
      GoF Director/Builder (Part B) is unaffected.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import FrozenInstanceError, dataclass
from typing import Self, override


# ---------------------------------------------------------------- Part A

class Before:
    @dataclass
    class LotConfig:
        """Six positional values; nothing says which int is which."""
        name: str
        floors: int
        spots_per_floor: int
        ev_spots_per_floor: int
        hourly_rate_minor: int
        grace_minutes: int


@dataclass(frozen=True, kw_only=True)
class LotConfig:
    name: str
    floors: int
    spots_per_floor: int
    ev_spots_per_floor: int = 0
    hourly_rate_minor: int = 2000
    grace_minutes: int = 10
    zones: tuple[str, ...] = ()

    @staticmethod
    def builder(name: str, floors: int, spots_per_floor: int) -> "LotConfigBuilder":
        """Required fields go in here: you cannot forget them."""
        return LotConfigBuilder(name, floors, spots_per_floor)


class LotConfigBuilder:
    def __init__(self, name: str, floors: int, spots_per_floor: int) -> None:
        self._name, self._floors, self._spots_per_floor = name, floors, spots_per_floor
        self._ev_spots_per_floor, self._hourly_rate_minor, self._grace_minutes = 0, 2000, 10
        self._zones: list[str] = []

    def ev_spots_per_floor(self, n: int) -> Self:
        self._ev_spots_per_floor = n
        return self

    def hourly_rate_minor(self, n: int) -> Self:
        self._hourly_rate_minor = n
        return self

    def grace_minutes(self, n: int) -> Self:
        self._grace_minutes = n
        return self

    def zone(self, z: str) -> Self:
        self._zones.append(z)
        return self

    def build(self) -> LotConfig:                              # every cross-field rule, checked once, here
        if self._floors < 1:
            raise ValueError("floors must be >= 1")
        if self._ev_spots_per_floor > self._spots_per_floor:
            raise ValueError("ev_spots_per_floor exceeds spots_per_floor")
        if self._hourly_rate_minor < 0 or self._grace_minutes < 0:
            raise ValueError("rate and grace must be >= 0")
        return LotConfig(
            name=self._name, floors=self._floors, spots_per_floor=self._spots_per_floor,
            ev_spots_per_floor=self._ev_spots_per_floor, hourly_rate_minor=self._hourly_rate_minor,
            grace_minutes=self._grace_minutes,
            zones=tuple(self._zones),                          # defensive copy: the builder keeps its own list
        )


@dataclass(frozen=True)
class LeakyConfig:
    """The pitfall: no copy. frozen=True stops reassignment, not mutation of the list inside."""
    zones: list[str]


@dataclass(frozen=True, kw_only=True)
class LotConfigKw:
    """Idiomatic alternative: no builder class. Validation runs for every instance."""
    name: str
    floors: int
    spots_per_floor: int
    ev_spots_per_floor: int = 0

    def __post_init__(self) -> None:
        if self.ev_spots_per_floor > self.spots_per_floor:
            raise ValueError("ev_spots_per_floor exceeds spots_per_floor")


# ---------------------------------------------------------------- Part B

@dataclass(frozen=True)
class Ticket:
    plate: str
    hours: int
    fee_minor: int


class ReceiptBuilder(ABC):
    """GoF Builder interface: construction steps only. No result() here, because result types differ."""

    @abstractmethod
    def header(self, lot_name: str) -> None: ...

    @abstractmethod
    def line(self, label: str, value: str) -> None: ...

    @abstractmethod
    def footer(self, text: str) -> None: ...


class TextReceiptBuilder(ReceiptBuilder):
    def __init__(self) -> None:
        self._parts: list[str] = []

    @override
    def header(self, lot_name: str) -> None:
        self._parts.append(f"== {lot_name} ==\n")

    @override
    def line(self, label: str, value: str) -> None:
        self._parts.append(f"{label}: {value}\n")

    @override
    def footer(self, text: str) -> None:
        self._parts.append(text)

    def result(self) -> str:                                   # a str
        return "".join(self._parts)


class FieldsReceiptBuilder(ReceiptBuilder):
    def __init__(self) -> None:
        self._fields: dict[str, str] = {}

    @override
    def header(self, lot_name: str) -> None:
        self._fields["lot"] = lot_name

    @override
    def line(self, label: str, value: str) -> None:
        self._fields[label] = value

    @override
    def footer(self, text: str) -> None:
        self._fields["note"] = text

    def result(self) -> dict[str, str]:                        # a dict: a different type
        return self._fields


class ReceiptDirector:
    """The one construction process, reused with any builder."""

    def construct(self, b: ReceiptBuilder, lot_name: str, t: Ticket) -> None:
        b.header(lot_name)
        b.line("plate", t.plate)
        b.line("hours", str(t.hours))
        b.line("fee", f"{t.fee_minor // 100}.{t.fee_minor % 100:02d}")
        b.footer("thank you")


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
    # Part A, before: the author meant 5 EV spots and 15 minutes of grace. Both are ints, so the swap runs.
    swapped = Before.LotConfig("Mall", 3, 50, 15, 2000, 5)
    print(f"before: ev_spots_per_floor={swapped.ev_spots_per_floor}, grace_minutes={swapped.grace_minutes}"
          " (intended 5 and 15)")
    check(swapped.ev_spots_per_floor == 15 and swapped.grace_minutes == 5, "before: silent swap")
    Before.LotConfig("Mall", 3, 50, 60, 2000, 15)              # 60 EV spots on a 50-spot floor: also accepted

    # Part A, after
    ok = LotConfig.builder("Mall", 3, 50).ev_spots_per_floor(5).grace_minutes(15).zone("A").zone("B").build()
    check(ok.ev_spots_per_floor == 5 and ok.grace_minutes == 15 and ok.hourly_rate_minor == 2000,
          "after: named values and defaults")
    error = expect_error(ValueError, lambda: LotConfig.builder("Mall", 3, 50).ev_spots_per_floor(60).build())
    print(f"after:  {error}")

    # the builder can be reused; products are independent
    shared = LotConfig.builder("Mall", 3, 50).zone("A")
    first = shared.build()
    shared.zone("B")
    second = shared.build()
    check(first.zones == ("A",) and second.zones == ("A", "B"), "after: later builder calls do not change an earlier product")
    expect_error(AttributeError, lambda: first.zones.append("X"))        # type: ignore[attr-defined]  # a tuple: no append
    expect_error(FrozenInstanceError, lambda: setattr(first, "name", "Other"))

    # Python only: no private constructor, so the builder's rules can be bypassed
    bypass = LotConfig(name="Mall", floors=3, spots_per_floor=50, ev_spots_per_floor=60)
    print(f"python: LotConfig(...) called directly skipped build(): ev_spots_per_floor={bypass.ev_spots_per_floor}")
    check(bypass.ev_spots_per_floor == 60, "python: direct construction skips build()")

    # the pitfall
    builder_list = ["A"]
    leaky = LeakyConfig(builder_list)
    builder_list.append("B")
    print(f"pitfall: 'immutable' config now has zones {leaky.zones}")
    check(leaky.zones == ["A", "B"], "pitfall: aliasing")

    # idiomatic alternative: keyword-only frozen dataclass, rules in __post_init__
    kw = LotConfigKw(name="Mall", floors=3, spots_per_floor=50, ev_spots_per_floor=5)
    check(kw.ev_spots_per_floor == 5, "alt: named arguments")
    expect_error(TypeError, lambda: LotConfigKw("Mall", 3, 50, 15, 5))   # type: ignore[call-arg, misc]  # positional: refused
    error = expect_error(ValueError, lambda: LotConfigKw(name="Mall", floors=3, spots_per_floor=50, ev_spots_per_floor=60))
    print(f"alt:    {error} (checked on every instance, no builder)")

    # Part B: same Director, two representations
    ticket = Ticket("KA01AB1234", 2, 4000)
    director = ReceiptDirector()
    text, fields = TextReceiptBuilder(), FieldsReceiptBuilder()
    director.construct(text, "Mall", ticket)
    director.construct(fields, "Mall", ticket)
    check(text.result() == "== Mall ==\nplate: KA01AB1234\nhours: 2\nfee: 40.00\nthank you", "B: text representation")
    check(fields.result()["fee"] == "40.00" and fields.result()["note"] == "thank you", "B: fields representation")
    check(list(fields.result()) == ["lot", "plate", "hours", "fee", "note"], "B: same steps, same order")

    print("03_builder: all checks passed")


if __name__ == "__main__":
    main()
