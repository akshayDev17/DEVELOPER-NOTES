// Port of java/Drivable.java: an interface (a contract with no state).
// C++ has no `interface` keyword: a class with only pure virtual functions plays that role.
#pragma once

class Drivable {
public:
    static constexpr double PI = 3.14;   // Java: `double PI = 3.14;` (implicitly public static final)

    virtual ~Drivable() = default;

    virtual int getWheel() const = 0;
    virtual void setWheels(int numWheels) = 0;
    virtual double getSpeed() const = 0;
    virtual void setSpeed(double speed) = 0;
};
