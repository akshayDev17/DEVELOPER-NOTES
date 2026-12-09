"""Abstract Factory: one object that creates a FAMILY of products that must be used together.

Port of ../../java/02_abstract_factory/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    ExitDesk takes the plate validator, tariff and receipt formatter as three independent
    arguments, each from its own config flag. A mixed set runs and prints euros labelled
    as rupees. (No type checker would object: all three arguments have the right types.)

THE FIX
    ExitDesk takes ONE RegionFactory. A mixed set cannot be built through it, and a new
    region is one new factory (plus its products) with ExitDesk untouched.
    Cost: a new KIND of product (say a holiday calendar) edits RegionFactory and every
    implementation.

PYTHON DETAIL
    * Amounts are int minor units (paise, cents); no floats in the money path.
      Rates and plate formats are illustrative, not real tariffs.
    * RegionFactory is an ABC: forgetting one creation method fails when the factory is
      instantiated (TypeError), not when the class is defined and not at compile time.
    * Idiomatic alternative (bottom of the file): if each product is one function, the
      "factory" is a frozen record of functions. Keep the class version when products
      have several methods or state.

Run:  python3 main.py
"""
import re
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from typing import override


# three product kinds
class PlateValidator(ABC):
    @abstractmethod
    def is_valid(self, plate: str) -> bool: ...


class Tariff(ABC):
    @abstractmethod
    def fee_minor(self, hours: int) -> int: ...


class ReceiptFormatter(ABC):
    @abstractmethod
    def format(self, plate: str, fee_minor: int) -> str: ...


class RegionFactory(ABC):
    """The abstract factory: says "give me a consistent set"."""

    @abstractmethod
    def plate_validator(self) -> PlateValidator: ...

    @abstractmethod
    def tariff(self) -> Tariff: ...

    @abstractmethod
    def receipt(self) -> ReceiptFormatter: ...

    @staticmethod
    def for_region(code: str) -> "RegionFactory":
        """The single place that picks a family, called once at startup."""
        match code:
            case "IN": return IndiaFactory()
            case "EU": return EuFactory()
            case _: raise ValueError(f"unknown region {code}")


# family 1: India
class IndiaPlates(PlateValidator):
    @override
    def is_valid(self, plate: str) -> bool:
        return re.fullmatch(r"[A-Z]{2}\d{2}[A-Z]{1,2}\d{4}", plate) is not None


class IndiaTariff(Tariff):
    @override
    def fee_minor(self, hours: int) -> int:
        return 2000 * hours                                    # 20.00 rupees per hour


class IndiaReceipt(ReceiptFormatter):
    @override
    def format(self, plate: str, fee_minor: int) -> str:
        return f"{plate}: Rs {fee_minor // 100}.{fee_minor % 100:02d} incl. GST @18%"


class IndiaFactory(RegionFactory):
    @override
    def plate_validator(self) -> PlateValidator:
        return IndiaPlates()

    @override
    def tariff(self) -> Tariff:
        return IndiaTariff()

    @override
    def receipt(self) -> ReceiptFormatter:
        return IndiaReceipt()


# family 2: a made-up EU region
class EuPlates(PlateValidator):
    @override
    def is_valid(self, plate: str) -> bool:
        return re.fullmatch(r"[A-Z]{1,3}-[A-Z]{1,2} \d{1,4}", plate) is not None


class EuTariff(Tariff):
    @override
    def fee_minor(self, hours: int) -> int:
        return 250 * hours                                     # 2.50 euro per hour


class EuReceipt(ReceiptFormatter):
    @override
    def format(self, plate: str, fee_minor: int) -> str:
        return f"{plate}: EUR {fee_minor // 100}.{fee_minor % 100:02d} incl. VAT @19%"


class EuFactory(RegionFactory):
    @override
    def plate_validator(self) -> PlateValidator:
        return EuPlates()

    @override
    def tariff(self) -> Tariff:
        return EuTariff()

    @override
    def receipt(self) -> ReceiptFormatter:
        return EuReceipt()


class Before:
    class ExitDesk:
        """Three independent choices: nothing says they belong together."""

        def __init__(self, plates: PlateValidator, tariff: Tariff, receipt: ReceiptFormatter) -> None:
            self._plates, self._tariff, self._receipt = plates, tariff, receipt

        def checkout(self, plate: str, hours: int) -> str:
            if not self._plates.is_valid(plate):
                raise ValueError(f"invalid plate {plate}")
            return self._receipt.format(plate, self._tariff.fee_minor(hours))


class After:
    class ExitDesk:
        def __init__(self, region: RegionFactory) -> None:   # one decision, consistent by construction
            self._plates = region.plate_validator()
            self._tariff = region.tariff()
            self._receipt = region.receipt()

        def checkout(self, plate: str, hours: int) -> str:
            if not self._plates.is_valid(plate):
                raise ValueError(f"invalid plate {plate}")
            return self._receipt.format(plate, self._tariff.fee_minor(hours))


# ---- Idiomatic alternative: when every product is one function, the family is a frozen record ----
@dataclass(frozen=True)
class Region:
    is_valid_plate: Callable[[str], bool]
    fee_minor: Callable[[int], int]
    receipt: Callable[[str, int], str]


INDIA = Region(
    is_valid_plate=lambda plate: re.fullmatch(r"[A-Z]{2}\d{2}[A-Z]{1,2}\d{4}", plate) is not None,
    fee_minor=lambda hours: 2000 * hours,
    receipt=lambda plate, fee: f"{plate}: Rs {fee // 100}.{fee % 100:02d} incl. GST @18%",
)


def checkout(region: Region, plate: str, hours: int) -> str:
    if not region.is_valid_plate(plate):
        raise ValueError(f"invalid plate {plate}")
    return region.receipt(plate, region.fee_minor(hours))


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
    # Before: a mixed family runs; 2 hours at the EU tariff, labelled in rupees
    mixed = Before.ExitDesk(IndiaPlates(), EuTariff(), IndiaReceipt())
    wrong = mixed.checkout("KA01AB1234", 2)
    print(f"before: {wrong}")
    check(wrong == "KA01AB1234: Rs 5.00 incl. GST @18%", "before: euros printed as rupees")

    # After: one factory, one family
    india = After.ExitDesk(RegionFactory.for_region("IN")).checkout("KA01AB1234", 2)
    eu = After.ExitDesk(RegionFactory.for_region("EU")).checkout("B-AB 1234", 2)
    print(f"after:  {india}")
    print(f"after:  {eu}")
    check(india == "KA01AB1234: Rs 40.00 incl. GST @18%", "after: india")
    check(eu == "B-AB 1234: EUR 5.00 incl. VAT @19%", "after: eu")

    # The family also rejects plates from the other family
    error = expect_error(ValueError, lambda: After.ExitDesk(RegionFactory.for_region("EU")).checkout("KA01AB1234", 1))
    print(f"after:  {error}")

    # Idiomatic alternative: same answer from a record of functions
    record = checkout(INDIA, "KA01AB1234", 2)
    print(f"record: {record}")
    check(record == india, "record of functions gives the same receipt")

    print("02_abstract_factory: all checks passed")


if __name__ == "__main__":
    main()
