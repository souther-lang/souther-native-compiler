package souther.nativecode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The shell scripts of {@code scripts} and of the actions, read as the tests that hold how they are written read them:
 * as commands, each across the lines a trailing backslash joins, a trailing pipe, and or or joins, a
 * quote left open joins, or a here document a command opens holds, with no comment line among them, and each with the function it is
 * in, where it is in one, and whether it is the last of it. This is a reading of the way these
 * scripts are written, a function opening with its name, a pair of parentheses and a brace on a line
 * of its own and closing with a brace at the start of one, and not a parser of the shell.
 */
final class Scripts {

    private static final Pattern OPENS = Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*)\\(\\) \\{\\s*$");

    private static final Pattern HERE = Pattern.compile("<<-?\\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\\1");

    /** A line that ends in a pipe, an and or an or, whose command the next line goes on with. */
    private static final Pattern CONTINUED = Pattern.compile("(?:\\||&&)\\s*$");

    /**
     * A command: the script it is in, the line it starts on, what it says (a here document's lines
     * after its first line), its function, or "", and whether it is the last command of that function.
     */
    record Command(Path script, int line, String text, String function, boolean last) {

        String where() {
            return script.getFileName() + ":" + line + ": " + text.strip();
        }

        /** What it says up to the first line break: a here document's command, without the document. */
        String head() {
            int end = text.indexOf('\n');
            return end < 0 ? text : text.substring(0, end);
        }
    }

    private Scripts() {
    }

    /**
     * Every shell script of {@code scripts}, every regular file there but Python's, and every one an
     * action of {@code .github/actions} runs, which is written as theirs are.
     */
    static List<Path> shell() {
        List<Path> scripts = new ArrayList<>();
        try (Stream<Path> files = Files.list(Repository.file("scripts"));
                Stream<Path> actions = Files.walk(Repository.file(".github", "actions"))) {
            files.filter(Files::isRegularFile)
                    .filter(it -> !it.getFileName().toString().endsWith(".py"))
                    .forEach(scripts::add);
            actions.filter(Files::isRegularFile)
                    .filter(it -> it.getFileName().toString().endsWith(".sh"))
                    .forEach(scripts::add);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return scripts.stream().sorted().toList();
    }

    /**
     * What <script> runs: its commands, one after another, with no comment among them. A test that
     * asks what a script does asks it of this and not of the file's text, where a comment, or the
     * pattern of a test like it, says the words of a command without running them.
     */
    static String code(Path script) {
        return commands(script).stream().map(Command::text).collect(Collectors.joining("\n"));
    }

    /** What the shell text <run>, a step's, runs: its lines but the ones that are comments. */
    static String code(String run) {
        return run.lines().filter(line -> !line.strip().startsWith("#")).collect(Collectors.joining("\n"));
    }

    /** Every command of every shell script. */
    static List<Command> commands() {
        List<Command> all = new ArrayList<>();
        for (Path script : shell()) {
            all.addAll(commands(script));
        }
        return all;
    }

    static List<Command> commands(Path script) {
        try {
            return commands(script, Files.readAllLines(script, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The commands of <lines>, the text of <script>. */
    static List<Command> commands(Path script, List<String> lines) {
        List<Command> commands = new ArrayList<>();
        StringBuilder command = new StringBuilder();
        String function = "";
        int from = 0;
        int at = 0;
        while (at < lines.size()) {
            String line = lines.get(at);
            if (command.isEmpty()) {
                from = at;
                if (line.strip().startsWith("#") || line.isBlank()) {
                    at++;
                    continue;
                }
                Matcher opens = OPENS.matcher(line);
                if (opens.matches()) {
                    function = opens.group(1);
                    at++;
                    continue;
                }
                if (line.startsWith("}")) {
                    markLast(commands, function);
                    function = "";
                    at++;
                    continue;
                }
            }
            if (line.endsWith("\\") && !open(command + line)) {
                command.append(line, 0, line.length() - 1).append(' ');
                at++;
                continue;
            }
            command.append(line);
            at++;
            if (open(command.toString()) || CONTINUED.matcher(line).find()) {
                command.append('\n');
                continue;
            }
            Matcher here = HERE.matcher(command);
            if (here.find()) {
                String end = here.group(2);
                while (at < lines.size() && !lines.get(at).strip().equals(end)) {
                    command.append('\n').append(lines.get(at));
                    at++;
                }
                at++;
            }
            commands.add(new Command(script, from + 1, command.toString(), function, false));
            command.setLength(0);
        }
        return commands;
    }

    /** Marks the last command read of <function> as its last. */
    private static void markLast(List<Command> commands, String function) {
        for (int at = commands.size() - 1; at >= 0; at--) {
            Command command = commands.get(at);
            if (command.function().equals(function)) {
                commands.set(at, new Command(command.script(), command.line(), command.text(), function, true));
                return;
            }
        }
    }

    /** Whether <text> leaves a single or a double quote open, a backslash escaping in a double one. */
    static boolean open(String text) {
        boolean single = false;
        boolean dbl = false;
        for (int at = 0; at < text.length(); at++) {
            char c = text.charAt(at);
            if (single) {
                single = c != '\'';
            } else if (c == '\\') {
                at++;
            } else if (c == '\'' && !dbl) {
                single = true;
            } else if (c == '"') {
                dbl = !dbl;
            } else if (c == '#' && !dbl && (at == 0 || Character.isWhitespace(text.charAt(at - 1)))) {
                return false;
            }
        }
        return single || dbl;
    }
}
