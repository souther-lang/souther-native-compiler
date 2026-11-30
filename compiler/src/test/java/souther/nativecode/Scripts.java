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
import java.util.stream.Stream;

/**
 * The shell scripts of {@code scripts}, read as the tests that hold how they are written read them:
 * as commands, each across the lines a trailing backslash joins, with no comment line among them,
 * and each with the function it is in, where it is in one. This is a reading of the way these
 * scripts are written, a function opening with its name, a pair of parentheses and a brace on a line
 * of its own and closing with a brace at the start of one, and not a parser of the shell.
 */
final class Scripts {

    private static final Pattern OPENS = Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*)\\(\\) \\{\\s*$");

    /** A command: the script it is in, the line it starts on, what it says, and its function, or "". */
    record Command(Path script, int line, String text, String function) {

        String where() {
            return script.getFileName() + ":" + line + ": " + text.strip();
        }
    }

    private Scripts() {
    }

    /** Every shell script of {@code scripts}: every regular file there but Python's. */
    static List<Path> shell() {
        try (Stream<Path> files = Files.list(Repository.file("scripts"))) {
            return files.filter(Files::isRegularFile)
                    .filter(it -> !it.getFileName().toString().endsWith(".py"))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every command of every shell script of {@code scripts}. */
    static List<Command> commands() {
        List<Command> all = new ArrayList<>();
        for (Path script : shell()) {
            all.addAll(commands(script));
        }
        return all;
    }

    static List<Command> commands(Path script) {
        List<String> lines;
        try {
            lines = Files.readAllLines(script, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<Command> commands = new ArrayList<>();
        StringBuilder command = new StringBuilder();
        String function = "";
        int from = 0;
        for (int at = 0; at < lines.size(); at++) {
            String line = lines.get(at);
            if (command.isEmpty()) {
                from = at;
                if (line.strip().startsWith("#")) {
                    continue;
                }
                Matcher opens = OPENS.matcher(line);
                if (opens.matches()) {
                    function = opens.group(1);
                    continue;
                }
                if (line.startsWith("}")) {
                    function = "";
                    continue;
                }
            }
            if (line.endsWith("\\")) {
                command.append(line, 0, line.length() - 1).append(' ');
                continue;
            }
            command.append(line);
            commands.add(new Command(script, from + 1, command.toString(), function));
            command.setLength(0);
        }
        return commands;
    }
}
