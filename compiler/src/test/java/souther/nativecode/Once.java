package souther.nativecode;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * What a test class makes once for each key and hands every case that asks, a library of a source
 * among it: a fixture of the class, held as long as the class holds it, and not a cache any code
 * outside the class reaches. Each key is made apart from the others, so cases asking for two keys
 * at once wait on neither, and two asking for one wait on the one making it. What making threw is
 * thrown again, as it was thrown, to every case asking for that key.
 *
 * @param <K> what a value is made from
 * @param <V> what is made
 */
public final class Once<K, V> {

    private final Map<K, FutureTask<V>> made = new ConcurrentHashMap<>();

    /** The value of {@code key}, made by {@code making} the first time any case asks for it. */
    public V of(K key, Callable<V> making) throws Exception {
        FutureTask<V> task = made.computeIfAbsent(key, it -> new FutureTask<>(making));
        task.run();
        try {
            return task.get();
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception thrown ? thrown : e;
        }
    }
}
