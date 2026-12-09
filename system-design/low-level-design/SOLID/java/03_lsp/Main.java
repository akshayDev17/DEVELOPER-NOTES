/*
 * LSP: code written against a type must keep working when given ANY subtype.
 * The compiler checks signatures (see OOP section 2); LSP is about BEHAVIOUR, which it cannot check.
 *
 * Example 1 (Bird/Penguin): a subtype that cannot do what the base type promises.
 * Example 2 (Rectangle/Square): a subtype that breaks an assumption clients rely on.
 *
 * Run:  javac -d out Main.java && java -cp out Main
 */
import java.util.List;

final class Before {
    static class Bird {
        String fly() { return "flies"; }
    }

    static class Sparrow extends Bird { }

    static class Penguin extends Bird {
        @Override String fly() { throw new UnsupportedOperationException("penguins cannot fly"); }
    }

    /** Written against Bird, as the base type promises. */
    static int migrate(List<Bird> flock) {
        int flew = 0;
        for (Bird b : flock) { b.fly(); flew++; }
        return flew;
    }

    static class Rectangle {
        protected int width, height;

        void setWidth(int w) { width = w; }
        void setHeight(int h) { height = h; }
        int area() { return width * height; }
    }

    /** Mathematically a rectangle; as a MUTABLE type it breaks the "width and height are independent" assumption. */
    static class Square extends Rectangle {
        @Override void setWidth(int w) { width = w; height = w; }
        @Override void setHeight(int h) { width = h; height = h; }
    }

    /** Client assumption: after setting 5 x 4 the area is 20. */
    static int stretch(Rectangle r) {
        r.setWidth(5);
        r.setHeight(4);
        return r.area();
    }
}

final class After {
    /** The hierarchy only promises what every member can do. */
    static abstract class Bird { String eat() { return "eats"; } }

    static abstract class FlyingBird extends Bird { abstract String fly(); }

    static class Sparrow extends FlyingBird { String fly() { return "flies"; } }

    static class Penguin extends Bird { String swim() { return "swims"; } }

    /** Needs flying, so it asks for FlyingBird. Passing a Penguin no longer compiles. */
    static int migrate(List<FlyingBird> flock) {
        int flew = 0;
        for (FlyingBird b : flock) { b.fly(); flew++; }
        return flew;
    }

    /** No shared mutable state to break: each type states exactly what it is. */
    interface Shape { int area(); }

    record Rectangle(int width, int height) implements Shape {
        public int area() { return width * height; }
    }

    record Square(int side) implements Shape {
        public int area() { return side * side; }
    }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // Example 1: before
        try {
            Before.migrate(List.of(new Before.Sparrow(), new Before.Penguin()));
            throw new AssertionError("expected the penguin to break the client");
        } catch (UnsupportedOperationException expected) {
            System.out.println("before: migrate() crashed: " + expected.getMessage());
        }
        // Example 1: after
        check(After.migrate(List.of(new After.Sparrow(), new After.Sparrow())) == 2, "after: only flyers are accepted");
        check(new After.Penguin().swim().equals("swims"), "penguin keeps its own abilities");

        // Example 2: before
        int rectangleArea = Before.stretch(new Before.Rectangle());
        int squareArea = Before.stretch(new Before.Square());
        System.out.println("before: stretch(Rectangle) = " + rectangleArea + ", stretch(Square) = " + squareArea);
        check(rectangleArea == 20 && squareArea == 16, "Square breaks the client's assumption");

        // Example 2: after
        check(new After.Rectangle(5, 4).area() == 20, "after: rectangle");
        check(new After.Square(4).area() == 16, "after: square");

        System.out.println("03_lsp: all checks passed");
    }
}
