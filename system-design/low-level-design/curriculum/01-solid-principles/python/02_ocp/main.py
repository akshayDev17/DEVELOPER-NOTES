"""OCP: add behaviour by ADDING code, not by editing code that already works.

Port of ../../java/02_ocp/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    process_payment(kind: str, ...) is an if/elif chain. A new kind edits it, and a
    typo ("Upi") falls through silently.

THE FIX
    PaymentMethod interface + one class per method. Bitcoin is a new class; the
    processor is not touched. Something must still pick the implementation: the
    registry dict is the one place that gains a line per method.

PYTHON DETAIL
    * `match kind:` would be the same smell as the if/elif chain, only shorter.
    * ABC makes the interface nominal (forgetting pay() fails at instantiation).
      For stateless methods a plain `Callable[[float], str]` in the registry would do;
      classes are kept to match Java and to leave room for state (API keys, fees).
    * Java: replacing strings with types makes the typo a compile error. Python has no
      compile step: `registry["Upi"]` raises KeyError at the lookup instead of returning
      "unsupported" later. Loud, but still a runtime failure.
    * `process_payment` is a one-line pass-through here; it stands for the checkout logic
      (audit, retries) that must not be edited per method.

Run:  python3 -I main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from typing import override


class Before:
    """The wrong first design."""

    @staticmethod
    def process_payment(kind: str, amount: float) -> str:
        if kind == "CREDIT_CARD":
            return f"card:{amount}"
        elif kind == "UPI":
            return f"upi:{amount}"
        # New requirement (bitcoin) means editing this function and re-testing card and UPI.
        else:
            return f"unsupported payment type: {kind}"       # silent failure


class After:
    """The fix."""

    class PaymentMethod(ABC):
        @abstractmethod
        def pay(self, amount: float) -> str: ...

    class CreditCardPayment(PaymentMethod):
        @override
        def pay(self, amount: float) -> str:
            return f"card:{amount}"

    class UpiPayment(PaymentMethod):
        @override
        def pay(self, amount: float) -> str:
            return f"upi:{amount}"

    @staticmethod
    def process_payment(method: PaymentMethod, amount: float) -> str:
        """Never edited when a payment method is added."""
        return method.pay(amount)

    # ---- v2: the new requirement. Nothing above this line changes. ----
    class BitcoinPayment(PaymentMethod):
        @override
        def pay(self, amount: float) -> str:
            return f"btc:{amount}"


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
    check(Before.process_payment("UPI", 100.0) == "upi:100.0", "before: works")
    check(Before.process_payment("BITCOIN", 100.0).startswith("unsupported"), "before: new type needs an edit")
    check(Before.process_payment("Upi", 100.0).startswith("unsupported"), "before: a typo fails silently")

    check(After.process_payment(After.UpiPayment(), 100.0) == "upi:100.0", "after: UPI")
    check(After.process_payment(After.BitcoinPayment(), 100.0) == "btc:100.0", "after: bitcoin, processor untouched")

    # Something must still choose the implementation. That wiring is the one place that grows.
    registry: dict[str, After.PaymentMethod] = {
        "CREDIT_CARD": After.CreditCardPayment(),
        "UPI": After.UpiPayment(),
        "BITCOIN": After.BitcoinPayment(),                   # <- the only line added for bitcoin
    }
    check(After.process_payment(registry["BITCOIN"], 1.0) == "btc:1.0", "registry lookup")

    # The typo from before: now it fails loudly where it was made.
    typo = expect_error(KeyError, lambda: registry["Upi"])
    print(f"after: registry['Upi'] -> KeyError({typo})")

    print("02_ocp: all checks passed")


if __name__ == "__main__":
    main()
