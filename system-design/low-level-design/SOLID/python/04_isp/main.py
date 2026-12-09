"""ISP: no CLIENT should depend on methods it does not use. Prefer small role interfaces.

Port of ../../java/04_isp/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    One fat Machine interface. A print-only client depends on scan() and fax(), and the
    simple printer is forced to implement them (here by raising, which is also an LSP violation).

THE FIX
    Printable / Scannable / Faxable. Each class and each client names only what it needs.
    Names are capabilities, not IPrinter-style prefixes.

PYTHON DETAIL
    * typing.Protocol is structural: SimplePrinter and AllInOne never mention Printable.
      A class satisfies it by having the method, and the CLIENT's function declares what
      it needs (the Go style). Small interfaces are the default here, not extra ceremony.
    * An ABC (the Before design) enforces "implement everything" when you instantiate:
      TypeError, the runtime stand-in for Java's compile error.
    * Java: handing a SimplePrinter to code that needs a Scannable does not compile. Python
      fails at the call with AttributeError; a type checker should flag it earlier (NOT
      verified: no mypy/pyright installed when this was written).
    * isinstance() on a Protocol needs @runtime_checkable and checks only that the method
      names exist, not their signatures.

Run:  python3 -I main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from typing import Protocol, override, runtime_checkable


class Before:
    """The wrong first design."""

    class Machine(ABC):
        @abstractmethod
        def print(self, doc: str) -> str: ...

        @abstractmethod
        def scan(self) -> str: ...

        @abstractmethod
        def fax(self, doc: str) -> str: ...

    class SimplePrinter(Machine):
        @override
        def print(self, doc: str) -> str:
            return f"printed {doc}"

        @override
        def scan(self) -> str:
            raise NotImplementedError("not a scanner")

        @override
        def fax(self, doc: str) -> str:
            raise NotImplementedError("not a fax")

    @staticmethod
    def print_report(m: Machine) -> str:
        """Only prints, yet depends on the whole Machine contract: change fax() and this client is affected."""
        return m.print("report")


class After:
    """The fix."""

    @runtime_checkable
    class Printable(Protocol):
        def print(self, doc: str) -> str: ...

    @runtime_checkable
    class Scannable(Protocol):
        def scan(self) -> str: ...

    @runtime_checkable
    class Faxable(Protocol):
        def fax(self, doc: str) -> str: ...

    class SimplePrinter:                       # no base class: it simply has print()
        def print(self, doc: str) -> str:
            return f"printed {doc}"

    class AllInOne:
        def print(self, doc: str) -> str:
            return f"printed {doc}"

        def scan(self) -> str:
            return "scanned"

        def fax(self, doc: str) -> str:
            return f"faxed {doc}"

    @staticmethod
    def print_report(p: Printable) -> str:
        """Depends on exactly one capability. Both classes above can be passed in."""
        return p.print("report")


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
    old_printer = Before.SimplePrinter()
    check(Before.print_report(old_printer) == "printed report", "before: printing works")
    stub = expect_error(NotImplementedError, old_printer.scan)
    print(f"before: SimplePrinter.scan() -> {stub}")

    # "Forced to implement": a class that only prints cannot even be created (Java: compile error).
    class PrintOnly(Before.Machine):
        @override
        def print(self, doc: str) -> str:
            return f"printed {doc}"

    forced = expect_error(TypeError, PrintOnly)
    print(f"before: PrintOnly() -> {forced}")

    check(After.print_report(After.SimplePrinter()) == "printed report", "after: simple printer")
    check(After.print_report(After.AllInOne()) == "printed report", "after: all-in-one")
    check(After.AllInOne().scan() == "scanned", "after: scanning needs a Scannable")

    # Structural typing: no `implements` anywhere, yet the capabilities are told apart.
    check(isinstance(After.SimplePrinter(), After.Printable), "simple printer is Printable")
    check(not isinstance(After.SimplePrinter(), After.Scannable), "simple printer is not Scannable")
    check(isinstance(After.AllInOne(), After.Scannable), "all-in-one is Scannable")

    # Java: does not compile. Python: fails at the call; a checker should flag this line (not verified).
    missing = expect_error(AttributeError, lambda: After.SimplePrinter().scan())
    check(missing.name == "scan", "after: SimplePrinter has no scan() at all")

    print("04_isp: all checks passed")


if __name__ == "__main__":
    main()
