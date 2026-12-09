"""Singleton: one instance, one global access point. Python spellings, then what threads cannot fix.

Port of ../../java/04_singleton/Main.java. Needs Python 3.12+ (PEP 695 generics).

Part 1, threads: 8 threads are released together by a threading.Barrier and all ask for the
instance for the first time. Every constructor sleeps 50 ms (a stand-in for expensive setup)
to widen the race window; that is the same trick the Java version uses. Each lazy variant is
run ROUNDS times and the observed numbers are printed.
    NaiveLazy     check-then-act, no lock           -> may build several (NOT asserted)
    CachedLazy    @functools.cache                  -> may build several (NOT asserted)
    SyncLazy      lock on every call                -> exactly one (asserted)
    DclLazy       double-checked locking            -> exactly one (asserted)
    MetaSingleton metaclass __call__ + DCL          -> exactly one (asserted)
    EagerSingleton / EnumSingleton  built at import / class creation -> one (asserted)
The Java HolderSingleton has no Python twin: it leans on the JVM class-initialisation lock.
The nearest thing, a module-level instance, is shown in Part 3.

A race is nondeterministic, so this file never asserts that one happens. It reports what it
saw, and says so if the bug did not reproduce. It then repeats NaiveLazy with no sleep (Barrier
only), and again with sys.setswitchinterval(1e-6), to show how much the sleep was doing.

Part 2, threads are not the only way to get a second instance: pickle, calling the class,
a "private" attribute, object.__new__.

PYTHON DETAIL
    * No private constructors: PlainSingleton() always works. A guard in __new__ stops the
      accidental call, not object.__new__(cls). A leading double underscore only renames the
      attribute (name mangling); it is not enforcement. `@final` is checker-only too.
    * No `volatile`. In Java, DCL without it can publish a half-built object. In CPython the
      name is bound only after __init__ returns, and DclLazy never built a second instance in
      the runs below. That is an observation, not a proof, and a free-threaded build (3.13t+)
      was NOT tested, so do not assume it there.
    * What the GIL does NOT change: check-then-act. The GIL is released at blocking calls
      (sleep, I/O) and every sys.getswitchinterval() (5 ms), so two threads can both pass
      `if instance is None` before either assigns. The lock and the second check stay.
    * @functools.cache looks like the lazy-and-safe answer but takes no lock around the
      call (see its maxsize=None branch in functools.py): concurrent first calls each build.
    * Idiomatic: a module-level instance (Part 3). Importing runs the module body once, under
      the import lock, and sys.modules caches it.

Run:  python3 main.py
"""
import importlib
import pickle
import sys
import tempfile
import threading
import time
from collections import Counter
from collections.abc import Callable
from dataclasses import dataclass
from enum import Enum, auto
from functools import cache
from pathlib import Path
from typing import Any, ClassVar

THREADS = 8
SETUP_SECONDS = 0.05          # stand-in for expensive setup; widens the race window
ROUNDS = 10                   # per lazy variant, with the sleep
NO_SLEEP_ROUNDS = 500         # Barrier only, no sleep


class Constructions:
    """Counts constructions per variant and simulates slow setup."""
    _counts: ClassVar[Counter[str]] = Counter()
    _lock: ClassVar[threading.Lock] = threading.Lock()
    delay: ClassVar[float] = SETUP_SECONDS

    @classmethod
    def record(cls, variant: str) -> None:
        with cls._lock:
            cls._counts[variant] += 1
        if cls.delay:
            time.sleep(cls.delay)

    @classmethod
    def count(cls, variant: str) -> int:
        return cls._counts[variant]

    @classmethod
    def reset(cls, variant: str) -> None:
        cls._counts[variant] = 0


class NaiveLazy:
    _instance: ClassVar["NaiveLazy | None"] = None

    def __init__(self) -> None:
        Constructions.record("naive")

    @classmethod
    def get_instance(cls) -> "NaiveLazy":
        if cls._instance is None:                              # two threads can both see None
            cls._instance = cls()
        return cls._instance

    @classmethod
    def reset(cls) -> None:
        cls._instance = None


class CachedLazy:
    def __init__(self) -> None:
        Constructions.record("cache")


@cache
def get_cached() -> CachedLazy:                                # Pythonic-looking; no lock around the call
    return CachedLazy()


class SyncLazy:
    _instance: ClassVar["SyncLazy | None"] = None
    _lock: ClassVar[threading.Lock] = threading.Lock()

    def __init__(self) -> None:
        Constructions.record("sync")

    @classmethod
    def get_instance(cls) -> "SyncLazy":
        with cls._lock:                                        # correct; every call pays for the lock
            if cls._instance is None:
                cls._instance = cls()
            return cls._instance

    @classmethod
    def reset(cls) -> None:
        cls._instance = None


class DclLazy:
    _instance: ClassVar["DclLazy | None"] = None               # no `volatile` in Python; see PYTHON DETAIL
    _lock: ClassVar[threading.Lock] = threading.Lock()

    def __init__(self) -> None:
        Constructions.record("dcl")

    @classmethod
    def get_instance(cls) -> "DclLazy":
        local = cls._instance                                  # fast path: no lock once built
        if local is None:
            with cls._lock:
                local = cls._instance                          # second check, under the lock
                if local is None:
                    cls._instance = local = cls()
        return local

    @classmethod
    def reset(cls) -> None:
        cls._instance = None


class SingletonMeta(type):
    """Metaclass spelling: every MetaSingleton() call returns the one instance."""
    _instances: ClassVar[dict[type, object]] = {}
    _lock: ClassVar[threading.Lock] = threading.Lock()

    def __call__(cls, *args: Any, **kwargs: Any) -> Any:
        if cls not in SingletonMeta._instances:
            with SingletonMeta._lock:
                if cls not in SingletonMeta._instances:
                    SingletonMeta._instances[cls] = super().__call__(*args, **kwargs)
        return SingletonMeta._instances[cls]


class MetaSingleton(metaclass=SingletonMeta):
    def __init__(self) -> None:
        Constructions.record("meta")


class EagerSingleton:
    def __init__(self) -> None:
        Constructions.record("eager")


EAGER = EagerSingleton()                                       # built at import, before any thread exists


class EnumSingleton(Enum):
    INSTANCE = auto()

    def __init__(self, *_: object) -> None:                    # runs once, when the class is created
        Constructions.record("enum")


# ---------------------------------------------------------------- Part 2

class PlainSingleton:
    pass


PLAIN = PlainSingleton()


class ResolvedSingleton:
    def __reduce__(self) -> str:                               # pickle: "this object is the global named RESOLVED"
        return "RESOLVED"


RESOLVED = ResolvedSingleton()


class GuardedSingleton:
    _created: ClassVar[bool] = False

    def __new__(cls) -> "GuardedSingleton":
        if cls._created:
            raise RuntimeError("already created")
        cls._created = True
        return super().__new__(cls)


GUARDED = GuardedSingleton()


class MangledSingleton:
    __instance: ClassVar["MangledSingleton | None"] = None     # stored as _MangledSingleton__instance

    @classmethod
    def get_instance(cls) -> "MangledSingleton":
        if cls.__instance is None:
            cls.__instance = cls()
        return cls.__instance


# ---------------------------------------------------------------- harness

@dataclass(frozen=True)
class Variant:
    label: str
    key: str
    get: Callable[[], object]
    reset: Callable[[], None]


def run_threads(getter: Callable[[], object], n: int = THREADS) -> int:
    """Release n threads at once; return how many distinct objects they saw."""
    barrier = threading.Barrier(n)
    seen: list[object] = [None] * n

    def worker(i: int) -> None:
        barrier.wait()
        seen[i] = getter()

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(n)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    return len({id(o) for o in seen})


def run_rounds(v: Variant, rounds: int) -> list[tuple[int, int]]:
    """Per round: (constructions, distinct objects seen)."""
    results = []
    for _ in range(rounds):
        v.reset()
        Constructions.reset(v.key)
        distinct = run_threads(v.get)
        results.append((Constructions.count(v.key), distinct))
    return results


def report(label: str, results: list[tuple[int, int]]) -> int:
    """Print observed numbers; return how many rounds built more than one instance."""
    built = [b for b, _ in results]
    seen = [d for _, d in results]
    raced = sum(1 for b in built if b > 1)
    print(f"{label:<14} {len(results):>3} runs: constructed {min(built)}..{max(built)}, "
          f"distinct seen {min(seen)}..{max(seen)}, built more than one in {raced}/{len(results)} runs")
    return raced


def reset_cached() -> None:
    get_cached.cache_clear()


def reset_meta() -> None:
    SingletonMeta._instances.pop(MetaSingleton, None)


def module_level_singleton() -> tuple[int, int]:
    """Part 3: write a one-line-of-state module to a temp dir; 8 threads import it at once."""
    body = "import time\nconstructed = 0\ntime.sleep(0.05)\nconstructed += 1\nlot = object()\n"
    sys.dont_write_bytecode = True
    with tempfile.TemporaryDirectory() as tmp:
        (Path(tmp) / "registry_demo.py").write_text(body)
        sys.path.insert(0, tmp)
        importlib.invalidate_caches()
        try:
            distinct = run_threads(lambda: importlib.import_module("registry_demo").lot)
            return sys.modules["registry_demo"].constructed, distinct
        finally:
            sys.path.remove(tmp)
            sys.modules.pop("registry_demo", None)


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def expect_error[E: BaseException](exc_type: type[E], fn: Callable[[], object]) -> E:
    try:
        fn()
    except exc_type as error:
        return error
    raise AssertionError(f"expected {exc_type.__name__}")


def roundtrip[T](obj: T) -> T:
    return pickle.loads(pickle.dumps(obj))                     # type: ignore[no-any-return]


def main() -> None:
    gil = getattr(sys, "_is_gil_enabled", lambda: True)()
    print(f"Python {sys.version.split()[0]}, GIL enabled: {gil}, {THREADS} threads, "
          f"constructor sleeps {int(SETUP_SECONDS * 1000)} ms, Barrier release")

    # Part 1: lazy variants
    naive = Variant("NaiveLazy", "naive", NaiveLazy.get_instance, NaiveLazy.reset)
    cached = Variant("CachedLazy", "cache", get_cached, reset_cached)
    sync = Variant("SyncLazy", "sync", SyncLazy.get_instance, SyncLazy.reset)
    dcl = Variant("DclLazy", "dcl", DclLazy.get_instance, DclLazy.reset)
    meta = Variant("MetaSingleton", "meta", MetaSingleton, reset_meta)

    for v in (naive, cached):                                  # races: report, never assert
        raced = report(v.label, run_rounds(v, ROUNDS))
        verdict = "race reproduced" if raced else "race did NOT reproduce on this machine and GIL"
        print(f"               -> {verdict} ({raced}/{ROUNDS} runs)")
    for v in (sync, dcl, meta):                                # fixed: exactly one, every run
        results = run_rounds(v, ROUNDS)
        report(v.label, results)
        check(all(r == (1, 1) for r in results), f"{v.label}: exactly one instance in every run")

    eager_distinct = run_threads(lambda: EAGER)
    enum_distinct = run_threads(lambda: EnumSingleton.INSTANCE)
    print(f"{'EagerSingleton':<14} constructed {Constructions.count('eager')}, distinct seen {eager_distinct}")
    print(f"{'EnumSingleton':<14} constructed {Constructions.count('enum')}, distinct seen {enum_distinct}")
    check(Constructions.count("eager") == 1 and eager_distinct == 1, "eager")
    check(Constructions.count("enum") == 1 and enum_distinct == 1, "enum")

    # Part 1b: no sleep in the constructor, Barrier only. How often does the GIL alone let the race happen?
    Constructions.delay = 0
    for v in (naive, cached):
        results = run_rounds(v, NO_SLEEP_ROUNDS)
        raced = sum(1 for b, _ in results if b > 1)
        verdict = "race reproduced" if raced else "race did NOT reproduce"
        print(f"no sleep, {v.label}: built more than one in {raced}/{NO_SLEEP_ROUNDS} runs -> {verdict}")
    default_interval = sys.getswitchinterval()
    sys.setswitchinterval(1e-6)                                # ask the GIL to switch threads far more often
    results = run_rounds(naive, NO_SLEEP_ROUNDS)
    sys.setswitchinterval(default_interval)
    raced = sum(1 for b, _ in results if b > 1)
    print(f"no sleep, switch interval 1 us, NaiveLazy: built more than one in {raced}/{NO_SLEEP_ROUNDS} runs")
    Constructions.delay = SETUP_SECONDS

    # Part 2: serialization
    check(roundtrip(PLAIN) is not PLAIN, "plain: unpickling makes a second instance")
    check(roundtrip(RESOLVED) is RESOLVED, "__reduce__ restores the singleton")
    check(roundtrip(EnumSingleton.INSTANCE) is EnumSingleton.INSTANCE, "enum survives pickle with no extra code")
    print("serialization: plain breaks, __reduce__ fixes it, enum is safe for free")

    # Part 2: "reflection" has no Python equivalent because nothing is private
    check(PlainSingleton() is not PLAIN, "plain: calling the class makes a second instance")
    expect_error(RuntimeError, GuardedSingleton)
    second = object.__new__(GuardedSingleton)                  # skips the guard entirely
    check(second is not GUARDED, "guard: object.__new__ still makes a second instance")
    error = expect_error(ValueError, lambda: EnumSingleton("other"))
    extra = object.__new__(EnumSingleton)                      # a bare object, not a member, but it exists
    check(extra is not EnumSingleton.INSTANCE and extra not in list(EnumSingleton), "enum: object.__new__ bypass")
    first = MangledSingleton.get_instance()
    MangledSingleton._MangledSingleton__instance = None        # type: ignore[attr-defined]  # reset from outside
    check(MangledSingleton.get_instance() is not first, "name mangling: not enforcement")
    print(f"not enforced: plain breaks; guard refuses a call but not object.__new__; enum refuses ({error}) "
          "but not object.__new__; a mangled attribute can be reset")

    # Part 3: the idiomatic Python answer
    constructed, distinct = module_level_singleton()
    print(f"module-level   constructed {constructed}, distinct seen {distinct} (8 threads importing at once)")
    check(constructed == 1 and distinct == 1, "module-level instance: one construction, one object")

    print("04_singleton: all checks passed")


if __name__ == "__main__":
    main()
