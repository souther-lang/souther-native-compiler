package souther.bindings.rust;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the crate's code reads of the library: each function of the symbol table it calls through,
 * and whether it reads the runtime's words. Noted by what writes the expression that reads it, and
 * by nothing else, so what the crate looks up is what its code calls whatever else the code holds:
 * a row named after one of these expressions is a string, and no call.
 *
 * <p>So an expression is made only to be written. What is decided before it is known whether it is
 * written at all, such as a case of a union a member of which then turns out to have no way to a
 * host, keeps how to make the expression and makes it where it is written.
 */
final class Reads {

    /** The type of a pointer to every function asked for, by its field, in the order first asked. */
    private final Map<String, String> asked = new LinkedHashMap<>();

    /** The fields the code calls through. */
    private final Set<String> called = new LinkedHashSet<>();

    private boolean words;

    /**
     * Asks the table for {@code name}, a function of the type {@code type}, which an expression may
     * then call through ({@link #call}); and answers the name.
     *
     * @throws IllegalArgumentException where it was asked for as another type
     */
    String ask(String name, String type) {
        String before = asked.putIfAbsent(name, type);
        if (before != null && !before.equals(type)) {
            throw new IllegalArgumentException("the manifest says " + name + " is both " + before
                    + " and " + type);
        }
        return name;
    }

    /**
     * The expression of the function {@code name} of the table, noted as called.
     *
     * @throws IllegalStateException where nothing asked the table for it
     */
    String call(String name) {
        if (!asked.containsKey(name)) {
            throw new IllegalStateException("the crate calls " + name + ", which nothing asked the"
                    + " table for");
        }
        called.add(name);
        return "library.__symbols." + name;
    }

    /** The expression of the runtime's words, noted as read. */
    String words() {
        words = true;
        return "library.__words";
    }

    /** The type of each function the code calls through, by its field, in the order first asked. */
    Map<String, String> called() {
        Map<String, String> table = new LinkedHashMap<>();
        asked.forEach((name, type) -> {
            if (called.contains(name)) {
                table.put(name, type);
            }
        });
        return table;
    }

    /** Whether the code reads the runtime's words. */
    boolean readsWords() {
        return words;
    }
}
