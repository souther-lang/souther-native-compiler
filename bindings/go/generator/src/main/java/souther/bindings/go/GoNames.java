package souther.bindings.go;

import souther.bindings.Claimed;
import souther.bindings.NotBindable;
import souther.bindings.Output;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a Souther name is called in Go, and every name Go will not take refused.
 *
 * <p>A name is written as the model spells it, apart from the first letter: Go exports what starts
 * with a capital, so a type, a behavior and a field's reader are written with theirs made one, and
 * a name whose first letter has no capital (a digit, an underscore, a letter of a script without
 * case) is one Go cannot export and is refused. What a binding calls by a name a user did not
 * choose is refused the same way as one a user chose, and a name is never made up: two names that
 * come to one are refused with both of them named, and a parameter that is a keyword or a name the
 * generated code uses is written with an underscore after it.
 */
final class GoNames {

    private GoNames() {
    }

    /** Every keyword of Go, as the tests hold it to {@code go/token}. */
    private static final Set<String> KEYWORDS = Set.of("break", "case", "chan", "const",
            "continue", "default", "defer", "else", "fallthrough", "for", "func", "go", "goto", "if",
            "import", "interface", "map", "package", "range", "return", "select", "struct",
            "switch", "type", "var");

    /**
     * The identifiers Go declares before any package does (its universe block, which the language
     * fixes): a generated body writes some of them (a type, {@code nil}, {@code len}, {@code make}),
     * so a name of the model's that was one would shadow it there.
     */
    private static final Set<String> UNIVERSE = Set.of("any", "bool", "byte", "comparable", "complex64",
            "complex128", "error", "float32", "float64", "int", "int8", "int16", "int32", "int64",
            "rune", "string", "uint", "uint8", "uint16", "uint32", "uint64", "uintptr", "true",
            "false", "iota", "nil", "append", "cap", "clear", "close", "complex", "copy", "delete",
            "imag", "len", "make", "max", "min", "new", "panic", "print", "println", "real",
            "recover");

    /** The keywords, for a test holding them to what Go says. */
    static Set<String> keywords() {
        return KEYWORDS;
    }

    /** The universe block's names, for the same test. */
    static Set<String> universe() {
        return UNIVERSE;
    }

    /** What a generated signature calls the run and the receiver of a method, which a caller reads. */
    static final String RUN = "r";
    static final Set<String> SIGNATURE = Set.of(RUN, "v", "b", "f");

    /** What a generated file calls what it imports, apart from the packages of the binding. */
    static final Set<String> ALIASES = Set.of("souther", "lib", "raoh", "unsafe", "C");

    /**
     * What a generated file calls each package of the binding it imports: this and a number. It is
     * the one place that says so, and {@link Body.Imports} makes the names from it.
     */
    static final String MODULE_ALIAS = "m";

    /**
     * Whether {@code name} means something already where a generated function is written: a word of
     * Go, an identifier Go declares, what a signature calls the run and a receiver, or what a file
     * calls an import. Each is a closed set defined once; nothing else is reserved, since what the
     * generator writes beyond them is claimed by {@link Names} around the model's names.
     */
    static boolean reserved(String name) {
        return KEYWORDS.contains(name) || UNIVERSE.contains(name) || SIGNATURE.contains(name)
                || ALIASES.contains(name) || isModuleAlias(name);
    }

    /** Whether {@code name} is what a generated file calls a package of the binding. */
    static boolean isModuleAlias(String name) {
        return name.matches(MODULE_ALIAS + "[0-9]+");
    }

    /** The directories Go reads as more than a package. */
    private static final Set<String> DIRECTORIES = Set.of("internal", "vendor", "testdata");

    /** A path under {@code gopkg.in} and its version, which Go asks of every such path. */
    private static final Pattern GOPKG_VERSION =
            Pattern.compile("(.*)\\.v(0|[1-9][0-9]*)(-unstable)?");

    /** A path ending in {@code /v} and what Go reads as a major version after it. */
    private static final Pattern MAJOR_VERSION = Pattern.compile("(.*)/v([0-9.]+)");

    /** Whether Go takes {@code letter} in a part of the import path of a module. */
    private static boolean inAPath(int letter) {
        return letter < 0x80 && (Character.isLetterOrDigit(letter) || "-._~".indexOf(letter) >= 0);
    }

    /**
     * Whether Go takes {@code part} as one part of the import path of a module, as its own check of
     * a path does: letters and digits of ASCII and {@code -._~}, not starting with a dot, and a
     * name a directory may be called on every disk ({@link Output#takesAsAName}): not ending in a
     * dot, no device's name before its first dot, and no short name such as {@code x~1}.
     */
    static boolean isPathPart(String part) {
        return !part.startsWith(".") && part.codePoints().allMatch(GoNames::inAPath)
                && Output.takesAsAName(part);
    }

    /**
     * Whether Go refuses {@code name} as the name a package clause gives a package another one
     * imports: what is no identifier, the blank one, a word of Go, {@code main}, which is a
     * program and is not imported, and {@code init}, which a file declares only as a function.
     */
    private static boolean namesNoImportedPackage(String name) {
        return !isIdentifier(name) || name.equals("_") || KEYWORDS.contains(name)
                || name.equals("main") || name.equals("init");
    }

    /**
     * Whether Go takes {@code name}, a name of the model's, for no package's name, reads a
     * directory of that name as more than a package, or takes it for no part of the path a host
     * imports the package by.
     */
    private static boolean namesNoPackage(String name) {
        return namesNoImportedPackage(name) || DIRECTORIES.contains(name) || !isPathPart(name);
    }

    /**
     * The directory of the package written for {@code name} of the model's, which is a part of the
     * path a host imports it by: the name, or the name and a hyphen where Go would not take the
     * name. No name of a model has a hyphen, so the directory is no other name's, and it depends on
     * the name alone. Every letter of a name the binding writes is one an import path has
     * ({@link #isIdentifier}), so the hyphen is all a name ever needs.
     */
    static String directory(String name) {
        return namesNoPackage(name) ? name + "-" : name;
    }

    /** What the package in {@code directory}, one {@link #directory} wrote, calls itself. */
    static String packageIn(String directory) {
        return directory.endsWith("-") ? directory.substring(0, directory.length() - 1) + "_"
                : directory;
    }

    /** What Go calls {@code name}, as a package member: the first letter a capital. */
    static String exported(String name, String what) {
        if (!isIdentifier(name)) {
            throw new NotBindable(what + " is named `" + name + "`, which Go takes for no name");
        }
        char first = name.charAt(0);
        if (!Character.isLetter(first) || first > 0x7f) {
            throw new NotBindable(what + " is named `" + name + "`, which Go cannot export: what"
                    + " starts with anything but a letter of the alphabet has no capital to start"
                    + " with");
        }
        return Character.toUpperCase(first) + name.substring(1);
    }

    /**
     * The methods Go's own packages call on any value that has them, each with the signature
     * {@code () string}: {@code String} ({@code fmt.Stringer}), {@code Error} (which makes a value
     * an {@code error}) and {@code GoString} ({@code fmt.GoStringer}). A method of one of these
     * names and that signature makes the type implement the interface, which changes what printing
     * a value says, and what a type switch on {@code error} takes. The same name with another
     * signature implements nothing.
     */
    private static final Set<String> CALLED_BY_GO = Set.of("String", "Error", "GoString");

    /**
     * Whether a method {@code exported}, taking nothing and answering Go's own {@code string} where
     * {@code answersString} says so, is one Go's own packages would call ({@link #CALLED_BY_GO}).
     * Whether it answers {@code string} is a question of the type's identity: a defined type whose
     * underlying type is {@code string} is another type, and implements none of them.
     */
    static boolean calledByGo(String exported, boolean answersString) {
        return answersString && CALLED_BY_GO.contains(exported);
    }

    /**
     * The names of the methods reading a type's fields, one for each of {@code fields} in order,
     * each claimed in {@code methods}. A field's reader is its name exported ({@link #exported}),
     * except where Go's own packages would call it ({@link #calledByGo}): there it is the name with
     * the fewest underscores after it that no reader has, as protoc-gen-go writes such a field.
     * Every reader keeping its name takes it first, so which name a reader is given does not
     * depend on the order the fields are declared in: beside a field {@code string_}, a field
     * {@code string} of type {@code String} is read by {@code String__}.
     *
     * @param answersString for each field, whether its reader answers Go's own {@code string}
     */
    static List<String> readers(List<String> fields, List<Boolean> answersString,
                                Function<String, String> what, Claimed methods) {
        List<String> exported = fields.stream().map(it -> exported(it, what.apply(it))).toList();
        List<Boolean> renamed = new ArrayList<>();
        for (int at = 0; at < fields.size(); at++) {
            renamed.add(calledByGo(exported.get(at), answersString.get(at)));
        }
        return assigned(exported, renamed, at -> what.apply(fields.get(at)), methods);
    }

    /**
     * What Go calls the parameters named {@code names}, in order, each claimed in
     * {@code claimed}: as each is, or, where the name means something already
     * ({@link #reserved}), the name with the fewest underscores after it that no parameter has.
     * Every parameter keeping its name takes it first, so a parameter {@code string} beside one
     * called {@code string_} is {@code string__}, whichever comes first.
     */
    static List<String> locals(List<String> names, Function<String, String> what,
                               Claimed claimed) {
        for (String name : names) {
            if (!isIdentifier(name) || name.equals("_")) {
                throw new NotBindable(what.apply(name) + " is named `" + name + "`, which Go takes"
                        + " for no name");
            }
        }
        return assigned(names, names.stream().map(GoNames::reserved).toList(),
                at -> what.apply(names.get(at)), claimed);
    }

    /**
     * {@code names} claimed in {@code claimed}: each not {@code renamed} as it is, first, and then
     * each renamed one as the name with the fewest underscores after it that is not taken, in
     * order. Since what is kept is taken before anything is renamed, the name a renamed one gets
     * depends on what else is there and not on where it stands.
     */
    private static List<String> assigned(List<String> names, List<Boolean> renamed,
                                         IntFunction<String> what, Claimed claimed) {
        String[] named = new String[names.size()];
        for (int at = 0; at < names.size(); at++) {
            if (!renamed.get(at)) {
                named[at] = claimed.claim(names.get(at), what.apply(at));
            }
        }
        for (int at = 0; at < names.size(); at++) {
            if (renamed.get(at)) {
                String name = names.get(at) + "_";
                while (claimed.has(name)) {
                    name += "_";
                }
                named[at] = claimed.claim(name, what.apply(at));
            }
        }
        return List.of(named);
    }

    /**
     * What Go calls a parameter named {@code name}: as it is, or with an underscore after it where
     * the name means something already ({@link #reserved}). A caller reads what a function takes by
     * the types and never by these names.
     */
    static String local(String name, String what) {
        if (!isIdentifier(name) || name.equals("_")) {
            throw new NotBindable(what + " is named `" + name + "`, which Go takes for no name");
        }
        return reserved(name) ? name + "_" : name;
    }

    /**
     * The directories a module is written in, one for each of its dotted parts: the part, or what
     * {@link #directory} writes where Go would not take it for a package's name.
     */
    static List<String> modulePath(String module) {
        return Arrays.stream(module.split("\\.", -1)).map(part -> {
            if (!isIdentifier(part) || part.startsWith("_") || part.equals("_")
                    || part.charAt(0) > 0x7f) {
                throw new NotBindable("module `" + module + "` has a part `" + part + "`, which"
                        + " Go takes for no package's name");
            }
            return directory(part);
        }).toList();
    }

    /**
     * {@code path} as the import path of the package a binding is written as, which is the name its
     * host depends on it by.
     */
    static String importPath(String path) {
        if (!takesAsAModulePath(path)) {
            throw new NotBindable("a package another module depends on is named by a module's path"
                    + " as Go takes one: parts between `/` of ASCII letters, digits and `._~-`, the"
                    + " first of small letters, digits, `.` and `-` with a `.` in it, each one a"
                    + " directory may be called on every disk (no device's name, no short name such"
                    + " as `x~1`), and a major version only from `/v2` on; and not `" + path + "`");
        }
        packageName(path);
        return path;
    }

    /**
     * Whether Go takes {@code path} as a module's path, as {@code module.CheckPath} does: each part
     * one Go takes ({@link #isPathPart}); the first of small ASCII letters, digits, {@code .} and
     * {@code -}, with a dot in it and no {@code -} first; and a major version Go takes
     * ({@link #unversioned}). The tests hold this to what {@code CheckPath} answers.
     */
    static boolean takesAsAModulePath(String path) {
        String first = path.split("/", -1)[0];
        return Arrays.stream(path.split("/", -1)).allMatch(GoNames::isPathPart)
                && first.contains(".") && !first.startsWith("-")
                && first.chars().allMatch(it -> it == '-' || it == '.' || it >= '0' && it <= '9'
                        || it >= 'a' && it <= 'z')
                && unversioned(path) != null;
    }

    /**
     * {@code path} without its major version, or {@code null} where it ends in one Go takes for
     * none: {@code /v} and a number from 2 on with no leading zero, or under {@code gopkg.in} a
     * {@code .v} and a number, which may be 0, and {@code -unstable} after it. A path ending in no
     * version is itself.
     */
    private static String unversioned(String path) {
        if (path.startsWith("gopkg.in/")) {
            Matcher gopkg = GOPKG_VERSION.matcher(path);
            return gopkg.matches() ? gopkg.group(1) : null;
        }
        Matcher major = MAJOR_VERSION.matcher(path);
        if (!major.matches()) {
            return path;
        }
        return major.group(2).matches("[1-9][0-9]*") && !major.group(2).equals("1")
                ? major.group(1) : null;
    }

    /**
     * What a package written under {@code importPath} is called: the last part of the path once
     * its major version is taken off, each letter Go takes in no name an underscore.
     */
    static String packageName(String importPath) {
        String unversioned = Objects.requireNonNullElse(unversioned(importPath), importPath);
        String name = unversioned.substring(unversioned.lastIndexOf('/') + 1)
                .replaceAll("[^A-Za-z0-9_]", "_");
        if (namesNoImportedPackage(name)) {
            throw new NotBindable("the package `" + importPath + "` is named `" + name
                    + "`, which Go cannot name a package");
        }
        return name;
    }

    private static boolean isIdentifier(String name) {
        if (name.isEmpty()) {
            return false;
        }
        char first = name.charAt(0);
        if (!(first == '_' || Character.isLetter(first)) || first > 0x7f) {
            return false;
        }
        for (int at = 1; at < name.length(); at++) {
            char it = name.charAt(at);
            if (!(it == '_' || it < 0x80 && Character.isLetterOrDigit(it))) {
                return false;
            }
        }
        return true;
    }

    /**
     * What a function the library calls back is exported from Go as, which is a name of the whole
     * program: the C symbol of an {@code //export} is global in the binary, so two bindings in one
     * program, or two modules of one, must never share one however their names are spelled.
     *
     * <p>It is made of what says which one it is, each part encoded so that the whole is read back
     * as the same parts and no other ({@link #encoded}), which a replacement of what Go does not take
     * in a name is not: {@code a-b} and {@code a_b} would come to one.
     *
     * @param kind       {@code i} for a behavior a host implements and {@code f} for a function type
     * @param importPath the import path of the binding, which no two bindings in a program share
     * @param module     the module of the model the callback is of
     * @param name       the behavior or the function type in that module
     */
    static String hostSymbol(char kind, String importPath, String module, String name) {
        return "souther_host_z" + kind + "_z" + encoded(importPath) + "_z" + encoded(module) + "_z"
                + encoded(name);
    }

    /**
     * {@code text} as letters and digits and {@code _}, and as nothing else: a letter or a digit is
     * itself, {@code _} is {@code __}, and any other byte of its UTF-8 is {@code _u} and two
     * hexadecimal digits and {@code _}. Inside a name an {@code _} is then followed only by
     * {@code _} or {@code u}, so {@code _z} is a separator no name holds, and two texts have one
     * spelling only if they are one text.
     */
    static String encoded(String text) {
        StringBuilder out = new StringBuilder();
        for (byte each : text.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            char it = (char) (each & 0xff);
            if (it < 0x80 && Character.isLetterOrDigit(it)) {
                out.append(it);
            } else if (it == '_') {
                out.append("__");
            } else {
                out.append("_u").append(String.format("%02x", each & 0xff)).append('_');
            }
        }
        return out.toString();
    }

    /**
     * {@code text} as a Go string literal that reads back as the same text: a quote and a backslash
     * escaped, and each code point that is not a graphic character (a control, a format character, a
     * separator other than a space, one with no assignment) written as its escape, so that what the
     * literal holds is what a reader sees of it.
     *
     * @throws NotBindable where the text holds half of a surrogate pair, which is no text a Go string
     *                     holds as UTF-8
     */
    static String quoted(String text) {
        StringBuilder out = new StringBuilder("\"");
        text.codePoints().forEach(it -> {
            if (Character.getType(it) == Character.SURROGATE) {
                throw new NotBindable("text holds half of a surrogate pair, which Go has no string of: "
                        + text);
            } else if (it == '"' || it == '\\') {
                out.append('\\').appendCodePoint(it);
            } else if (it == ' ' || graphic(it)) {
                out.appendCodePoint(it);
            } else if (it <= 0xffff) {
                out.append(String.format("\\u%04x", it));
            } else {
                out.append(String.format("\\U%08x", it));
            }
        });
        return out.append('"').toString();
    }

    private static boolean graphic(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE,
                 Character.UNASSIGNED, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR,
                 Character.PARAGRAPH_SEPARATOR -> false;
            default -> true;
        };
    }
}
