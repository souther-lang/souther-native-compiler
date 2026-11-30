package souther.nativecode;

import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * A program checked once however many questions a test asks of it.
 *
 * <p>Checking one runs every row it states on the JVM, which costs more than anything a question
 * then asks of it; a test asking several questions of one program checked it again for each, in
 * helpers written one per test class. So every test checks a program through here, and a program
 * written alike is checked once while it is still being asked about, and once however many ask
 * for it at the same time. What is kept is the last few
 * programs, and not every one the tests write: questions about one program are asked together.
 *
 * <p>A program that does not check throws each time it is asked for, as it does from
 * {@link CheckedProgram#of}, and is kept nowhere.
 */
public final class Checked {

    private static final int KEPT = 16;

    /**
     * Each program being checked or checked, by its sources: one asked for while it is being
     * checked waits for that check instead of starting a second, as the fixtures of a plan, built
     * at once, would otherwise do for every program two of them declare.
     */
    private static final Map<List<String>, FutureTask<CheckedProgram>> CHECKED =
            new LinkedHashMap<>(KEPT, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<List<String>, FutureTask<CheckedProgram>> eldest) {
                    return size() > KEPT;
                }
            };

    private Checked() {}

    /** These sources, declared to be checked before the tests start ({@link Fixture}). */
    public static Fixture<CheckedProgram> fixture(String... sources) {
        List<String> checked = List.of(sources);
        return Fixture.of(() -> of(checked));
    }

    /** These sources checked, as {@link CheckedProgram#of} checks them. */
    public static CheckedProgram of(List<String> sources) {
        Fixture.notInATest("a checked program");
        List<String> key = List.copyOf(sources);
        FutureTask<CheckedProgram> task;
        synchronized (CHECKED) {
            task = CHECKED.computeIfAbsent(key,
                    it -> new FutureTask<>(() -> Measured.quietly("check",
                            () -> CheckedProgram.of(it))));
        }
        task.run();
        try {
            return task.get();
        } catch (ExecutionException e) {
            // A program that does not check is kept nowhere, and throws each time it is asked for.
            synchronized (CHECKED) {
                CHECKED.remove(key, task);
            }
            switch (e.getCause()) {
                case RuntimeException it -> throw it;
                case Error it -> throw it;
                default -> throw new IllegalStateException(e.getCause());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * These sources checked against the builds `path` holds. Not kept: what a program checks to
     * depends on those builds as well, and a path is not a value two tests write alike.
     */
    public static CheckedProgram of(List<String> sources, ModulePath path) {
        Fixture.notInATest("a checked program");
        return Measured.quietly("check", () -> CheckedProgram.of(sources, path));
    }
}
