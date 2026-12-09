"""DIP: high-level policy must not depend on low-level detail; BOTH depend on an abstraction,
and the abstraction is shaped by what the high-level side needs.

Port of ../../java/05_dip/Main.java. Needs Python 3.12+.

WRONG FIRST DESIGN
    ReportGenerator creates its own Database. It cannot be tested without a database, and
    switching the source means editing it.

THE FIX
    ReportGenerator takes a DataSource through its constructor. DatabaseSource, FileSource
    and a test fake all plug in; ReportGenerator is never edited.

PYTHON DETAIL
    * DIP is cheap here: no `new`, no wiring framework. Injection is an argument, and a
      dataclass field makes the constructor parameter one line.
    * DataSource is a Protocol OWNED BY THE REPORT SIDE. DatabaseSource never imports or
      names it, so even at import level the arrow points from detail to policy, not back.
      (A real project would put DataSource next to ReportGenerator, not next to Database.)
    * The Python escape hatch is monkeypatching `unittest.mock.patch(...Database.rows)`.
      It can test the Before design, which is why the design smell lasts longer in Python:
      the test passes, the hard-wiring stays.
    * Trap: `source or Database()` as a default argument brings the dependency back.

Run:  python3 -I main.py
"""
from collections.abc import Callable
from dataclasses import dataclass
from typing import Protocol


class Before:
    """The wrong first design."""

    class Database:
        def rows(self) -> list[str]:
            raise RuntimeError("no database available in this environment")

    class ReportGenerator:
        def __init__(self) -> None:
            self._db = Before.Database()                    # hard-wired to the concrete class

        def generate(self) -> str:
            return "report: " + ", ".join(self._db.rows())


class After:
    """The fix."""

    class DataSource(Protocol):
        """Owned by the report side: it says what ReportGenerator needs, nothing about databases."""

        def rows(self) -> list[str]: ...

    @dataclass(frozen=True)
    class ReportGenerator:
        source: "After.DataSource"                          # injected; quoted: a nested class body cannot see its sibling's names

        def generate(self) -> str:
            return "report: " + ", ".join(self.source.rows())

    # Low-level details that happen to satisfy the high-level side's Protocol.
    class DatabaseSource:
        def rows(self) -> list[str]:
            return ["db-1", "db-2"]                         # stands in for a real query

    class FileSource:
        def rows(self) -> list[str]:
            return ["file-1"]

    class FakeSource:
        def rows(self) -> list[str]:
            return ["fake-1", "fake-2", "fake-3"]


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
    failure = expect_error(RuntimeError, lambda: Before.ReportGenerator().generate())
    print(f"before: cannot even test it: {failure}")

    check(After.ReportGenerator(After.FakeSource()).generate() == "report: fake-1, fake-2, fake-3", "after: test with a fake")
    check(After.ReportGenerator(After.DatabaseSource()).generate() == "report: db-1, db-2", "after: database")
    check(After.ReportGenerator(After.FileSource()).generate() == "report: file-1", "after: file, no edit to the generator")

    print("05_dip: all checks passed")


if __name__ == "__main__":
    main()
