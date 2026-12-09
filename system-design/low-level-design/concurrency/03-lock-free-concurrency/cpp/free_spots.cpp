// std::atomic and compare_exchange: the C++ counterpart of AtomicInteger and the CAS retry loop.
//
//   A. fetch_add with memory_order_relaxed: a pure counter needs atomicity, not ordering.
//   B. free-spots tryAcquire as a compare_exchange_weak loop: exactly `capacity` grants.
//   C. release/acquire: publish plain data through an atomic flag.
//   D. is_lock_free: which atomics are real hardware atomics on this machine (observed).
//
// All asserted checks are deterministic for correct code. Nothing here depends on a race occurring.
//
// Build + run:  g++ -std=c++17 -O2 -Wall -Wextra -pthread free_spots.cpp -o free_spots && ./free_spots
#include <atomic>
#include <cassert>
#include <cstdint>
#include <cstdio>
#include <thread>
#include <vector>

static void run_together(int threads, void (*body)(int)) {
    std::atomic<bool> go{false};
    std::vector<std::thread> ts;
    for (int i = 0; i < threads; i++) {
        ts.emplace_back([&go, body, i] {
            while (!go.load(std::memory_order_acquire)) std::this_thread::yield();
            body(i);
        });
    }
    go.store(true, std::memory_order_release);
    for (auto& t : ts) t.join();
}

// ---- A. counter ------------------------------------------------------------------------------------
static std::atomic<long> tickets{0};

static void issue_tickets(int) {
    for (int i = 0; i < 200000; i++) tickets.fetch_add(1, std::memory_order_relaxed);
}

// ---- B. bounded decrement as a CAS loop --------------------------------------------------------------
static std::atomic<int> free_spots{0};
static std::atomic<int> granted{0};

static bool try_acquire() {
    int current = free_spots.load(std::memory_order_relaxed);
    while (true) {
        if (current == 0) return false;
        // On failure compare_exchange_weak writes the fresh value into `current`, so the loop re-checks the bound.
        // "weak" may fail spuriously (cheaper on some CPUs); that is fine inside a loop.
        if (free_spots.compare_exchange_weak(current, current - 1, std::memory_order_acq_rel, std::memory_order_relaxed))
            return true;
    }
}

static void grab(int) {
    if (try_acquire()) granted.fetch_add(1, std::memory_order_relaxed);
}

// ---- C. release / acquire ----------------------------------------------------------------------------
static int payload = 0;                 // plain, non-atomic data
static std::atomic<bool> ready{false};  // the flag that publishes it

static void publish_and_read(int id) {
    if (id == 0) {
        payload = 42;                                    // 1. write the data
        ready.store(true, std::memory_order_release);    // 2. release: everything before this is visible to an acquirer
    } else {
        while (!ready.load(std::memory_order_acquire)) std::this_thread::yield();   // acquire pairs with the release
        assert(payload == 42);                           // guaranteed to see the write
    }
}

// ---- D. what is really lock-free here -----------------------------------------------------------------
struct TaggedHead { std::uint32_t index; std::uint32_t tag; };   // index + version stamp: the AtomicStampedReference idea, by hand
struct WideHead   { std::uint64_t pointer; std::uint64_t tag; }; // pointer + stamp: needs a double-width CAS (16 bytes)

int main() {
    run_together(8, issue_tickets);
    assert(tickets.load() == 8 * 200000);
    std::printf("A. 8 threads x 200000 fetch_add(relaxed): %ld (exact)\n", tickets.load());

    const int capacity = 4, rounds = 300;
    for (int r = 0; r < rounds; r++) {
        free_spots.store(capacity);
        granted.store(0);
        run_together(12, grab);
        assert(granted.load() == capacity);
        assert(free_spots.load() == 0);
    }
    std::printf("B. compare_exchange_weak tryAcquire: exactly %d granted in all %d rounds\n", capacity, rounds);

    ready.store(false);
    run_together(2, publish_and_read);
    std::printf("C. release/acquire: reader saw payload %d\n", payload);

    std::atomic<TaggedHead> narrow{TaggedHead{0, 0}};
    std::atomic<WideHead> wide{WideHead{0, 0}};
    std::printf("D. observed on this machine: atomic<int>::is_always_lock_free=%d, atomic<8-byte index+tag>::is_lock_free()=%d, "
                "atomic<16-byte pointer+tag>::is_lock_free()=%d\n",
                (int)std::atomic<int>::is_always_lock_free, (int)narrow.is_lock_free(), (int)wide.is_lock_free());
    std::printf("all deterministic checks passed\n");
    return 0;
}
