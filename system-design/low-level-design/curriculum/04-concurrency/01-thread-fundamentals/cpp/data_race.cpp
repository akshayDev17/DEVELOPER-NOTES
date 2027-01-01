// C++: a data race is undefined behaviour, not just "a wrong number".
//
// Java still defines what a racy read may return (a value some thread wrote; the exception is non-volatile long and
// double). C++ places no requirement at all on a program with a data race: the compiler may assume it does not happen
// and optimise on that assumption.
//
//   g++ -std=c++17 -O0 -Wall -Wextra -o race data_race.cpp && ./race   unsafe counter loses updates (a number)
//   g++ -std=c++17 -O2 -Wall -Wextra -o race data_race.cpp && ./race   unsafe counter looks CORRECT: see below
//
// At -O2 the compiler turns the 250000-iteration loop into one load, one "add 250000" and one store, because with no
// other thread allowed to touch the variable that is equivalent. (Checked in the generated assembly of Apple clang 17,
// arm64, with `g++ -std=c++17 -O2 -S`.) The race window shrinks to a few instructions, so lost updates become very rare: the bug is
// still there and has only become harder to see.
//
// Only the mutex version is asserted. Races are nondeterministic; the unsafe counter just reports what it observed.
#include <cassert>
#include <cstdio>
#include <mutex>
#include <thread>
#include <vector>

constexpr int kThreads = 4;
constexpr int kPerThread = 250000;
constexpr int kExpected = kThreads * kPerThread;

int unsafe_counter = 0;            // BROKEN: plain int written by several threads
int locked_counter = 0;
std::mutex counter_mutex;

template <typename Work>
void run_threads(Work work) {
    std::vector<std::thread> threads;
    for (int t = 0; t < kThreads; ++t) threads.emplace_back(work);
    for (auto& thread : threads) thread.join();
}

int main() {
    std::printf("unsafe: expected %d, observed", kExpected);
    for (int run = 0; run < 5; ++run) {
        unsafe_counter = 0;
        run_threads([] { for (int i = 0; i < kPerThread; ++i) ++unsafe_counter; });   // data race: undefined behaviour
        std::printf(" %d", unsafe_counter);
    }
    std::printf("\n");

    for (int run = 0; run < 5; ++run) {
        locked_counter = 0;
        run_threads([] {
            for (int i = 0; i < kPerThread; ++i) {
                std::lock_guard<std::mutex> guard(counter_mutex);
                ++locked_counter;
            }
        });
        assert(locked_counter == kExpected);
    }
    std::printf("locked: expected %d, observed %d in all 5 runs (asserted)\n", kExpected, kExpected);
}
