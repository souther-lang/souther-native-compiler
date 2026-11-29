package souther.nativecode;

import souther.bindings.NotBindable;
import souther.compiler.command.Why;

import java.io.IOException;
import java.util.ServiceConfigurationError;

/**
 * A generator's own failure: anything its code threw that is not a refusal ({@link NotBindable}),
 * told apart from the command's own by where it was thrown and not by its type, and not by a list of
 * types either: what a generator throws is anything, an {@link Error} of its own among it, and only
 * what ends the process ({@link VirtualMachineError}) is not said as the generator's. An
 * {@link IOException} from a generator and one from the command's own file system work are the same
 * type and two different parties' failures, so every call into a generator's code goes through
 * {@link #asking}, and nothing else is read as the generator's.
 */
final class GeneratorFailed extends Exception {

    GeneratorFailed(String generator, Throwable cause) {
        super(generator + " failed, and wrote nothing: " + Why.whole(itsOwn(cause)), cause);
    }

    /**
     * What the generator's code threw: a generator that could not be made is said by what its
     * constructor threw, which {@link java.util.ServiceLoader} wraps in a failure of its own that
     * says nothing more.
     */
    private static Throwable itsOwn(Throwable cause) {
        return cause instanceof ServiceConfigurationError && cause.getCause() != null
                ? cause.getCause() : cause;
    }

    /**
     * Throws what {@code thrown} is where it ends the process and not the generator: the JVM out
     * of memory or stack, as it was thrown or as {@link java.util.ServiceLoader} wrapped it. Asked
     * wherever something a generator's jar threw is about to be said as the jar's, so that none
     * of those places says the JVM's own end as a jar's fault and carries on.
     */
    static void unlessItEndsTheProcess(Throwable thrown) {
        if (itsOwn(thrown) instanceof VirtualMachineError fatal) {
            throw fatal;
        }
    }

    /** Work that calls into a generator's code. */
    @FunctionalInterface
    interface Work<T> {
        T run() throws IOException;
    }

    /**
     * What {@code work}, a call into the code of {@code generator} (as the command names it),
     * answers; a refusal as it was thrown, and anything else it threw, constructing it among them,
     * as that generator's failure.
     */
    static <T> T asking(String generator, Work<T> work) throws GeneratorFailed {
        try {
            return work.run();
        } catch (Throwable thrown) {
            // What its constructor threw arrives wrapped, and is the same thing as when its other
            // code throws it: a refusal is that refusal, and the JVM's end is the JVM's.
            if (itsOwn(thrown) instanceof NotBindable refused) {
                throw refused;
            }
            unlessItEndsTheProcess(thrown);
            // Everything else is the generator's, an Error among it: the command says so in one line,
            // and lets go of what it held, rather than end with a trace of someone else's code.
            throw new GeneratorFailed(generator, thrown);
        }
    }
}
