/*
 * Spotting the patterns in the JDK. Each claim in the README's "in the wild" notes is checked here.
 * Nothing needs a network: HttpRequest is only built, never sent.
 *
 *   Singleton        Runtime.getRuntime()
 *   Factory Method   Iterable.iterator(): each collection decides which Iterator class to create
 *   Builder          HttpRequest.newBuilder() (the fluent kind, not the GoF Director kind)
 *   Prototype        ArrayList.clone(): a shallow copy
 *   Abstract Factory not shown: java.sql.Connection creates Statement, PreparedStatement and CallableStatement
 *                    that must match its driver, but running that needs a JDBC driver, which this folder does not have.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
        // Singleton
        check(Runtime.getRuntime() == Runtime.getRuntime(), "Runtime is a singleton");

        // Factory Method: the same call, different product classes, decided by the subclass
        Iterator<Integer> fromArrayList = new ArrayList<>(List.of(1, 2)).iterator();
        Iterator<Integer> fromImmutableList = List.of(1, 2).iterator();
        System.out.println("ArrayList.iterator()  -> " + fromArrayList.getClass().getName());
        System.out.println("List.of(..).iterator() -> " + fromImmutableList.getClass().getName());
        check(fromArrayList.getClass() != fromImmutableList.getClass(), "iterator() is a factory method");

        // Builder
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost/lots"))
                .header("Accept", "application/json")
                .GET()
                .build();
        check(request.method().equals("GET") && request.headers().firstValue("Accept").orElse("").equals("application/json"), "fluent builder");

        // Prototype: shallow
        List<StringBuilder> original = new ArrayList<>();
        original.add(new StringBuilder("A"));
        List<StringBuilder> copy = (List<StringBuilder>) ((ArrayList<StringBuilder>) original).clone();
        check(copy != original && copy.get(0) == original.get(0), "ArrayList.clone is shallow: new list, shared elements");

        System.out.println("07_jdk_tour: all checks passed");
    }
}
