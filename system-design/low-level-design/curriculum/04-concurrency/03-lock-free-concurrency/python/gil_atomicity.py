"""
What the GIL does and does not make atomic. CPython only; the rules below are implementation
behaviour, not language guarantees (free-threaded builds, PyPy and other interpreters differ).

  1. dis shows that `counter += 1` is several bytecodes, not one step.
  2. Observed: 8 threads x 500k `counter += 1`. Under the GIL this may come out exact even though
     nothing promises it. Reported, not asserted.
  3. Observed: check-then-act with a call in between oversells. Reported, not asserted.
     The Lock version is asserted exact.
  4. Single operations like list.append are atomic under the GIL: asserted.
  5. The standard library has no compare-and-swap / atomic integer.

Run:  python3 gil_atomicity.py        (needs Python 3.13 for sys._is_gil_enabled; falls back otherwise)
"""
import dis
import itertools
import sys
import threading

sys.setswitchinterval(1e-6)  # ask for thread switches as often as the interpreter allows: makes races easier to see

THREADS = 8


def run_together(n, body):
    start = threading.Barrier(n)
    errors = []

    def wrapper(i):
        try:
            start.wait(timeout=30)
            body(i)
        except BaseException as e:  # noqa: BLE001 - report any failure from a worker
            errors.append(e)

    ts = [threading.Thread(target=wrapper, args=(i,), daemon=True) for i in range(n)]
    for t in ts:
        t.start()
    for t in ts:
        t.join(timeout=60)
        if t.is_alive():
            raise RuntimeError("timed out")
    if errors:
        raise errors[0]


counter = 0


def increment_global():
    global counter
    counter += 1


def section_1_bytecode():
    print("1. bytecode of `counter += 1` (global):")
    out = []
    for ins in dis.get_instructions(increment_global):
        if ins.opname not in ("RESUME", "RETURN_CONST", "RETURN_VALUE", "NOP", "CACHE"):
            out.append(ins.opname)
    print("   " + " -> ".join(out))
    assert len(out) >= 3, "a read, an add and a write: more than one step"


def section_2_plus_equals():
    global counter
    per = 500_000
    counter = 0

    def body(_):
        global counter
        for _ in range(per):
            counter += 1

    run_together(THREADS, body)
    print(f"2. `counter += 1`: expected {THREADS * per}, observed {counter}   <- not asserted (exact today does not mean guaranteed)")

    lock = threading.Lock()
    counter = 0

    def locked(_):
        global counter
        for _ in range(per):
            with lock:
                counter += 1

    run_together(THREADS, locked)
    assert counter == THREADS * per, counter
    print(f"   with a Lock: {counter} (exact, asserted)")


def section_3_check_then_act():
    rounds, capacity = 300, 4

    def pause():  # any function call is a point where CPython may hand the GIL to another thread
        pass

    oversold = 0
    for _ in range(rounds):
        state = {"free": capacity, "granted": 0}

        def naive(_):
            if state["free"] > 0:
                pause()
                state["free"] -= 1
                state["granted"] += 1

        run_together(12, naive)
        if state["granted"] > capacity:
            oversold += 1
    print(f"3. check-then-act with a call in between: oversold in {oversold} of {rounds} rounds   <- nondeterministic, not asserted")

    lock = threading.Lock()
    for _ in range(rounds):
        state = {"free": capacity, "granted": 0}

        def safe(_):
            with lock:
                if state["free"] > 0:
                    pause()
                    state["free"] -= 1
                    state["granted"] += 1

        run_together(12, safe)
        assert state["granted"] == capacity, state
    print(f"   with a Lock around check+act: exactly {capacity} granted in all {rounds} rounds (asserted)")


def section_4_single_ops():
    items = []
    per = 100_000
    run_together(THREADS, lambda i: [items.append(i) for _ in range(per)])
    assert len(items) == THREADS * per, len(items)

    d = {}
    run_together(THREADS, lambda i: [d.__setitem__((i, k), k) for k in range(per // 10)])
    assert len(d) == THREADS * (per // 10), len(d)

    ids = itertools.count()
    taken = []
    run_together(THREADS, lambda i: taken.extend(next(ids) for _ in range(per // 10)))
    assert sorted(taken) == list(range(THREADS * (per // 10))), "next(itertools.count()) handed out a duplicate"
    print(f"4. list.append x {THREADS * per}, dict item assignment, next(itertools.count()): all exact (asserted; CPython-with-GIL behaviour)")


def section_5_no_cas():
    names = [n for n in dir(threading) if "tomic" in n.lower() or "cas" == n.lower()]
    assert names == [], names
    print("5. threading has no atomic / compare-and-swap names (searched dir(threading) for 'atomic'/'cas')")


if __name__ == "__main__":
    gil = sys._is_gil_enabled() if hasattr(sys, "_is_gil_enabled") else "unknown (pre-3.13)"
    print(f"CPython {sys.version.split()[0]}, GIL enabled: {gil}")
    section_1_bytecode()
    section_2_plus_equals()
    section_3_check_then_act()
    section_4_single_ops()
    section_5_no_cas()
    print("all deterministic checks passed")
