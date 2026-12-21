package souther.bindings.testkit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What several tests of a class build over, built once, the first time one of them asks, in a
 * directory of its own: a library a scenario and a test that reads its binding both stand on is
 * one build and not one each.
 */
public final class Shared<T> {

    /** How what is shared is built, in the directory it is handed. */
    @FunctionalInterface
    public interface Making<T> {
        T in(Path into) throws IOException, InterruptedException;
    }

    private final Making<T> making;
    private T made;

    private Shared(Making<T> making) {
        this.making = making;
    }

    /** What {@code making} builds, once. */
    public static <T> Shared<T> of(Making<T> making) {
        return new Shared<>(making);
    }

    /** What was built, built now where nothing has asked before. */
    public synchronized T get() throws IOException, InterruptedException {
        if (made == null) {
            made = making.in(Files.createTempDirectory("souther-shared"));
        }
        return made;
    }
}
