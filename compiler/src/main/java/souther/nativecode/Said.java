package souther.nativecode;

/**
 * Why something failed, as the command says it: the one place a throwable becomes words.
 *
 * <p>What this project's code throws carries a sentence, written where it was thrown by whoever
 * knew what was being done, and is said as that sentence. What anything else throws does not:
 * the message of a file that is not there is its path and nothing more, of a connection refused
 * it is often nothing at all, and what it was is in the name of its class and in what caused it.
 * So one of those is said as what it is and everything that caused it, and never by its message
 * alone, which is how a command comes to say {@code could not read /x: /x}.
 *
 * <p>Whose a throwable is, is who threw it and not what type it is: an {@link
 * java.io.IOException} made here with a sentence and one the file system made are the same type.
 * So it is read off where it was thrown from, and off its type only where it carries no trace.
 *
 * <p>A test reading the sources holds every message the command's code takes from a throwable to
 * being taken here.
 */
final class Said {

    private static final String OURS = "souther.";

    private Said() {
    }

    /** Why, for {@code thrown}. */
    static String why(Throwable thrown) {
        return (ours(thrown) && thrown.getMessage() != null)
                ? thrown.getMessage()
                : GeneratorFailed.whole(thrown);
    }

    private static boolean ours(Throwable thrown) {
        StackTraceElement[] trace = thrown.getStackTrace();
        return trace.length == 0
                ? thrown.getClass().getName().startsWith(OURS)
                : trace[0].getClassName().startsWith(OURS);
    }
}
