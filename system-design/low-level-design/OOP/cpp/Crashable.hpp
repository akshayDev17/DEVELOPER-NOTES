// Port of java/Crashable.java: an abstract class (shared state + shared behaviour + pure virtual methods).
// In C++, "abstract" means "has at least one pure virtual function (= 0)".
#pragma once

class Crashable {
public:
    bool carDrivable = true;

    virtual ~Crashable() = default;

    void youCrashed() { carDrivable = false; }      // already implemented, shared by every subclass

    virtual void setCarStrength(int strength) = 0;
    virtual int getCarStrength() const = 0;
};
