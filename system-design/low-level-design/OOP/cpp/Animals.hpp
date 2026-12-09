// Port of java/Animals.java.
//
// Differences from Java worth knowing:
//   * Java instance methods are virtual by default; in C++ you must say `virtual` to get
//     dynamic dispatch (section 4 of the README). walkAround/eatStuff/clone are virtual here.
//   * Java `protected final` on a method: C++ `final` only applies to VIRTUAL functions. A
//     non-virtual function cannot be overridden anyway (a subclass can only hide it), so
//     changeName/getName are simply protected and non-virtual.
//   * Java's Object.clone() makes a copy of the RUNTIME class automatically. C++ has no such
//     thing: copying through an Animals pointer would slice. The usual fix is a virtual
//     clone() that every subclass overrides (see Cat::clone).
#pragma once

#include <iostream>
#include <memory>
#include <string>

class Animals {
public:
    std::string favFood = "Food";

    Animals() = default;
    Animals(const std::string& name, const std::string& food) : favFood(food) { changeName(name); }
    virtual ~Animals() = default;      // needed so deleting through Animals* destroys the Cat too

    virtual void eatStuff() const { std::cout << "Yum " << favFood << "\n"; }
    virtual void walkAround() const { std::cout << name_ << " walks\n"; }

    virtual std::unique_ptr<Animals> clone() const { return std::make_unique<Animals>(*this); }

protected:
    void changeName(const std::string& newName) { name_ = newName; }
    const std::string& getName() const { return name_; }

private:
    std::string name_ = "Animal";
};
