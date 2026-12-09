package parking.application.port;

import java.util.function.Supplier;

/**
 * The transaction boundary. A use case wraps its whole body in run(...): either every save
 * inside it happens, or (if the body throws) none of them is visible afterwards.
 */
public interface UnitOfWork {
    <T> T run(Supplier<T> work);
}
