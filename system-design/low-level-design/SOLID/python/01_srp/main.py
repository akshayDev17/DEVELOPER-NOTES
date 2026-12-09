"""SRP: a class should have ONE reason to change (one stakeholder whose requests change it).

Port of ../../java/01_srp/Main.java. Needs Python 3.12+.

WRONG FIRST DESIGN
    Invoice holds the data AND the print layout. Accounting changes the total rules;
    the designer changes the layout. Two reasons to change, one class.

THE FIX
    Invoice (data + total) and one render function per layout. A new layout is a new
    function; Invoice and the existing layouts are not edited.

PYTHON DETAIL
    * A layout has no state, so a plain function replaces Java's InvoicePrinter class.
      Any `Invoice -> str` function is interchangeable with the others: no base class needed.
    * `Before` / `After` are only namespaces so both designs fit in one file (Java used
      nested static classes the same way). In a real project each layout gets its own module.

Run:  python3 -I main.py
"""
from dataclasses import dataclass


@dataclass(frozen=True)
class Line:
    description: str
    quantity: int
    unit_price: float

    @property
    def amount(self) -> float:
        return self.quantity * self.unit_price


class Before:
    """The wrong first design."""

    @dataclass(frozen=True)
    class Invoice:
        """Reason to change #1: how totals are computed. Reason to change #2: how it is printed."""
        lines: tuple[Line, ...]

        @property
        def total(self) -> float:
            return sum(line.amount for line in self.lines)

        def render(self) -> str:
            rows = [f"| {line.description:<8} | {line.quantity:>2} | {line.amount:>6.2f} |" for line in self.lines]
            return "\n".join(["-" * 32, *rows, "-" * 32, f"total {self.total:.2f}"])


class After:
    """The fix: one module-level reason to change per piece."""

    @dataclass(frozen=True)
    class Invoice:
        """Changes only when the accounting rules change."""
        lines: tuple[Line, ...]

        @property
        def total(self) -> float:
            return sum(line.amount for line in self.lines)

    @staticmethod
    def render_table(invoice: Invoice) -> str:
        """Changes only when the print layout changes."""
        rows = [f"| {line.description:<8} | {line.quantity:>2} | {line.amount:>6.2f} |" for line in invoice.lines]
        return "\n".join(["-" * 32, *rows, "-" * 32, f"total {invoice.total:.2f}"])

    @staticmethod
    def render_compact(invoice: Invoice) -> str:
        """Feature request: a one-line layout. New function; nothing above is edited."""
        return f"{len(invoice.lines)} lines, total {invoice.total:.2f}"


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def main() -> None:
    lines = (Line("Widget", 2, 5.00), Line("Gadget", 1, 12.50))

    before = Before.Invoice(lines)
    after = After.Invoice(lines)
    printed = After.render_table(after)

    print(printed)
    check(after.total == 22.5, "total")
    check(before.render() == printed, "same output before and after the split")

    compact = After.render_compact(after)
    print(compact)
    check(compact == "2 lines, total 22.50", "compact layout added without editing Invoice")

    print("01_srp: all checks passed")


if __name__ == "__main__":
    main()
