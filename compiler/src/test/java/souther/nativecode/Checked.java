package souther.nativecode;

import souther.compiler.meta.ModulePath;
import souther.compiler.program.CheckedProgram;

import java.util.List;

/**
 * A program checked once however many questions a test asks of it.
 *
 * <p>Checking one runs every row it states on the JVM, which costs more than anything a question
 * then asks of it; a test asking several questions of one program checked it again for each, in
 * helpers written one per test class. So every test checks a program through here, and a program
 * written alike is checked once however many ask for it at the same time, and not again while it
 * is among the last few asked for ({@link Kept}). The last few, and not every one the tests write:
 * questions about one program are asked together, and a fixture holds its own program for as long
 * as its plan runs.
 *
 * <p>A program that does not check throws each time it is asked for, as it does from
 * {@link CheckedProgram#of}, and is kept nowhere.
 */
public final class Checked {

    private static final Kept<List<String>, CheckedProgram> CHECKED = Kept.lastFew(16);

    private Checked() {}

    /** These sources, declared to be checked before the tests start ({@link Fixture}). */
    public static Fixture<CheckedProgram> fixture(String... sources) {
        List<String> checked = List.of(sources);
        return Fixture.of(() -> of(checked));
    }

    /** These sources checked, as {@link CheckedProgram#of} checks them. */
    public static CheckedProgram of(List<String> sources) {
        Fixture.building("a checked program");
        try {
            return CHECKED.of(List.copyOf(sources),
                    it -> Measured.quietly("check", () -> CheckedProgram.of(it)));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * These sources checked against the builds `path` holds. Not kept: what a program checks to
     * depends on those builds as well, and a path is not a value two tests write alike.
     */
    public static CheckedProgram of(List<String> sources, ModulePath path) {
        Fixture.building("a checked program");
        return Measured.quietly("check", () -> CheckedProgram.of(sources, path));
    }
}
