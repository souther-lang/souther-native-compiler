package souther.nativecode;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * What is made of a key, made once however many ask for it at the same time, and kept after for
 * as long as this says.
 *
 * <p>Two things, and two maps. What is being made is held until it is made or fails, however many
 * keys come and go meanwhile, so that one asked for while it is being made is waited for and not
 * made a second time. What was made is kept apart, under its own rule: every one, or the last few.
 * A cache whose one map did both let the rule for keeping drop what was still being made, and the
 * next to ask made it again.
 *
 * <p>What failed is kept nowhere: the next to ask makes it again, and is told again why it fails.
 *
 * @param <K> what a value is made of, equal where two are made alike
 * @param <V> what is made
 */
final class Kept<K, V> {

    /** How a value is made of its key. */
    @FunctionalInterface
    interface Making<K, V> {
        V make(K key) throws Exception;
    }

    private final Map<K, FutureTask<V>> making = new HashMap<>();
    private final Map<K, V> made;

    private Kept(Map<K, V> made) {
        this.made = made;
    }

    /** Every value made, for as long as the JVM runs. */
    static <K, V> Kept<K, V> every() {
        return new Kept<>(new HashMap<>());
    }

    /** The last {@code few} values asked for, and none older. */
    static <K, V> Kept<K, V> lastFew(int few) {
        return new Kept<>(new LinkedHashMap<>(few, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > few;
            }
        });
    }

    /**
     * The value of {@code key}: the one kept, the one being made, waited for, or one made now by
     * {@code making}, on the asking thread. What making it threw is thrown, as it was thrown.
     *
     * <p>What was made is put among what is kept by the making itself, as it ends, and by nothing
     * else: a task runs once, so a value is put there once, and never after a later making of the
     * same key has begun. One waiting for it only reads what it made.
     */
    V of(K key, Making<K, V> making) throws Exception {
        FutureTask<V> task;
        synchronized (this) {
            V kept = made.get(key);
            if (kept != null) {
                return kept;
            }
            task = this.making.computeIfAbsent(key, it -> new FutureTask<>(() -> made(it, making)));
        }
        task.run();
        try {
            return task.get();
        } catch (ExecutionException failed) {
            switch (failed.getCause()) {
                case Exception it -> throw it;
                case Error it -> throw it;
                default -> throw failed;
            }
        }
    }

    /** {@code key} made, and then kept and no longer being made, or failed and kept nowhere. */
    private V made(K key, Making<K, V> making) throws Exception {
        V value;
        try {
            value = making.make(key);
        } catch (Exception | Error failed) {
            synchronized (this) {
                this.making.remove(key);
            }
            throw failed;
        }
        synchronized (this) {
            made.put(key, value);
            this.making.remove(key);
        }
        return value;
    }
}
