"""Observer (GoF): a subject publishes events; any number of listeners react. The subject
knows only the listener INTERFACE, so adding a reaction never edits the subject.

Port of ../../java/02_observer/Main.java. Needs Python 3.12+ (typing.override).

WRONG FIRST DESIGN
    ParkingLot.park() calls the display, the SMS service and analytics directly. A new
    reaction edits park(); a failing SMS call aborts park() AFTER the car is in.

THE FIX
    A Subject with subscribe/publish. Each reaction is its own listener.

The hazards are the point of this file. Each is reproduced, not just described:
  1. naive list: a listener that unsubscribes during delivery SILENTLY skips the next
     listener. Python's list iterator is NOT fail-fast, so Java's
     ConcurrentModificationException (the 3-listener case) does not reproduce -- the same
     bug, but quieter: no loud crash to catch it.
  2. one throwing listener stops the rest
  3. a listener nobody unsubscribed stays reachable (leak)
  4. a listener that publishes inside a callback reverses delivery order for later listeners
  5. threads: Java's plain ArrayList loses subscriptions (observed, non-deterministic). The
     GIL makes CPython's list.append atomic, so that exact race does not reproduce; a lock
     is kept on the fixed subject anyway, because it also guards reads, which list.append
     alone cannot.
  6. the same listener subscribed twice is called twice; one close() removes only one

PYTHON DETAIL
    * Java's sealed interface LotEvent + records -> a union of frozen dataclasses:
      LotEvent = Parked | Exited | LotFull.
    * LotListener's single method is __call__ (Python's name for Java's onEvent). A listener
      is "a callable", so the subject holds Callable[[LotEvent], None] and a bare lambda is a
      listener with no class. LotListener is an ABC that only documents the object listeners
      (SettingsScreen below); nothing does isinstance(...) on it.
    * CopyOnWriteArrayList -> take a snapshot (list(self._listeners)) under a lock, then
      deliver OUTSIDE the lock. Holding the lock during delivery would deadlock on hazard 4's
      re-entrant publish.
    * try-with-resources (Subscription extends AutoCloseable) -> a context manager: `with
      subject.subscribe(...) as _:`.
    * WeakReference + System.gc() -> weakref.ref + gc.collect(). CPython's refcounting makes
      the "collectable after close()" side DETERMINISTIC (a zero-ref object dies immediately),
      unlike Java where that side is only a GC hint. The "still reachable" side (the leak) is
      asserted the same way in both.
    * Java's ArrayDeque -> collections.deque.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections import deque
from collections.abc import Callable
from dataclasses import dataclass
import gc
import threading
import weakref
from typing import Self, override


@dataclass(frozen=True)
class Parked:
    plate: str
    slot: str


@dataclass(frozen=True)
class Exited:
    plate: str
    slot: str


@dataclass(frozen=True)
class LotFull:
    pass


LotEvent = Parked | Exited | LotFull


class LotListener(ABC):
    """A reaction to a lot event. The subject knows only this interface, never the concrete listener."""

    @abstractmethod
    def __call__(self, event: LotEvent) -> None: ...


class Before:
    """The wrong first design: park() calls every reaction directly."""

    class SmsService:
        def __init__(self) -> None:
            self.down = False
            self.sent: list[str] = []

        def send(self, text: str) -> None:
            if self.down:
                raise RuntimeError("sms vendor down")
            self.sent.append(text)

    class ParkingLot:
        def __init__(self, sms: "Before.SmsService") -> None:
            self.parked: set[str] = set()
            self.sms = sms
            self.analytics_count = 0

        def park(self, plate: str) -> str:
            self.parked.add(plate)                 # state already changed ...
            self.sms.send("parked " + plate)       # ... then this throws, so analytics below never runs
            self.analytics_count += 1
            return "T-" + plate


class NaiveSubject:
    """The first version everyone writes. Hazards 1 and 2 live here."""

    def __init__(self) -> None:
        self.listeners: list[Callable[[LotEvent], None]] = []

    def subscribe(self, l: Callable[[LotEvent], None]) -> None:
        self.listeners.append(l)

    def unsubscribe(self, l: Callable[[LotEvent], None]) -> None:
        self.listeners.remove(l)                  # removes the first equal element, like ArrayList.remove

    def publish(self, event: LotEvent) -> None:
        for l in self.listeners:
            l(event)


class Subscription:
    """Closing it unsubscribes. A context manager, so `with` replaces Java's try-with-resources."""

    def __init__(self, subject: "Subject", listener: Callable[[LotEvent], None]) -> None:
        self._subject = subject
        self._listener = listener

    def close(self) -> None:
        self._subject._remove(self._listener)

    def __enter__(self) -> Self:
        return self

    def __exit__(self, *exc_info: object) -> None:
        self.close()


class Subject:
    """Snapshot iteration, per-listener failure isolation, closable subscriptions."""

    def __init__(self, on_listener_error: Callable[[Exception], None]) -> None:
        self._listeners: list[Callable[[LotEvent], None]] = []
        self._lock = threading.Lock()
        self._on_listener_error = on_listener_error

    def subscribe(self, l: Callable[[LotEvent], None]) -> Subscription:
        with self._lock:
            self._listeners.append(l)
        return Subscription(self, l)

    def _remove(self, l: Callable[[LotEvent], None]) -> None:
        with self._lock:
            try:
                self._listeners.remove(l)
            except ValueError:                    # double-close is a no-op, like CopyOnWriteArrayList.remove
                pass

    def publish(self, event: LotEvent) -> None:
        with self._lock:
            snapshot = list(self._listeners)      # iterate a snapshot: safe against subscribe/unsubscribe
        for l in snapshot:
            try:
                l(event)
            except Exception as ex:               # one bad listener must not starve the rest
                self._on_listener_error(ex)

    def listener_count(self) -> int:
        with self._lock:
            return len(self._listeners)


class OrderedSubject:
    """Single-threaded fix for hazard 4: events published during delivery wait in line."""

    def __init__(self) -> None:
        self._listeners: list[Callable[[LotEvent], None]] = []
        self._pending: deque[LotEvent] = deque()
        self._delivering = False

    def subscribe(self, l: Callable[[LotEvent], None]) -> None:
        self._listeners.append(l)

    def publish(self, event: LotEvent) -> None:
        self._pending.append(event)
        if self._delivering:
            return                            # the outer loop will pick it up
        self._delivering = True
        try:
            while self._pending:
                next_event = self._pending.popleft()
                for l in self._listeners:
                    l(next_event)
        finally:
            self._delivering = False


class SettingsScreen(LotListener):
    """A reaction that holds a lot of memory, to make a leak visible."""

    def __init__(self) -> None:
        self._pixels = bytearray(1 << 20)     # 1 MiB

    @override
    def __call__(self, event: LotEvent) -> None:
        pass


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def name_of(event: LotEvent) -> str:
    return type(event).__name__


def main() -> None:
    # ---- before: the SMS vendor is down ----
    sms = Before.SmsService()
    sms.down = True
    old_lot = Before.ParkingLot(sms)
    park_failed = False
    try:
        old_lot.park("KA-01")
    except RuntimeError:
        park_failed = True
    check(park_failed, "before: park() fails because of SMS")
    check("KA-01" in old_lot.parked, "before: ...but the car IS parked (caller thinks it failed)")
    check(old_lot.analytics_count == 0, "before: analytics never ran")

    # ---- hazard 1: unsubscribe during delivery on a plain list ----
    full = LotFull()
    calls: list[str] = []

    three = NaiveSubject()

    def one_shot(e: LotEvent) -> None:
        calls.append("oneShot")
        three.unsubscribe(one_shot)            # resolves the enclosing name at call time

    # Python's for loop over a list walks by integer index, not by "the next element." 
    # When one_shot removes itself, everything after it shifts left — and b shifts 
    # into the index the iterator has already passed.
    three.subscribe(one_shot)
    three.subscribe(lambda e: calls.append("b"))
    three.subscribe(lambda e: calls.append("c"))
    three.publish(full)                        # no exception ...
    check(calls == ["oneShot", "c"], "3 listeners: b is SILENTLY skipped, no exception")

    calls.clear()
    two = NaiveSubject()

    def one_shot2(e: LotEvent) -> None:
        calls.append("oneShot")
        two.unsubscribe(one_shot2)

    two.subscribe(one_shot2)
    two.subscribe(lambda e: calls.append("b"))
    two.publish(full)                          # still no exception ...
    check(calls == ["oneShot"], "2 listeners: b is SILENTLY skipped, no exception")

    # ---- hazard 2 on the naive list: a throwing listener starves the rest ----
    starving = NaiveSubject()
    starved: list[str] = []

    def broken(e: LotEvent) -> None:
        raise RuntimeError("listener a broke")

    starving.subscribe(broken)
    starving.subscribe(lambda e: starved.append("b"))
    publisher_saw_it = False
    try:
        starving.publish(full)
    except RuntimeError:
        publisher_saw_it = True
    check(publisher_saw_it and not starved, "naive: a throwing listener aborts delivery; b never runs; the publisher sees the exception")

    # ---- the fix for 1 and 2 ----
    errors: list[str] = []
    subject = Subject(lambda ex: errors.append(str(ex)))
    calls.clear()
    sub_box: list[Subscription] = []

    def once(e: LotEvent) -> None:
        calls.append("oneShot")
        sub_box[0].close()

    sub_box.append(subject.subscribe(once))

    def broken_b(e: LotEvent) -> None:
        raise RuntimeError("listener b broke")

    subject.subscribe(broken_b)
    subject.subscribe(lambda e: calls.append("c"))
    subject.publish(full)
    check(calls == ["oneShot", "c"], "snapshot: self-unsubscribe is safe, c still runs after b threw")
    check(errors == ["listener b broke"], "the failure was reported, not swallowed")
    calls.clear()
    subject.publish(full)
    check(calls == ["c"], "oneShot is gone on the next event")

    # a listener added during delivery misses the current event, sees the next
    late = Subject(lambda ex: None)
    late_calls: list[str] = []

    def adds_late(e: LotEvent) -> None:
        late.subscribe(lambda x: late_calls.append("late"))

    late.subscribe(adds_late)
    late.publish(full)
    check(not late_calls, "added during delivery: not called for the current event")
    late.publish(full)
    check(len(late_calls) == 1, "added during delivery: called for the next event")

    # the same listener subscribed twice is called twice; one close() removes only one
    twice = Subject(lambda ex: None)
    hits = 0

    def counter(e: LotEvent) -> None:
        nonlocal hits
        hits += 1

    s1 = twice.subscribe(counter)
    twice.subscribe(counter)
    twice.publish(full)
    check(hits == 2, "double subscription: double delivery")
    s1.close()
    twice.publish(full)
    check(hits == 3, "double subscription: one close() leaves one")

    # ---- hazard 3: the leak ----
    bus = Subject(lambda ex: None)
    screen = SettingsScreen()
    screen_ref = weakref.ref(screen)
    screen_sub = bus.subscribe(screen)
    screen = None                             # the "screen" is closed; nobody unsubscribed
    gc.collect()
    check(screen_ref() is not None, "leak: the subject's list keeps a closed screen alive")
    check(bus.listener_count() == 1, "leak: still subscribed")
    screen_sub.close()
    screen_sub = None                         # the handle also holds the listener: drop it too
    gc.collect()
    collected = screen_ref() is None
    check(bus.listener_count() == 0, "after close(): unsubscribed")
    print(f"observation: screen collectable after close() = {collected} (refcounting, deterministic)")

    # with-statement ties the subscription to a scope
    with bus.subscribe(lambda e: None) as scoped:
        check(scoped is not None and bus.listener_count() == 1, "subscribed inside the scope")
    check(bus.listener_count() == 0, "unsubscribed on scope exit")

    # ---- hazard 4: a listener that publishes from inside a callback ----
    seen_by_b: list[str] = []
    reentrant = Subject(lambda ex: None)

    def on_parked(e: LotEvent) -> None:
        if isinstance(e, Parked):
            reentrant.publish(LotFull())

    reentrant.subscribe(on_parked)
    reentrant.subscribe(lambda e: seen_by_b.append(name_of(e)))
    reentrant.publish(Parked("KA-01", "A1"))
    check(seen_by_b == ["LotFull", "Parked"], "B sees LotFull BEFORE the Parked that caused it")

    seen_by_b2: list[str] = []
    ordered = OrderedSubject()

    def on_parked2(e: LotEvent) -> None:
        if isinstance(e, Parked):
            ordered.publish(LotFull())

    ordered.subscribe(on_parked2)
    ordered.subscribe(lambda e: seen_by_b2.append(name_of(e)))
    ordered.publish(Parked("KA-01", "A1"))
    check(seen_by_b2 == ["Parked", "LotFull"], "queued delivery keeps causal order")

    # ---- hazard 5: threads ----
    threads, per_thread = 4, 2000
    naive = NaiveSubject()
    naive_errors = 0

    def run_naive() -> None:
        nonlocal naive_errors
        for _ in range(per_thread):
            try:
                naive.subscribe(lambda e: None)
            except Exception:
                naive_errors += 1

    ts = [threading.Thread(target=run_naive) for _ in range(threads)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()

    # observation: naive subject, 8000 concurrent subscribes -> size 8000, errors 0 (GIL makes list.append atomic; the Java race does not reproduce)
    print(f"observation: naive subject, {threads * per_thread} concurrent subscribes -> size {len(naive.listeners)}, errors {naive_errors} (GIL makes list.append atomic; the Java race does not reproduce)")

    shared = Subject(lambda ex: None)

    def run_shared() -> None:
        for _ in range(per_thread):
            shared.subscribe(lambda e: None)

    ts = [threading.Thread(target=run_shared) for _ in range(threads)]
    for t in ts:
        t.start()
    for t in ts:
        t.join()
    check(shared.listener_count() == threads * per_thread, "locked subject: no subscription lost")

    print("02_observer: all checks passed")


if __name__ == "__main__":
    main()
