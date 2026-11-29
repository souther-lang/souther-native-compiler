package souther.nativecode;

import souther.bindings.NotBindable;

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
        super(generator + " failed, and wrote nothing: " + whole(itsOwn(cause)), cause);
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
     * What {@code thrown} was and everything that caused it, as one line. The first of them alone
     * is often the one that says least: {@link java.util.ServiceLoader} wraps what a constructor
     * threw, a class that does not link names the class it missed and not why, and a static
     * initializer's failure has no message of its own.
     */
    static String whole(Throwable thrown) {
        StringBuilder said = new StringBuilder(thrown.toString());
        for (Throwable cause = thrown.getCause(); cause != null; cause = cause.getCause()) {
            said.append(": ").append(cause);
        }
        return said.toString();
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
        } catch (NotBindable refused) {
            throw refused;
        } catch (VirtualMachineError fatal) {
            // What ends the process and not the generator: the JVM out of memory or stack.
            throw fatal;
        } catch (Throwable thrown) {
            // A refusal from the generator's constructor arrives wrapped, and is the same refusal.
            if (itsOwn(thrown) instanceof NotBindable refused) {
                throw refused;
            }
            // Everything else is the generator's, an Error among it: the command says so in one line,
            // and lets go of what it held, rather than end with a trace of someone else's code.
            throw new GeneratorFailed(generator, thrown);
        }
    }
}
