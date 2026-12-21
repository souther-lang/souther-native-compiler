package souther.nativecode;

import org.junit.jupiter.api.Test;
import souther.bindings.Classes;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The backend is run by the souther command line in that command line's JVM, in the environment
 * the command line hands it, so what it reads of a process it reads there: its streams, its
 * directory, its variables, its properties and its temporary directory. A read of the JVM's own is
 * the command line's process answering for a run that was given another.
 *
 * <p>Two things are read past it, and each says why where it is written: which machine this is,
 * which is where a driver is started and no run's to say, and the process of a caller that is not
 * the command, which {@link NativeCompiler} offers a build of its own and has no environment
 * from. Everything else is found in what the backend was compiled to: a call of {@code System},
 * the process's environment taken whole, or a temporary file or directory made where the JVM's
 * temporary directory is, by a call that names no other ({@link Reaching}).
 */
class TheBackendReadsItsProcessThroughItsEnvironmentAloneTest {

    private static final Reaching.Sought PAST_THE_ENVIRONMENT = (before, owner, name, descriptor) ->
            owner.equals("java/lang/System")
                    || (owner.equals("souther/compiler/command/Environment")
                    && name.equals("ofThisProcess"))
                    || (owner.equals("java/nio/file/Files") && name.startsWith("createTemp")
                    && !descriptor.startsWith("(Ljava/nio/file/Path;"));

    @Test
    void nothingButTheMachineAndALibraryCallersOwnProcessIsReadPastTheEnvironment()
            throws IOException {
        assertThat(Reaching.called(Reaching.classes(Classes.of(NativeCompiler.class)),
                PAST_THE_ENVIRONMENT).keySet()).containsExactlyInAnyOrder(
                "souther/nativecode/NativeBundle.platform",
                "souther/nativecode/NativeCompiler.compile",
                "souther/nativecode/NativeCompiler.library",
                "souther/nativecode/NativeCompiler.surface",
                "souther/nativecode/NativeCompiler.releasedDriver",
                "souther/nativecode/NativeCompiler.driven");
    }
}
