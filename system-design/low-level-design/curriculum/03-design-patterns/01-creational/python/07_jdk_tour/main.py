"""Spotting the patterns in the standard library. Each claim is checked here.

Port of ../../java/07_jdk_tour/Main.java. Needs Python 3.12+. The JDK classes have no Python
twin, so each claim is mapped to a stdlib analogue (the folder keeps the Java name so the two
trees mirror). Nothing needs a network: the Request is only built, never sent.

    Singleton        logging.getLogger() (the root logger); also type(None)() is None
    Factory Method   iter(x): each collection's __iter__ decides which iterator class to create
    Builder          urllib.request.Request(url, headers=..., method=...). The stdlib has no
                     fluent builder to point at; keyword arguments are the Python shape of it
    Prototype        list.copy() / copy.copy(): a shallow copy
    Abstract Factory not shown, as in the Java version (its JDBC example needs a driver)

PYTHON DETAIL
    * logging.getLogger("name") is one instance PER NAME (a multiton, checked below); only
      the no-argument call is a plain singleton.
    * Python has no private constructors: the root logger is one by registry and convention,
      while `type(None)()` is enforced by the interpreter itself.

Run:  python3 main.py
"""
import copy
import logging
import urllib.request


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def main() -> None:
    # Singleton
    check(logging.getLogger() is logging.getLogger(), "the root logger is a singleton")
    check(type(None)() is None, "NoneType() hands back the one None")  # type: ignore[misc]  # mypy objects, Python allows
    check(logging.getLogger("a") is logging.getLogger("a") and logging.getLogger("a") is not logging.getLogger("b"),
          "named loggers: one per name")

    # Factory Method: the same call, different product classes, decided by the container
    from_list = type(iter([1, 2])).__name__
    from_tuple = type(iter((1, 2))).__name__
    print(f"iter([1, 2]) -> {from_list}")
    print(f"iter((1, 2)) -> {from_tuple}")
    check(from_list != from_tuple, "__iter__ is a factory method")

    # Builder: keyword arguments, nothing sent
    request = urllib.request.Request("http://localhost/lots", headers={"Accept": "application/json"}, method="GET")
    check(request.get_method() == "GET" and request.get_header("Accept") == "application/json", "kwargs construction")

    # Prototype: shallow
    original = [bytearray(b"A")]
    for duplicate in (original.copy(), copy.copy(original)):
        check(duplicate is not original and duplicate[0] is original[0],
              "list copy is shallow: new list, shared elements")

    print("07_jdk_tour: all checks passed")


if __name__ == "__main__":
    main()
