"""The problem the family fix creates: one desk, every region, and rules that differ per region.

Companion to main.py. main.py stops at the family -- ExitDesk takes ONE RegionFactory, so a mixed
set of products cannot be built. This file is about what that fix costs downstream.

WHY THE PROBLEM IS NEW
    Before the family fix, "the region" was not something the code knew: a desk belonged to one
    deployment and carried that region's rules in its own code path. After the fix there is ONE
    desk serving every region through one code path, so anything region-specific now has to be
    expressed inside that path -- or not at all.

THE REQUIREMENT: invoice identity
    India must print a GSTIN, the EU a VAT-ID, the US an EIN.

    LadderDesk  keeps the region code and branches: if IN ... elif EU ... else nothing.
      * the desk learns an identity the family already knew
      * one branch per region, inside the algorithm every region shares
      * a region added after the ladder was written is skipped in silence (the US below)

    ColumnDesk  gets the note from the family: FiscalProfile is a NEW COLUMN.
      * no region code in the desk, no branch in the algorithm
      * a region cannot omit it -- fiscal() is abstract, so an incomplete factory will not build
      * the cost is the column cost the README already prices: RegionFactory + every row, once

Trimmed family: main.py's three products minus PlateValidator, because the variety under test here
is the invoice note; Tariff and ReceiptFormatter carry the rest of the algorithm.

Run:  python3 fiscal_invoice.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from typing import override


# ---------------------------------------------------------------------------------------------
# product kinds. FiscalProfile is the new one -- main.py has the other two.
# ---------------------------------------------------------------------------------------------
class Tariff(ABC):
    @abstractmethod
    def fee_minor(self, hours: int) -> int: ...


class ReceiptFormatter(ABC):
    @abstractmethod
    def format(self, plate: str, fee_minor: int) -> str: ...


class FiscalProfile(ABC):
    """The column: what a region must print on a compliant invoice."""

    @abstractmethod
    def invoice_note(self, fee_minor: int) -> str: ...


# ---- India ----------------------------------------------------------------------------------
class IndiaTariff(Tariff):
    @override
    def fee_minor(self, hours: int) -> int:
        return 2000 * hours                                    # 20.00 rupees per hour


class IndiaReceipt(ReceiptFormatter):
    @override
    def format(self, plate: str, fee_minor: int) -> str:
        return f"{plate}: Rs {fee_minor // 100}.{fee_minor % 100:02d} incl. GST @18%"


class IndiaGstin(FiscalProfile):
    @override
    def invoice_note(self, fee_minor: int) -> str:
        return "GSTIN 29ABCDE1234F1Z5"


# ---- EU -------------------------------------------------------------------------------------
class EuTariff(Tariff):
    @override
    def fee_minor(self, hours: int) -> int:
        return 250 * hours                                     # 2.50 euro per hour


class EuReceipt(ReceiptFormatter):
    @override
    def format(self, plate: str, fee_minor: int) -> str:
        return f"{plate}: EUR {fee_minor // 100}.{fee_minor % 100:02d} incl. VAT @19%"


class EuVatId(FiscalProfile):
    @override
    def invoice_note(self, fee_minor: int) -> str:
        return "VAT-ID DE123456789"


# ---- US: the region added after the ladder was written ---------------------------------------
class UsaTariff(Tariff):
    @override
    def fee_minor(self, hours: int) -> int:
        return 300 * hours                                     # 3.00 dollars per hour


class UsaReceipt(ReceiptFormatter):
    @override
    def format(self, plate: str, fee_minor: int) -> str:
        return f"{plate}: USD {fee_minor // 100}.{fee_minor % 100:02d} incl. sales tax @8%"


class UsaEin(FiscalProfile):
    @override
    def invoice_note(self, fee_minor: int) -> str:
        return "EIN 12-3456789"


# ---------------------------------------------------------------------------------------------
# the family
# ---------------------------------------------------------------------------------------------
class RegionFactory(ABC):
    """What main.py's fix gives you: a consistent set of products from one decision."""

    @abstractmethod
    def tariff(self) -> Tariff: ...

    @abstractmethod
    def receipt(self) -> ReceiptFormatter: ...


class FiscalRegionFactory(RegionFactory):
    """The column, as a second interface so both designs fit in one file.

    A real change would add fiscal() to RegionFactory and edit every factory -- that edit is
    exactly the cost this file is about. The second interface just keeps the ladder design
    runnable next to it.
    """

    @abstractmethod
    def fiscal(self) -> FiscalProfile: ...


class IndiaFactory(FiscalRegionFactory):
    @override
    def tariff(self) -> Tariff:
        return IndiaTariff()

    @override
    def receipt(self) -> ReceiptFormatter:
        return IndiaReceipt()

    @override
    def fiscal(self) -> FiscalProfile:
        return IndiaGstin()


class EuFactory(FiscalRegionFactory):
    @override
    def tariff(self) -> Tariff:
        return EuTariff()

    @override
    def receipt(self) -> ReceiptFormatter:
        return EuReceipt()

    @override
    def fiscal(self) -> FiscalProfile:
        return EuVatId()


class UsaFactory(FiscalRegionFactory):
    @override
    def tariff(self) -> Tariff:
        return UsaTariff()

    @override
    def receipt(self) -> ReceiptFormatter:
        return UsaReceipt()

    @override
    def fiscal(self) -> FiscalProfile:
        return UsaEin()


# ---------------------------------------------------------------------------------------------
# the two desks
# ---------------------------------------------------------------------------------------------
class LadderDesk:
    """Naive: the region code comes back into the shared algorithm."""

    def __init__(self, family: RegionFactory, region_code: str) -> None:
        self._family = family
        self._code = region_code                       # an identity the family already had

    def _invoice_note(self, fee_minor: int) -> str:
        # every new region is another branch here, in a method that every region shares
        if self._code == "IN":
            return "GSTIN 29ABCDE1234F1Z5"
        elif self._code == "EU":
            return "VAT-ID DE123456789"
        return ""                                      # the US was added after this ladder

    def checkout(self, plate: str, hours: int) -> str:
        fee = self._family.tariff().fee_minor(hours)
        text = self._family.receipt().format(plate, fee)
        note = self._invoice_note(fee)
        return f"{text} [{note}]" if note else text


class ColumnDesk:
    """The fix: the note is a product of the family, so the desk never learns the region."""

    def __init__(self, family: FiscalRegionFactory) -> None:
        self._family = family

    def checkout(self, plate: str, hours: int) -> str:
        fee = self._family.tariff().fee_minor(hours)
        text = self._family.receipt().format(plate, fee)
        note = self._family.fiscal().invoice_note(fee)  # no code, no branch
        return f"{text} [{note}]" if note else text


class UnfinishedUsaFactory(FiscalRegionFactory):
    """What forgetting the column looks like: the factory cannot be built at all."""

    @override
    def tariff(self) -> Tariff:
        return UsaTariff()

    @override
    def receipt(self) -> ReceiptFormatter:
        return UsaReceipt()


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
    families: dict[str, FiscalRegionFactory] = {
        "IN": IndiaFactory(), "EU": EuFactory(), "US": UsaFactory(),
    }
    plates = {"IN": "KA01AB1234", "EU": "B-AB 1234", "US": "ABC1234"}

    print("the same desk requirement, both designs:")
    receipts: dict[str, str] = {}
    for code, family in families.items():
        column = ColumnDesk(family).checkout(plates[code], 2)
        ladder = LadderDesk(family, code).checkout(plates[code], 2)
        receipts[code] = column
        print(f"  {code}  column -> {column}")
        print(f"  {code}  ladder -> {ladder}")

    # the two designs agree wherever the ladder was actually updated
    check(receipts["IN"] == "KA01AB1234: Rs 40.00 incl. GST @18% [GSTIN 29ABCDE1234F1Z5]", "IN column")
    check(receipts["EU"] == "B-AB 1234: EUR 5.00 incl. VAT @19% [VAT-ID DE123456789]", "EU column")
    check("[GSTIN" in LadderDesk(IndiaFactory(), "IN").checkout("KA01AB1234", 2), "IN: both designs agree")

    # and they disagree the moment a region arrives that the ladder predates: silent by design
    print("  US  ladder raised nothing and printed no note: the region postdates the ladder")
    check("EIN" not in LadderDesk(UsaFactory(), "US").checkout("ABC1234", 2),
          "ladder: the new region is skipped in silence")
    check("EIN 12-3456789" in receipts["US"], "column: the new region supplied its own note")

    # the fix in that design is a third branch inside shared code; in this one, nothing at all
    print("cost of US support: ladder = one more elif inside LadderDesk._invoice_note (shared);")
    print("                    column = UsaEin + UsaFactory, and the desk is not touched")

    error = expect_error(TypeError, UnfinishedUsaFactory)
    print(f"a factory that forgot the column -> {type(error).__name__}: {error}")

    print("fiscal_invoice: all checks passed")


if __name__ == "__main__":
    main()
