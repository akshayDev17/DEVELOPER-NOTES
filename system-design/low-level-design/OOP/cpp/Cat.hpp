// Port of java/Cat.java.
#pragma once

#include "Animals.hpp"

class Cat : public Animals {
public:
    std::string favToy = "Yarn";       // new field the Animals class doesn't have

    Cat() = default;
    Cat(const std::string& name, const std::string& food, const std::string& toy)
        : Animals(name, food), favToy(toy) {}

    void playWith() const { std::cout << "Yay " << favToy << "\n"; }

    void walkAround() const override { std::cout << getName() << " purrs around\n"; }   // `override` = Java's @Override

    const std::string& getToy() const { return favToy; }

    // Java's Cat inherits Animals.clone() and still gets a Cat. In C++ the inherited clone()
    // would build an Animals (slicing), so Cat must override it.
    std::unique_ptr<Animals> clone() const override { return std::make_unique<Cat>(*this); }
};
