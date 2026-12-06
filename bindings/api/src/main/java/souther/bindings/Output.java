package souther.bindings;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The files a binding is, each taken where it is to be written before any is written, so that no
 * two things a generator writes are one file or one directory by the rule names are compared with
 * here.
 *
 * <p>That rule is one this applies wherever it runs, and not what some file system does: two names
 * are one where they are the same letters once case is folded ({@code toUpperCase} and then
 * {@code toLowerCase}, of no locale) and they are composed the one way (NFC). It is what keeps a
 * binding the same on a disk that tells case apart and on one that does not. For the same reason
 * a name is taken only where it is an entry of its own in its directory on every disk, and one
 * Windows keeps a file of as it is spelt ({@link #takesAsAName}), wherever this runs. So what is
 * written is under the directory it is written into, and no two things taken here are one file
 * there. Any other name a tool takes for no file is for the generator that knows its tools to ask.
 *
 * <p>Three questions are asked of every place, at each directory on the way to it and not of the
 * path as a whole. Whether the name is another's there by that rule: two spellings of one such
 * name are refused, whatever disk this is written to. Whose the
 * directory is: one is either shared, with several things written under it and each of them taking
 * its own name there, or it is the directory of one thing the generator writes, and then nothing
 * else is written under it, a module of the model's least of all. And whether the file is written
 * already. A generator says which directories are shared and which are one thing's
 * ({@link #shared}, {@link #owned}); a directory under one thing's is that thing's too and needs
 * no saying.
 *
 * <p>Nothing reaches the disk until {@link #writeTo}, so a binding that is refused leaves no part
 * of itself behind.
 */
public final class Output {

    /** A directory: whose it is, {@code null} for a shared one, and what is in it by its folded name. */
    private static final class Directory {
        private final @Nullable String owner;
        private final Map<String, Entry> entries = new LinkedHashMap<>();

        Directory(@Nullable String owner) {
            this.owner = owner;
        }
    }

    /** What is in a directory under one name: a directory, or a file with what it holds. */
    private record Entry(String name, String what, @Nullable Directory directory,
                         @Nullable Content content) {
    }

    /** What a file holds, written when the binding is. */
    @FunctionalInterface
    public interface Content {
        void writeTo(Path file) throws IOException;
    }

    /**
     * What Windows reads as a device and not a file, in capitals: the superscript digits of ISO
     * 8859-1 among a port's numbers, as Microsoft's "Naming Files, Paths, and Namespaces" lists
     * them.
     */
    private static final Set<String> DEVICES = Set.of("CON", "PRN", "AUX", "NUL", "CONIN$",
            "CONOUT$", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "COM\u00b9", "COM\u00b2", "COM\u00b3", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6",
            "LPT7", "LPT8", "LPT9", "LPT\u00b9", "LPT\u00b2", "LPT\u00b3");

    /** What Windows takes in no name of a file, beside the control characters. */
    private static final String RESERVED = "\"*/:<>?\\|";

    private final Directory root = new Directory(null);

    /**
     * Whether {@code name} is taken for a file or a directory here: one that is an entry of its own
     * in a directory and that Windows keeps a file of as it is spelt. Not taken are the empty name,
     * {@code .} and {@code ..}, which name the directory or the one above it; one Windows may have
     * given another file as its short name, a {@code ~} and digits ending what comes before the
     * first dot ({@code ORDERS~1.PHP}), as Go refuses in an import path; a device's name before
     * the first dot, spaces before the dot taken off, in any case ({@code CON}, {@code nul .php},
     * {@code CONIN$}, a port with its number in superscript); one holding a character Windows reserves; and one ending in a
     * dot or a space. A generator that chooses a name itself asks this to choose another.
     */
    public static boolean takesAsAName(String name) {
        return !name.isEmpty() && !name.equals(".") && !name.equals("..") && !mayBeAShortName(name)
                && !namesNoWindowsFile(name);
    }

    private static boolean mayBeAShortName(String name) {
        int dot = name.indexOf('.');
        String stem = dot < 0 ? name : name.substring(0, dot);
        int tilde = stem.lastIndexOf('~');
        return tilde >= 0 && tilde < stem.length() - 1
                && stem.substring(tilde + 1).chars().allMatch(it -> it >= '0' && it <= '9');
    }

    /**
     * Whether Windows keeps no file or directory of {@code name} as it is spelt: one ending in a
     * dot or a space, which it takes off and so names another, but {@code .} and {@code ..}; one
     * holding a control character, a quotation mark, a slash or a backslash, or one of
     * {@code * : < > ? |}; and one that is a device's name before its first dot, spaces before the
     * dot taken off, in any case ({@code nul .php}).
     *
     * <p>As CPython's {@code ntpath} states it from the same page, which the tests hold
     * {@link #takesAsAName} to: {@code .} and {@code ..} are no names Windows reserves, and are
     * refused there for what they are in a path.
     */
    private static boolean namesNoWindowsFile(String name) {
        if (name.endsWith(".") || name.endsWith(" ")) {
            return !name.equals(".") && !name.equals("..");
        }
        if (name.chars().anyMatch(it -> it < 0x20 || RESERVED.indexOf(it) >= 0)) {
            return true;
        }
        int end = name.indexOf('.') < 0 ? name.length() : name.indexOf('.');
        while (end > 0 && name.charAt(end - 1) == ' ') {
            end--;
        }
        return DEVICES.contains(name.substring(0, end).toUpperCase(Locale.ROOT));
    }

    /**
     * Takes each directory of {@code path}, one under the other, as one several things are written
     * under.
     *
     * @param what what is written there, as a refusal says it
     * @throws NotBindable where one of them is another spelling of a name taken there, or is the
     *                     directory of one thing the generator writes
     */
    public void shared(List<String> path, String what) {
        Directory at = root;
        for (int part = 0; part < path.size(); part++) {
            at = directory(at, path.subList(0, part), path.get(part), what, null);
        }
    }

    /**
     * Takes {@code name} under {@code under} as the directory of {@code what}, which alone is
     * written there. Taken again for the same thing, it is the directory it was.
     *
     * @throws NotBindable where it is another spelling of a name taken there, a shared directory,
     *                     or another thing's
     */
    public void owned(List<String> under, String name, String what) {
        directory(at(under), under, name, what, what);
    }

    /**
     * Takes the file {@code path} names for {@code content}. Every directory on the way was taken,
     * or is under the directory of one thing.
     *
     * @throws NotBindable where its name, or a directory's on the way, is taken for something else
     */
    public void file(List<String> path, String content) {
        file(path, at -> Files.writeString(at, content, StandardCharsets.UTF_8));
    }

    /** {@link #file(List, String)}, for a file that is not written from text held here. */
    public void file(List<String> path, Content content) {
        List<String> under = path.subList(0, path.size() - 1);
        take(at(under), under, path.getLast(), "the file " + String.join("/", path), null, content);
    }

    /** Writes every file taken under {@code into}. */
    public void writeTo(Path into) throws IOException {
        write(root, into);
    }

    /** Writes the files of {@code directory}, and makes a directory only for a file under it. */
    private static void write(Directory directory, Path into) throws IOException {
        for (Entry each : directory.entries.values()) {
            Path at = into.resolve(each.name());
            if (each.directory() != null) {
                write(each.directory(), at);
            } else {
                Files.createDirectories(into);
                Objects.requireNonNull(each.content()).writeTo(at);
            }
        }
    }

    /** The directory at {@code path}, each part of it taken already or under one thing's directory. */
    private Directory at(List<String> path) {
        Directory at = root;
        for (int part = 0; part < path.size(); part++) {
            List<String> under = path.subList(0, part);
            String name = path.get(part);
            if (at.owner == null && !at.entries.containsKey(folded(name))) {
                throw new IllegalStateException("nothing took the directory " + shown(under, name));
            }
            String what = "what is written under " + String.join("/", path);
            Entry held = take(at, under, name, what, new Directory(at.owner), null);
            if (held.directory() == null) {
                throw new NotBindable(what + " and " + held.what() + " would both be written as "
                        + shown(under, name));
            }
            at = held.directory();
        }
        return at;
    }

    private Directory directory(Directory in, List<String> under, String name, String what,
                                @Nullable String owner) {
        Entry held = take(in, under, name, what, new Directory(owner), null);
        Directory directory = held.directory();
        if (directory == null) {
            throw new NotBindable(what + " and " + held.what() + " would both be written as "
                    + shown(under, name));
        }
        if (!Objects.equals(directory.owner, owner)) {
            throw new NotBindable(what + " would be written in " + shown(under, name) + ", which is "
                    + (directory.owner == null ? "a directory " + held.what() + " shares with others"
                            : "the directory of " + directory.owner) + " and not "
                    + (owner == null ? "one to share" : "its own"));
        }
        return directory;
    }

    /** What is under {@code name} in {@code in}: what was there, or what is put there now. */
    private Entry take(Directory in, List<String> under, String name, String what,
                       @Nullable Directory directory, @Nullable Content content) {
        if (!takesAsAName(name)) {
            throw new NotBindable(what + " would be written as " + shown(under, name) + ", "
                    + (namesNoWindowsFile(name) ? "which Windows keeps no file of as it is spelt (a"
                            + " device's name, a character it reserves, or a dot or a space at the"
                            + " end)"
                            : "which is no entry of its own in a directory (empty, `.`, `..`, or a"
                            + " short name Windows may have given another file)"));
        }
        Entry taken = new Entry(name, what, directory, content);
        Entry held = in.entries.putIfAbsent(folded(name), taken);
        if (held == null) {
            return taken;
        }
        if (!held.name().equals(name)) {
            throw new NotBindable(what + " would be written as " + shown(under, name) + " and "
                    + held.what() + " as " + shown(under, held.name()) + ", which are one name to a"
                    + " file system that does not tell case apart");
        }
        if (content != null) {
            throw new NotBindable(what + " and " + held.what() + " would both be written as "
                    + shown(under, name));
        }
        return held;
    }

    private static String shown(List<String> under, String name) {
        return under.isEmpty() ? name : String.join("/", under) + "/" + name;
    }

    /**
     * {@code name} as names of files are compared wherever one is written: two names are one file
     * on some disk where they fold to the same text. Every letter's case is folded, capitals and
     * then small letters, of no locale, until that changes nothing (the capital sharp s is the
     * small one, which is {@code ss}), and what is left is composed the one way (NFC). The tests hold this to the
     * names macOS's file system keeps as one file.
     */
    public static String folded(String name) {
        String at = name;
        while (true) {
            String next = Normalizer.normalize(
                    at.toUpperCase(Locale.ROOT).toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
            if (next.equals(at)) {
                return at;
            }
            at = next;
        }
    }
}
