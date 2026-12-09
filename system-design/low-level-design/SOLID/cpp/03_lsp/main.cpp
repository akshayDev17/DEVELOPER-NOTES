/*
 * LSP: code written against a type must keep working when given ANY subtype.
 * The compiler checks signatures (`override`); LSP is about BEHAVIOUR, which it cannot check.
 *
 * Example 1 (Bird/Penguin): a subtype that cannot do what the base type promises.
 * Example 2 (Rectangle/Square): a subtype that breaks an assumption clients rely on.
 *
 * WRONG FIRST DESIGN
 *   Penguin extends Bird and its fly() throws. Square extends Rectangle and both setters
 *   change both sides, so a client that sets 5 x 4 gets area 16, not 20.
 *
 * THE FIX
 *   Split by capability (Bird -> FlyingBird -> Sparrow; Penguin extends Bird only), so a
 *   Penguin cannot be passed where a flyer is needed. Shapes become immutable types that
 *   implement Shape; there is no shared mutable state left to break.
 *
 * C++ DETAIL
 *   * Polymorphism needs references or pointers. Java's List<Bird> holds references; a
 *     std::vector<Bird> holds COPIES and SLICES each Penguin into a plain Bird (shown at the
 *     end of main: the violation vanishes with the Penguin). The flock is therefore a
 *     vector<unique_ptr<Bird>>, and stretch() takes Rectangle&: by value it would slice a
 *     Square into a Rectangle and also return 20 (checked in scratch).
 *   * Virtual is opt-in. The Square bug needs setWidth/setHeight to be `virtual`: without it
 *     Square only HIDES them, stretch(Rectangle&) calls Rectangle's versions, and the bug
 *     disappears for the wrong reason (static dispatch). Checked in scratch: it returns 20.
 *   * "Does not compile" shows up one step earlier than in Java: at the push_back that puts a
 *     Penguin into a flock of flyers (unique_ptr<Penguin> -> unique_ptr<FlyingBird>).
 *   * Java `abstract class Bird` needs no abstract method; C++ has no such thing, so Bird is
 *     kept un-instantiable with a protected constructor.
 *   * Java's UnsupportedOperationException has no exact twin; std::logic_error is the nearest.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -Wpedantic -Werror -o sol main.cpp && ./sol
 */
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace before {

class Bird {
public:
    virtual ~Bird() = default;
    virtual std::string fly() const { return "flies"; }
};

class Sparrow : public Bird {};

class Penguin : public Bird {
public:
    std::string fly() const override { throw std::logic_error("penguins cannot fly"); }
};

// Written against Bird, as the base type promises.
int migrate(const std::vector<std::unique_ptr<Bird>>& flock) {
    int flew = 0;
    for (const auto& b : flock) { b->fly(); flew++; }
    return flew;
}

class Rectangle {
public:
    virtual ~Rectangle() = default;

    virtual void setWidth(int w) { width_ = w; }
    virtual void setHeight(int h) { height_ = h; }
    int area() const { return width_ * height_; }

protected:
    int width_ = 0, height_ = 0;
};

// Mathematically a rectangle; as a MUTABLE type it breaks "width and height are independent".
class Square : public Rectangle {
public:
    void setWidth(int w) override { width_ = w; height_ = w; }
    void setHeight(int h) override { width_ = h; height_ = h; }
};

// Client assumption: after setting 5 x 4 the area is 20.
int stretch(Rectangle& r) {
    r.setWidth(5);
    r.setHeight(4);
    return r.area();
}

}  // namespace before

namespace after {

// The hierarchy only promises what every member can do.
class Bird {
public:
    virtual ~Bird() = default;
    virtual std::string eat() const { return "eats"; }

protected:
    Bird() = default;
};

class FlyingBird : public Bird {
public:
    virtual std::string fly() const = 0;
};

class Sparrow : public FlyingBird {
public:
    std::string fly() const override { return "flies"; }
};

class Penguin : public Bird {
public:
    std::string swim() const { return "swims"; }
};

// Needs flying, so it asks for FlyingBird. A Penguin cannot be put in this flock.
int migrate(const std::vector<std::unique_ptr<FlyingBird>>& flock) {
    int flew = 0;
    for (const auto& b : flock) { b->fly(); flew++; }
    return flew;
}

// No shared mutable state to break: each type states exactly what it is.
class Shape {
public:
    virtual ~Shape() = default;
    virtual int area() const = 0;
};

class Rectangle : public Shape {
public:
    Rectangle(int width, int height) : width_(width), height_(height) {}
    int area() const override { return width_ * height_; }

private:
    const int width_, height_;
};

class Square : public Shape {
public:
    explicit Square(int side) : side_(side) {}
    int area() const override { return side_ * side_; }

private:
    const int side_;
};

}  // namespace after

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

template <typename F>
static std::string errorOf(F action) {
    try {
        action();
    } catch (const std::exception& e) {
        return e.what();
    }
    throw std::runtime_error("expected an exception");
}

int main() {
    // Example 1: before
    std::vector<std::unique_ptr<before::Bird>> mixedFlock;
    mixedFlock.push_back(std::make_unique<before::Sparrow>());
    mixedFlock.push_back(std::make_unique<before::Penguin>());
    std::string crash = errorOf([&] { before::migrate(mixedFlock); });
    std::cout << "before: migrate() crashed: " << crash << "\n";
    check(crash == "penguins cannot fly", "the penguin breaks the client");

    // Example 1: after
    std::vector<std::unique_ptr<after::FlyingBird>> flyers;
    flyers.push_back(std::make_unique<after::Sparrow>());
    flyers.push_back(std::make_unique<after::Sparrow>());
    check(after::migrate(flyers) == 2, "after: only flyers are accepted");
    check(after::Penguin().swim() == "swims", "penguin keeps its own abilities");
    // DOES NOT COMPILE: a Penguin is not a FlyingBird.
    //   flyers.push_back(std::make_unique<after::Penguin>());
    //   error: no matching member function for call to 'push_back'
    //   note: candidate function not viable: no known conversion from
    //         'unique_ptr<after::Penguin, ...>' to 'unique_ptr<after::FlyingBird, ...>'
    //   (Apple clang 17, abridged)

    // Example 2: before
    before::Rectangle rectangle;
    before::Square square;
    int rectangleArea = before::stretch(rectangle);
    int squareArea = before::stretch(square);
    std::cout << "before: stretch(Rectangle) = " << rectangleArea << ", stretch(Square) = " << squareArea << "\n";
    check(rectangleArea == 20 && squareArea == 16, "Square breaks the client's assumption");

    // Example 2: after
    check(after::Rectangle(5, 4).area() == 20, "after: rectangle");
    check(after::Square(4).area() == 16, "after: square");

    // C++ ONLY: store the flock BY VALUE and each Penguin is sliced into a plain Bird.
    std::vector<before::Bird> byValue;
    byValue.push_back(before::Penguin());
    check(byValue[0].fly() == "flies", "slicing: the Penguin was cut down to a Bird");

    std::cout << "03_lsp: all checks passed\n";
}
