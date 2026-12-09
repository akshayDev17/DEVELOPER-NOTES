package parking;

import java.util.Objects;

/** Tiny assertions; no test framework needed for a module this small. */
final class Check {
    private Check() {}

    static void that(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void equal(Object expected, Object actual, String label) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(label + ": expected <" + expected + "> but was <" + actual + ">");
    }

    static void notSame(Object a, Object b, String label) {
        if (a == b) throw new AssertionError(label + ": same instance returned twice");
    }

    static <T extends Throwable> T throwsA(Class<T> type, Runnable body, String label) {
        try {
            body.run();
        } catch (Throwable thrown) {
            if (type.isInstance(thrown)) return type.cast(thrown);
            throw new AssertionError(label + ": expected " + type.getSimpleName() + " but got " + thrown, thrown);
        }
        throw new AssertionError(label + ": expected " + type.getSimpleName() + " but nothing was thrown");
    }
}
