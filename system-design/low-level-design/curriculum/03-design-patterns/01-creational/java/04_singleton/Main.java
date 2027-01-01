/*
 * Singleton: one instance, one global access point. Six ways to write it in Java, then what threads cannot fix.
 *
 * Part 1, threads: 8 threads are released together and all ask for the instance for the first time.
 *   Every constructor sleeps 50 ms (a stand-in for expensive setup) to widen the race window.
 *   Count how many times each variant constructed itself and how many distinct objects the threads saw.
 *     NaiveLazy        check-then-act with no lock          -> several instances
 *     SyncLazy         synchronized getInstance()           -> one, lock taken on every call
 *     DclLazy          double-checked locking + volatile    -> one, lock only while uninitialised
 *     HolderSingleton  Bill Pugh holder class               -> one, relies on the class-initialisation lock
 *     EagerSingleton   static final field                   -> one, same mechanism
 *     EnumSingleton    single-constant enum                 -> one, same mechanism
 *
 * Part 2, what threads are not the problem: serialization and reflection can still create a second instance.
 *   PlainSingleton    broken by both;  ResolvedSingleton fixes serialization;  GuardedSingleton fixes reflection;
 *   EnumSingleton     is safe against both with no extra code.
 *
 * NOT demonstrated: DCL without volatile. The Java memory model permits a thread to see a non-null reference to a
 * half-constructed object, but it is not reproducible on demand, so there is nothing honest to run here.
 *
 * Run:  javac -Xlint:all -d out Main.java && java -cp out Main
 */
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Counts constructions per variant and simulates slow setup. */
final class Constructions {
    private static final ConcurrentHashMap<String, AtomicInteger> COUNTS = new ConcurrentHashMap<>();

    static void record(String variant) {
        COUNTS.computeIfAbsent(variant, k -> new AtomicInteger()).incrementAndGet();
        try { Thread.sleep(50); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static int count(String variant) { return COUNTS.getOrDefault(variant, new AtomicInteger()).get(); }
}

final class NaiveLazy {
    private static NaiveLazy instance;
    private NaiveLazy() { Constructions.record("naive"); }
    static NaiveLazy getInstance() {
        if (instance == null) instance = new NaiveLazy();          // two threads can both see null
        return instance;
    }
}

final class SyncLazy {
    private static SyncLazy instance;
    private SyncLazy() { Constructions.record("sync"); }
    static synchronized SyncLazy getInstance() {                   // correct; every call pays for the lock
        if (instance == null) instance = new SyncLazy();
        return instance;
    }
}

final class DclLazy {
    private static volatile DclLazy instance;                      // volatile is not optional (see header)
    private DclLazy() { Constructions.record("dcl"); }
    static DclLazy getInstance() {
        DclLazy local = instance;                                  // one volatile read on the fast path
        if (local == null) {
            synchronized (DclLazy.class) {
                local = instance;
                if (local == null) instance = local = new DclLazy();
            }
        }
        return local;
    }
}

final class HolderSingleton {
    private HolderSingleton() { Constructions.record("holder"); }
    private static final class Holder { static final HolderSingleton INSTANCE = new HolderSingleton(); }
    static HolderSingleton getInstance() { return Holder.INSTANCE; }   // Holder loads on first call, under the class-init lock
}

final class EagerSingleton {
    private static final EagerSingleton INSTANCE = new EagerSingleton();
    private EagerSingleton() { Constructions.record("eager"); }
    static EagerSingleton getInstance() { return INSTANCE; }
}

enum EnumSingleton {
    INSTANCE;
    EnumSingleton() { Constructions.record("enum"); }
}

// ---------------------------------------------------------------- Part 2

final class PlainSingleton implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final PlainSingleton INSTANCE = new PlainSingleton();
    private PlainSingleton() {}
    static PlainSingleton getInstance() { return INSTANCE; }
}

final class ResolvedSingleton implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final ResolvedSingleton INSTANCE = new ResolvedSingleton();
    private ResolvedSingleton() {}
    static ResolvedSingleton getInstance() { return INSTANCE; }
    private Object readResolve() { return INSTANCE; }               // deserialization hands back the real one
}

final class GuardedSingleton {
    private static final GuardedSingleton INSTANCE = new GuardedSingleton();
    private GuardedSingleton() {
        if (INSTANCE != null) throw new IllegalStateException("already created");   // reflection arrives after INSTANCE is set
    }
    static GuardedSingleton getInstance() { return INSTANCE; }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Release n threads at once; return how many distinct objects they saw. */
    static int distinctSeen(Supplier<Object> getter, int n) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        Set<Object> seen = ConcurrentHashMap.newKeySet();           // objects use identity equals, so this is identity
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Thread t = new Thread(() -> {
                try { go.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                seen.add(getter.get());
            });
            threads.add(t);
            t.start();
        }
        go.countDown();
        for (Thread t : threads) t.join();
        return seen.size();
    }

    @SuppressWarnings("unchecked")
    static <T> T roundTrip(T object) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) { out.writeObject(object); }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (T) in.readObject();
        }
    }

    static void report(String name, int constructions, int distinct) {
        System.out.printf("%-16s constructed %d, distinct instances seen %d%n", name, constructions, distinct);
    }

    public static void main(String[] args) throws Exception {
        final int threads = 8;

        int naive = distinctSeen(NaiveLazy::getInstance, threads);
        int sync = distinctSeen(SyncLazy::getInstance, threads);
        int dcl = distinctSeen(DclLazy::getInstance, threads);
        int holder = distinctSeen(HolderSingleton::getInstance, threads);
        int eager = distinctSeen(EagerSingleton::getInstance, threads);
        int en = distinctSeen(() -> EnumSingleton.INSTANCE, threads);

        report("NaiveLazy", Constructions.count("naive"), naive);
        report("SyncLazy", Constructions.count("sync"), sync);
        report("DclLazy", Constructions.count("dcl"), dcl);
        report("HolderSingleton", Constructions.count("holder"), holder);
        report("EagerSingleton", Constructions.count("eager"), eager);
        report("EnumSingleton", Constructions.count("enum"), en);

        check(Constructions.count("naive") > 1 && naive > 1, "naive lazy should race");
        check(Constructions.count("sync") == 1 && sync == 1, "sync lazy");
        check(Constructions.count("dcl") == 1 && dcl == 1, "dcl with volatile");
        check(Constructions.count("holder") == 1 && holder == 1, "holder");
        check(Constructions.count("eager") == 1 && eager == 1, "eager");
        check(Constructions.count("enum") == 1 && en == 1, "enum");

        // Part 2: serialization
        check(roundTrip(PlainSingleton.getInstance()) != PlainSingleton.getInstance(), "plain: deserialization makes a second instance");
        check(roundTrip(ResolvedSingleton.getInstance()) == ResolvedSingleton.getInstance(), "readResolve restores the singleton");
        check(roundTrip(EnumSingleton.INSTANCE) == EnumSingleton.INSTANCE, "enum survives serialization with no extra code");
        System.out.println("serialization: plain breaks, readResolve fixes it, enum is safe for free");

        // Part 2: reflection
        Constructor<PlainSingleton> ctor = PlainSingleton.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        check(ctor.newInstance() != PlainSingleton.getInstance(), "plain: reflection makes a second instance");
        Constructor<GuardedSingleton> guarded = GuardedSingleton.class.getDeclaredConstructor();
        guarded.setAccessible(true);
        try {
            guarded.newInstance();
            throw new AssertionError("the guard must refuse a second instance");
        } catch (InvocationTargetException expected) {
            check(expected.getCause() instanceof IllegalStateException, "guard: the constructor refused");
        }
        Constructor<?> enumCtor = EnumSingleton.class.getDeclaredConstructors()[0];
        enumCtor.setAccessible(true);
        try {
            enumCtor.newInstance("INSTANCE", 0);
            throw new AssertionError("enum must refuse reflective construction");
        } catch (IllegalArgumentException expected) {
            System.out.println("reflection: plain breaks; guard refuses; enum refuses (" + expected.getMessage() + ")");
        }

        System.out.println("04_singleton: all checks passed");
    }
}
