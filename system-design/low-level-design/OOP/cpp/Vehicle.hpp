// Port of java/Vehicle.java: one abstract class + one interface.
//
// Java allows one `extends` and many `implements`. C++ allows several public bases of any
// kind, so Crashable (state + behaviour) and Drivable (contract) are both just bases.
#pragma once

#include <memory>

#include "Crashable.hpp"
#include "Drivable.hpp"

class Vehicle : public Crashable, public Drivable {
public:
    int numWheels = 2;
    double theSpeed = 0;
    int carStrength = 0;

    Vehicle() = default;
    Vehicle(int wheels, double speed) {
        setSpeed(speed);
        setWheels(wheels);
    }

    int getWheel() const override { return numWheels; }
    void setWheels(int wheels) override { numWheels = wheels; }

    double getSpeed() const override { return theSpeed; }
    void setSpeed(double speed) override { theSpeed = speed; }

    void setCarStrength(int strength) override { carStrength = strength; }
    int getCarStrength() const override { return carStrength; }

    std::unique_ptr<Vehicle> clone() const { return std::make_unique<Vehicle>(*this); }
};
