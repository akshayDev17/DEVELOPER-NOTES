// Port of java/Composition.java.
//
// Reuse by inheritance vs reuse by composition: count how many elements were added.
// The fragile base class bites here only because add() is `virtual`. If add() were not
// virtual, HashBag::addAll would call HashBag::add directly (no double count). That is the
// "make it non-overridable" fix from the README, but the parent has to decide it upfront.
//
// Build: g++ -std=c++17 -Wall -Wextra -o composition Composition.cpp && ./composition
#include <iostream>
#include <memory>
#include <string>
#include <unordered_set>
#include <vector>

template <typename E>
class Bag {
public:
    virtual ~Bag() = default;
    virtual bool add(const E& e) = 0;
    virtual bool addAll(const std::vector<E>& items) = 0;
    virtual int size() const = 0;
};

// The class being reused. Note: addAll() is implemented by calling add() (a private detail).
template <typename E>
class HashBag : public Bag<E> {
public:
    bool add(const E& e) override { return items_.insert(e).second; }

    bool addAll(const std::vector<E>& items) override {
        bool changed = false;
        for (const E& e : items) {
            bool added = add(e);                    // self-use: this->add(), virtual, so a subclass override runs
            changed = changed || added;             // `added` is computed first, so add() always runs
        }
        return changed;
    }

    int size() const override { return static_cast<int>(items_.size()); }

private:
    std::unordered_set<E> items_;
};

// INHERITANCE: counts additions by overriding add() and addAll().
template <typename E>
class InheritedCountingBag : public HashBag<E> {
public:
    bool add(const E& e) override {
        ++addCount_;
        return HashBag<E>::add(e);
    }

    bool addAll(const std::vector<E>& items) override {
        addCount_ += static_cast<int>(items.size());
        return HashBag<E>::addAll(items);           // calls this->add() -> counts AGAIN
    }

    int addCount() const { return addCount_; }

private:
    int addCount_ = 0;
};

// COMPOSITION: holds a Bag and delegates. The held object never calls back into this wrapper.
template <typename E>
class CountingBag : public Bag<E> {
public:
    explicit CountingBag(std::unique_ptr<Bag<E>> inner) : inner_(std::move(inner)) {}   // held by the base type, so it can be swapped

    bool add(const E& e) override {
        ++addCount_;
        return inner_->add(e);
    }

    bool addAll(const std::vector<E>& items) override {
        addCount_ += static_cast<int>(items.size());
        return inner_->addAll(items);               // inner->addAll() calls inner->add(), NOT this->add()
    }

    int size() const override { return inner_->size(); }
    int addCount() const { return addCount_; }

private:
    std::unique_ptr<Bag<E>> inner_;
    int addCount_ = 0;
};

int main() {
    InheritedCountingBag<std::string> byInheritance;
    byInheritance.addAll({"a", "b", "c"});
    std::cout << "inheritance: addCount = " << byInheritance.addCount() << "  (expected 3)\n";

    CountingBag<std::string> byComposition(std::make_unique<HashBag<std::string>>());
    byComposition.addAll({"a", "b", "c"});
    std::cout << "composition: addCount = " << byComposition.addCount() << "  (expected 3)\n";
}
