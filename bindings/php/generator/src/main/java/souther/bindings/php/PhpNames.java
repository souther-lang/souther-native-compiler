package souther.bindings.php;

import souther.bindings.NotBindable;
import souther.bindings.Output;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What a Souther name is called in PHP, and every name PHP will not take refused.
 *
 * <p>One place for all of it: which names PHP reserves, that PHP compares class and method names
 * without regard to case, and what a generated name may not collide with. A name PHP will not take
 * is refused with the name and the reason rather than turned into another name: a binding whose
 * names were made up would be one its users could not find the model's names in, and a model
 * renaming one thing is easier than a binding learning a rule for spelling it otherwise.
 */
final class PhpNames {

    private PhpNames() {
    }

    /** Words PHP reserves, which no class, interface or namespace may be called. */
    private static final Set<String> RESERVED = Set.of(
            "__halt_compiler", "abstract", "and", "array", "as", "break", "callable", "case",
            "catch", "class", "clone", "const", "continue", "declare", "default", "die", "do",
            "echo", "else", "elseif", "empty", "enddeclare", "endfor", "endforeach", "endif",
            "endswitch", "endwhile", "eval", "exit", "extends", "final", "finally", "fn",
            "for", "foreach", "function", "global", "goto", "if", "implements", "include",
            "include_once", "instanceof", "insteadof", "interface", "isset", "list", "match",
            "namespace", "new", "or", "print", "private", "protected", "public", "readonly",
            "require", "require_once", "return", "static", "switch", "throw", "trait", "try",
            "unset", "use", "var", "while", "xor", "yield",
            // Reserved as the names of classes and nothing else.
            "bool", "false", "float", "int", "iterable", "mixed", "never", "null", "object",
            "parent", "self", "string", "true", "void",
            // Soft-reserved ones, below.
            "enum", "numeric", "resource");

    /**
     * Words PHP's manual reserves for later and PHP accepts as a class's name today. Refused all the
     * same, so that a binding keeps loading on the PHP that starts refusing them.
     */
    private static final Set<String> SOFT_RESERVED = Set.of("enum", "numeric", "resource");

    /**
     * Names PHP takes for no parameter: `$this`, and every superglobal, which a function cannot
     * name a parameter after. As spelt: PHP reads a variable's name with its case.
     */
    private static final Set<String> UNNAMEABLE_PARAMETERS = Set.of("this", "GLOBALS", "_SERVER",
            "_GET", "_POST", "_FILES", "_COOKIE", "_SESSION", "_REQUEST", "_ENV");

    /** The one word PHP reserves that no method may be called either. */
    private static final String HALT = "__halt_compiler";

    /** The words refused as a class's name, for a test holding them to what PHP refuses. */
    static Set<String> reserved() {
        return RESERVED;
    }

    /** The words refused as a class's name that PHP takes today, for the same test. */
    static Set<String> softReserved() {
        return SOFT_RESERVED;
    }

    /** The names refused as a parameter's, for the same test. */
    static Set<String> unnameableParameters() {
        return UNNAMEABLE_PARAMETERS;
    }

    /** Whether PHP takes {@code name} for a class, interface or namespace. */
    static boolean takesAsClass(String name) {
        return isIdentifier(name) && !RESERVED.contains(asciiLower(name));
    }

    /** Whether PHP takes {@code name} for a parameter. */
    static boolean takesAsParameter(String name) {
        return isIdentifier(name) && !UNNAMEABLE_PARAMETERS.contains(name);
    }

    /**
     * Names for the parameters of a function the binding adds to what the model publishes, where
     * the model names none of them itself: each is its {@code wanted} name where PHP takes it and
     * none of the others is spelt the same, and {@code fallback} with its place otherwise.
     *
     * <p>Never refused. What a function the model publishes takes is named by the model, and a name
     * PHP will not take there is refused ({@link #parameterName}), since the model says it. Here the
     * name is this generator's choice, and a choice that failed is made again rather than turned
     * into something the model has to change.
     */
    static List<String> ownParameters(List<String> wanted, String fallback) {
        Map<String, Integer> spelt = new HashMap<>();
        wanted.forEach(name -> spelt.merge(name, 1, Integer::sum));
        List<String> kept = wanted.stream()
                .map(name -> takesAsParameter(name) && spelt.get(name) == 1 ? name : null)
                .toList();
        Set<String> taken = new HashSet<>();
        kept.stream().filter(Objects::nonNull).forEach(taken::add);
        List<String> named = new ArrayList<>();
        for (int at = 0; at < kept.size(); at++) {
            String name = kept.get(at) != null ? kept.get(at) : freeOf(fallback + at, taken);
            taken.add(name);
            named.add(name);
        }
        return named;
    }

    /** Refused where {@code name} is not a name PHP takes for a class, interface or namespace. */
    static String typeName(String name, String what) {
        identifier(name, what);
        if (RESERVED.contains(asciiLower(name))) {
            throw new NotBindable(what + " `" + name + "` is a word PHP reserves,"
                    + " which no class, interface or namespace may be called");
        }
        return name;
    }

    /** Refused where {@code name} is not a name PHP takes for a method or a parameter. */
    static String memberName(String name, String what) {
        identifier(name, what);
        if (asciiLower(name).equals(HALT)) {
            throw new NotBindable(what + " `" + name + "` is a word PHP reserves even"
                    + " for a method");
        }
        return name;
    }

    /** The name of a parameter. PHP takes every identifier but one. */
    static String parameterName(String name, String what) {
        identifier(name, what);
        if (UNNAMEABLE_PARAMETERS.contains(name)) {
            throw new NotBindable(
                    what + " is called `" + name + "`, which PHP takes for no parameter");
        }
        return name;
    }

    /**
     * The namespace a module's declarations stand in: the root the binding was generated under,
     * then each part of the module's name with its first letter made capital. A part may be a word
     * PHP reserves, which PHP takes inside a namespace's name.
     */
    static String moduleNamespace(String root, String module) {
        StringBuilder namespace = new StringBuilder(root);
        for (String part : module.split("\\.", -1)) {
            identifier(part, "module `" + module + "`");
            namespace.append('\\').append(capitalized(part));
        }
        return namespace.toString();
    }

    /**
     * What the class of what is generated for the behavior {@code name} is called: the name with
     * its first letter made capital, which is the same class to PHP, and after a {@code _} where
     * PHP reserves the word or Windows keeps no file of it ({@code nul}), which a class's file
     * and directory are named. No name of a model's begins with {@code _}, so the class is no
     * other behavior's, and what it is called is decided by the behavior's own name.
     */
    static String place(String name) {
        identifier(name, "behavior `" + name + "`");
        String capital = capitalized(name);
        return RESERVED.contains(asciiLower(capital)) || Output.namesNoWindowsFile(capital)
                ? "_" + capital : capital;
    }

    /**
     * {@code name} with its first letter made capital where it is an ASCII one, as PHP would: a
     * letter past ASCII is left as it is, rather than made one Java's rules make it.
     */
    static String capitalized(String name) {
        return name.isEmpty() || name.charAt(0) < 'a' || name.charAt(0) > 'z' ? name
                : (char) (name.charAt(0) - ('a' - 'A')) + name.substring(1);
    }

    /** Refused where {@code root} is not a namespace. */
    static String rootNamespace(String root) {
        if (root.isEmpty()) {
            throw new NotBindable(
                    "a binding is generated under a namespace of its own, and none was named");
        }
        for (String part : root.split("\\\\", -1)) {
            typeName(part, "the namespace `" + root + "`");
        }
        return root;
    }

    /**
     * Names claimed in one place a name is looked up in: a namespace's classes, a class's methods,
     * or a function's parameters. A second claim of a name is refused where it is the same name to
     * whatever looks it up there.
     */
    static final class Claimed {

        /** What makes two names one, where each kind of name is looked up. */
        private enum Sameness {
            /**
             * A class's or a namespace's name, which is a file's or a directory's too: one to PHP
             * where they differ in the case of ASCII letters, and one to a file system that does
             * not tell case apart (macOS's and Windows' by default) where they differ in the case
             * of any letter, or in how an accented letter is composed.
             */
            FILE,
            /** A method's: one to PHP where they differ in the case of ASCII letters, and no other. */
            METHOD,
            /** A parameter's: PHP reads a variable's name as it is spelt. */
            SPELLING
        }

        private final String where;
        private final Sameness sameness;
        private final Map<String, String> held = new HashMap<>();

        private Claimed(String where, Sameness sameness) {
            this.where = where;
            this.sameness = sameness;
        }

        /** The classes of a namespace, or the namespaces under another. */
        static Claimed classes(String where) {
            return new Claimed(where, Sameness.FILE);
        }

        /** The methods of a class. */
        static Claimed methods(String where) {
            return new Claimed(where, Sameness.METHOD);
        }

        /** The parameters of one function. */
        static Claimed parameters(String where) {
            return new Claimed(where, Sameness.SPELLING);
        }

        /** Claims {@code name} for {@code what}, answering the name. */
        String claim(String name, String what) {
            String key = switch (sameness) {
                case FILE -> asAFile(name);
                case METHOD -> asciiLower(name);
                case SPELLING -> name;
            };
            String before = held.putIfAbsent(key, what);
            if (before != null) {
                throw new NotBindable(before + " and " + what + " in " + where
                        + switch (sameness) {
                            case FILE -> " are one name to PHP or to a file system that does not"
                                    + " tell case apart, and each is a file of its own";
                            case METHOD -> " are one name to PHP, which does not tell the case of"
                                    + " ASCII letters apart there";
                            case SPELLING -> " are one name, which PHP takes for one parameter of"
                                    + " a function";
                        });
            }
            return name;
        }
    }

    /**
     * {@code name} with its ASCII capitals made small, and nothing else: how PHP compares the names
     * of classes, functions and methods, and the only case it changes (since 8.2, not by locale).
     */
    static String asciiLower(String name) {
        StringBuilder lowered = new StringBuilder(name.length());
        for (int at = 0; at < name.length(); at++) {
            char held = name.charAt(at);
            lowered.append(held >= 'A' && held <= 'Z' ? (char) (held + ('a' - 'A')) : held);
        }
        return lowered.toString();
    }

    /**
     * {@code name} as a file system that does not tell case apart compares it: every letter's case
     * folded, and composed the one way. The two such systems a binding is most often written to
     * fold more than ASCII, so this does too.
     */
    static String asAFile(String name) {
        return Normalizer.normalize(
                name.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
    }

    /** {@code wanted}, or it with underscores after it until it is none of {@code taken}. */
    static String freeOf(String wanted, Collection<String> taken) {
        String name = wanted;
        while (taken.contains(name)) {
            name = name + "_";
        }
        return name;
    }

    /** What a composition's inputs are called: by their place, since nothing names them. */
    static List<String> positional(int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(at -> "input" + at).toList();
    }

    /**
     * Letters, digits and underscores, not starting with a digit, where a letter is any character
     * past ASCII too: PHP reads a name as bytes and takes every byte above 0x7f as a letter.
     */
    private static void identifier(String name, String what) {
        if (name.isEmpty()) {
            throw new NotBindable(what + " has an empty name");
        }
        if (!isIdentifier(name)) {
            throw new NotBindable(what + " `" + name + "` is not a name PHP takes");
        }
    }

    private static boolean isIdentifier(String name) {
        boolean first = true;
        for (int at = 0; at < name.length(); at++) {
            char held = name.charAt(at);
            boolean letter = held == '_' || held > 0x7f
                    || (held >= 'a' && held <= 'z') || (held >= 'A' && held <= 'Z');
            boolean digit = held >= '0' && held <= '9';
            if (!(letter || (!first && digit))) {
                return false;
            }
            first = false;
        }
        return !first;
    }
}
