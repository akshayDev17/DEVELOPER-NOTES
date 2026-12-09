// Bounded buffer in C++: std has no blocking queue, so you build it from mutex + condition_variable.
//
// The two things that matter, and both are the Java lessons again:
//   1. wait(lock, predicate) is the `while` loop: it re-checks after every wake-up (spurious ones included).
//   2. Two condition variables (not_full, not_empty), so a notify_one can only reach the right kind of thread.
//
// Build/run: clang++ -std=c++17 -Wall -Wextra -pthread bounded_buffer.cpp -o bb && ./bb
#include <atomic>
#include <condition_variable>
#include <cstdio>
#include <deque>
#include <mutex>
#include <thread>
#include <vector>

template <typename T>
class BoundedBuffer {
 public:
  explicit BoundedBuffer(std::size_t capacity) : capacity_(capacity) {}

  void put(T item) {
    std::unique_lock<std::mutex> lock(mu_);
    not_full_.wait(lock, [&] { return items_.size() < capacity_; });  // predicate = the `while`
    items_.push_back(std::move(item));
    not_empty_.notify_one();
  }

  T take() {
    std::unique_lock<std::mutex> lock(mu_);
    not_empty_.wait(lock, [&] { return !items_.empty(); });
    T item = std::move(items_.front());
    items_.pop_front();
    not_full_.notify_one();
    return item;
  }

 private:
  std::mutex mu_;
  std::condition_variable not_full_, not_empty_;
  std::deque<T> items_;
  const std::size_t capacity_;
};

int main() {
  constexpr int kProducers = 4, kPerProducer = 20000, kConsumers = 3, kTotal = kProducers * kPerProducer;
  constexpr int kPoison = -1;
  BoundedBuffer<int> buf(8);
  std::vector<std::atomic<int>> seen(kTotal);
  for (auto& s : seen) s = 0;

  std::vector<std::thread> consumers, producers;
  for (int c = 0; c < kConsumers; ++c) {
    consumers.emplace_back([&] {
      for (int item; (item = buf.take()) != kPoison;) seen[item].fetch_add(1);
    });
  }
  for (int p = 0; p < kProducers; ++p) {
    producers.emplace_back([&, p] {
      for (int i = 0; i < kPerProducer; ++i) buf.put(p * kPerProducer + i);
    });
  }
  for (auto& t : producers) t.join();
  for (int c = 0; c < kConsumers; ++c) buf.put(kPoison);  // one pill per consumer, after every producer is done
  for (auto& t : consumers) t.join();

  for (int i = 0; i < kTotal; ++i) {
    if (seen[i].load() != 1) {
      std::printf("FAIL: item %d consumed %d times\n", i, seen[i].load());
      return 1;
    }
  }
  std::printf("%d items, each consumed exactly once\n", kTotal);
  return 0;
}
