"""Chain of Responsibility (GoF): a request passes along a line of handlers; each
either deals with it, passes it on, or both. The sender knows only the first link.

Port of ../../java/05_chain_of_responsibility/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    The naive note handler's `next` may be None, and then the leftover amount
    silently vanishes: 65 dispenses as "one 50, the other 15 lost", and the request
    is still reported as handled.

THE FIX
    An explicit END sentinel makes "nothing left to pay" the only success, and the
    greedy + backtracking handlers fail loudly on whatever cannot be paid. An Atm
    builds a fresh, pure chain per request and commits the plan only on success, so a
    speculative search never mutates the stock.

PYTHON DETAIL
    * Java's Optional<Map<Integer,Integer>> is `dict[int, int] | None`: a refusal is
      None, a success is a (possibly empty) dict. There is no Optional.orElse, so each
      call site branches on `is None` explicitly.
    * Java's static Dispenser.END lambda becomes a fieldless End class. The chain is
      pure (it returns plans, never touches stock), so a fresh End() per chain is
      harmless.
    * dict keeps insertion order (3.7+), which is what makes Atm build the chain
      largest-note-first from reversed(self._stock.items()) -- the same role Java's
      LinkedHashMap plays.
    * Pipeline.of folds the links from the tail; each lambda must bind `link` and
      `next_` as default arguments, or Python's late-binding closure would make every
      link call the LAST link.
    * A wrapping link's `finally` runs when a later link raises -- the same
      around-advice a plain `for check in checks` loop cannot express.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from typing import override


# ======================= A. ATM cash dispenser =======================

class Dispenser(ABC):
    """note value -> count. A plan, not an effect: building one changes nothing."""

    @abstractmethod
    def dispense(self, amount: int) -> dict[int, int] | None: ...


class End(Dispenser):
    """Explicit end of chain: only "nothing left to pay" counts as success."""

    @override
    def dispense(self, amount: int) -> dict[int, int] | None:
        return {} if amount == 0 else None


@dataclass(frozen=True)
class NaiveNoteHandler(Dispenser):
    """The classic first version. `next` may be None, and then leftovers vanish."""

    note: int
    stock: int
    next: Dispenser | None                                          # None at the end: the bug

    @override
    def dispense(self, amount: int) -> dict[int, int] | None:
        count = min(self.stock, amount // self.note)
        if self.next is None:
            plan: dict[int, int] = {}                               # the leftover is silently ignored
        else:
            rest = self.next.dispense(amount - count * self.note)
            if rest is None:
                return None
            plan = rest
        if count > 0:
            plan[self.note] = count
        return plan


def with_plan(note: int, count: int, rest: dict[int, int]) -> dict[int, int]:
    """Put this note first, then the rest -- the Java GreedyNoteHandler.with helper."""
    plan: dict[int, int] = {}
    if count > 0:
        plan[note] = count
    plan.update(rest)
    return plan


@dataclass(frozen=True)
class GreedyNoteHandler(Dispenser):
    """Take as many of my note as I can, pass the rest on. Fails if the rest cannot be paid."""

    note: int
    stock: int
    next: Dispenser

    @override
    def dispense(self, amount: int) -> dict[int, int] | None:
        count = min(self.stock, amount // self.note)
        rest = self.next.dispense(amount - count * self.note)
        if rest is None:
            return None
        return with_plan(self.note, count, rest)


@dataclass(frozen=True)
class BacktrackingNoteHandler(Dispenser):
    """Same chain shape, but a handler may take FEWER notes if the rest cannot finish."""

    note: int
    stock: int
    next: Dispenser

    @override
    def dispense(self, amount: int) -> dict[int, int] | None:
        for count in range(min(self.stock, amount // self.note), -1, -1):
            rest = self.next.dispense(amount - count * self.note)
            if rest is not None:
                return with_plan(self.note, count, rest)
        return None


class Atm:
    """Owns the stock. Builds a fresh, pure chain per request, then commits the plan only on success."""

    def __init__(self, backtracking: bool, stock: dict[int, int]) -> None:
        self._backtracking = backtracking
        self._stock = dict(stock)                                    # note -> how many left, in chain order

    def withdraw(self, amount: int) -> dict[int, int] | None:
        chain: Dispenser = End()
        for note, left in reversed(list(self._stock.items())):        # build from the tail so each link gets its `next`
            handler = BacktrackingNoteHandler if self._backtracking else GreedyNoteHandler
            chain = handler(note=note, stock=left, next=chain)
        plan = chain.dispense(amount)
        if plan is not None:
            for note, count in plan.items():
                self._stock[note] -= count
        return plan

    def left(self, note: int) -> int:
        return self._stock[note]


# ======================= B. gate middleware =======================

@dataclass(frozen=True)
class GateRequest:
    plate: str


@dataclass(frozen=True)
class GateResponse:
    allowed: bool
    reason: str


class Gate(ABC):
    @abstractmethod
    def handle(self, request: GateRequest) -> GateResponse: ...


class GateMiddleware(ABC):
    """A link that decides whether, and when, to call the rest."""

    @abstractmethod
    def handle(self, request: GateRequest, next_: Gate) -> GateResponse: ...


@dataclass(frozen=True)
class FnGate(Gate):
    """A Gate backed by a function; lets Pipeline fold a list of links into one Gate."""

    fn: Callable[[GateRequest], GateResponse]

    @override
    def handle(self, request: GateRequest) -> GateResponse:
        return self.fn(request)


@dataclass(frozen=True)
class FnMiddleware(GateMiddleware):
    """A GateMiddleware backed by a function."""

    fn: Callable[[GateRequest, Gate], GateResponse]

    @override
    def handle(self, request: GateRequest, next_: Gate) -> GateResponse:
        return self.fn(request, next_)


class Pipeline:
    """Folds the list into one Gate. The caller sees a single Gate and not the links."""

    @staticmethod
    def of(links: list[GateMiddleware], terminal: Gate) -> Gate:
        gate: Gate = terminal
        for link in reversed(links):
            next_ = gate
            # default args bind link/next_ now; a plain closure would call the LAST link
            gate = FnGate(lambda request, link=link, next_=next_: link.handle(request, next_))
        return gate


class AuditLog(GateMiddleware):
    def __init__(self) -> None:
        self.lines: list[str] = []

    @override
    def handle(self, request: GateRequest, next_: Gate) -> GateResponse:
        response = next_.handle(request)                             # wraps: it sees the outcome too
        self.lines.append(f"{request.plate} -> {'OK' if response.allowed else response.reason}")
        return response


@dataclass(frozen=True)
class Blacklist(GateMiddleware):
    banned: frozenset[str]

    @override
    def handle(self, request: GateRequest, next_: Gate) -> GateResponse:
        if request.plate in self.banned:
            return GateResponse(False, "banned")                     # short-circuit: next is NOT called
        return next_.handle(request)


@dataclass(frozen=True)
class CapacityCheck(GateMiddleware):
    free_spots: Callable[[], int]

    @override
    def handle(self, request: GateRequest, next_: Gate) -> GateResponse:
        if self.free_spots() <= 0:
            return GateResponse(False, "lot full")
        return next_.handle(request)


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
    # ---- A. pitfall 1: falling off the end ----
    naive = NaiveNoteHandler(100, 10, NaiveNoteHandler(50, 10, NaiveNoteHandler(20, 10, None)))
    wrong = naive.dispense(65)                                       # 65 is not payable with 100/50/20 at all
    print(f"before: naive chain 'succeeds' for 65 by handing out {wrong}")
    check(wrong == {50: 1}, "naive chain 'succeeds' for 65 by handing out only 50: 15 vanished (bug reproduced)")

    explicit_end = GreedyNoteHandler(100, 10, GreedyNoteHandler(50, 10, GreedyNoteHandler(20, 10, End())))
    check(explicit_end.dispense(65) is None, "explicit END: 65 is refused, not under-paid")

    # ---- A. happy path ----
    full = {100: 10, 50: 10, 20: 10}

    greedy = Atm(False, full)
    check(greedy.withdraw(270) == {100: 2, 50: 1, 20: 1}, "270 = 2x100 + 50 + 20")
    check(greedy.left(100) == 8, "stock committed after success")

    # ---- A. pitfall 2: greedy refuses an amount that is payable ----
    check(greedy.withdraw(60) is None, "greedy: 100 skipped, 50 taken, 10 left over -> refused")
    check(greedy.left(50) == 9 and greedy.left(20) == 9, "a refused request leaves the stock untouched")

    search = Atm(True, full)
    check(search.withdraw(60) == {20: 3}, "backtracking: 60 = 3 x 20")
    check(search.left(20) == 7 and search.left(50) == 10, "backtracking commits only the winning plan")
    check(search.withdraw(65) is None, "backtracking still refuses what truly cannot be paid")

    # stock limits matter too: only two 20s left, so 60 cannot be 3 x 20
    low_stock = {100: 0, 50: 0, 20: 2}
    check(Atm(True, low_stock).withdraw(60) is None, "2 x 20 cannot make 60")

    # ---- B. middleware ----
    free = 1
    issued = 0

    def issue(request: GateRequest) -> GateResponse:
        nonlocal free, issued
        issued += 1
        free -= 1
        return GateResponse(True, "ticket")

    issue_gate = FnGate(issue)

    audit_first = AuditLog()
    gate1 = Pipeline.of([audit_first, Blacklist(frozenset({"BAD-1"})), CapacityCheck(lambda: free)], issue_gate)
    check(gate1.handle(GateRequest("KA-01")).allowed, "first car gets a ticket")
    check(gate1.handle(GateRequest("KA-02")).reason == "lot full", "capacity link short-circuits")
    check(gate1.handle(GateRequest("BAD-1")).reason == "banned", "blacklist link short-circuits")
    check(issued == 1, "the terminal ran once: short-circuited requests never reach it")
    check(audit_first.lines == ["KA-01 -> OK", "KA-02 -> lot full", "BAD-1 -> banned"],
          "audit FIRST sees every request, including rejected ones")

    # ---- B. pitfall 3: same links, different order ----
    audit_second = AuditLog()
    gate2 = Pipeline.of([Blacklist(frozenset({"BAD-1"})), audit_second, CapacityCheck(lambda: free)], issue_gate)
    gate2.handle(GateRequest("BAD-1"))
    check(audit_second.lines == [], "audit AFTER blacklist never sees banned plates: order is behaviour")

    # a link can act around the rest: this is what a plain `for check in checks` loop cannot do
    trace: list[str] = []

    def timing(request: GateRequest, next_: Gate) -> GateResponse:
        trace.append(f"before {request.plate}")
        try:
            return next_.handle(request)
        finally:
            trace.append(f"after {request.plate}")

    def boom(request: GateRequest) -> GateResponse:
        raise RuntimeError("printer jam")

    expect_error(RuntimeError, lambda: Pipeline.of([FnMiddleware(timing)], FnGate(boom)).handle(GateRequest("KA-09")))
    check(trace == ["before KA-09", "after KA-09"], "a wrapping link still runs its 'after' when a later link throws")

    print("05_chain_of_responsibility: all checks passed")


if __name__ == "__main__":
    main()
