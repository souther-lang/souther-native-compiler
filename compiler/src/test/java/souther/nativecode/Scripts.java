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
 * The shell scripts of {@code scripts} and of the actions, read as the tests that hold how they are
 * written read them: as commands, each with the code the shell runs and, apart, the here documents
 * it reads, and each with the function it is in, where it is in one, and whether it is the last of
 * it.
 *
 * <p>A command's code goes on across a line that a backslash ends, that a pipe, an and or an or ends,
 * or that leaves a quote open. Where it goes on after an operator, a blank line or a comment line
 * goes by, as the shell lets it; a comment that ends a line is not code; and where it goes on after a
 * backslash, a comment line ends it, as the shell reads one. A here document, opened by {@code <<}
 * or {@code <<-} and a word outside quotes, and never by {@code <<<}, holds the lines after the line
 * that opens it up to the one that is its word, and is not code, whatever the command goes on with
 * after it.
 *
 * <p>This is a reading of the way these scripts are written, a function opening with its name, a
 * pair of parentheses and a brace on a line of its own and closing with a brace at the start of one,
 * and not a parser of the shell.
 */
final class Scripts {

    private static final Pattern OPENS = Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*)\\(\\) \\{\\s*$");

    /** A here document's word, after its {@code <<} or {@code <<-}, quoted or not. */
    private static final Pattern WORD = Pattern.compile("-?\\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\\1");

    /** Code that ends in a pipe, an and or an or, which the next line goes on with. */
    private static final Pattern CONTINUED = Pattern.compile("(?:\\||&&)\\s*$");

    /**
     * A command: the script it is in, the line it starts on, the code the shell runs, its lines one
     * after another, the here documents it reads, one after another, or "", its function, or "", and
     * whether it is the last command of that function. What a test asks of what a command runs it
     * asks of its code; a document is what the command reads, which an unquoted one expands.
     */
    record Command(Path script, int line, String code, String document, String function, boolean last) {

        String where() {
            return script.getFileName() + ":" + line + ": " + code.strip();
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
     * What <script> runs: the code of its commands, one after another. A test that asks what a script
     * does asks it of this and not of the file's text, where a comment, a document, or the pattern of
     * a test like it, says the words of a command without running them.
     */
    static String code(Path script) {
        return commands(script).stream().map(Command::code).collect(Collectors.joining("\n"));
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
        StringBuilder code = new StringBuilder();
        List<String> document = new ArrayList<>();
        String function = "";
        int from = 0;
        int read = 0;
        boolean escaped = false;
        int at = 0;
        while (at < lines.size()) {
            String line = lines.get(at);
            boolean quoted = open(code.toString());
            boolean comment = !quoted && (line.strip().startsWith("#") || line.isBlank());
            if (code.isEmpty()) {
                from = at;
                if (comment) {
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
            } else if (comment) {
                at++;
                if (!escaped) {
                    continue;
                }
                commands.add(new Command(script, from + 1, code.toString().stripTrailing(),
                        String.join("\n", document), function, false));
                code.setLength(0);
                document.clear();
                read = 0;
                escaped = false;
                continue;
            }
            // What the line says before a comment, outside the quotes the command has open and its own.
            int ends = Reading.of(code + line).comment();
            String said = ends < 0 ? line : line.substring(0, ends - code.length()).stripTrailing();
            at++;
            if (said.endsWith("\\") && !open(code + said)) {
                code.append(said, 0, said.length() - 1).append(' ');
                escaped = true;
                continue;
            }
            escaped = false;
            code.append(said);
            for (String word : documents(code.toString(), read)) {
                while (at < lines.size() && !lines.get(at).strip().equals(word)) {
                    document.add(lines.get(at));
                    at++;
                }
                at++;
            }
            read = code.length();
            if (open(code.toString()) || CONTINUED.matcher(said).find()) {
                code.append('\n');
                read = code.length();
                continue;
            }
            commands.add(new Command(script, from + 1, code.toString(), String.join("\n", document), function, false));
            code.setLength(0);
            document.clear();
            read = 0;
        }
        return commands;
    }

    /** Marks the last command read of <function> as its last. */
    private static void markLast(List<Command> commands, String function) {
        for (int at = commands.size() - 1; at >= 0; at--) {
            Command command = commands.get(at);
            if (command.function().equals(function)) {
                commands.set(at, new Command(command.script(), command.line(), command.code(), command.document(),
                        function, true));
                return;
            }
        }
    }

    /** The words of the here documents <code> opens from <from> on, in order. */
    static List<String> documents(String code, int from) {
        return Reading.of(code).documents().stream().filter(it -> it.at() >= from).map(Document::word).toList();
    }

    /** Whether <text> leaves a single or a double quote open, a backslash escaping in a double one. */
    static boolean open(String text) {
        return Reading.of(text).open();
    }

    /** A here document <text> opens at <at>, a {@code <<}, with its word. */
    record Document(int at, String word) {
    }

    /**
     * What one pass over <text> from outside any quote tells: whether it leaves a quote open, where a
     * comment outside quotes starts, or -1, and the here documents it opens before that, each a
     * {@code <<} or {@code <<-} and a word outside quotes, and never a {@code <<<}.
     */
    private record Reading(boolean open, int comment, List<Document> documents) {

        static Reading of(String text) {
            List<Document> documents = new ArrayList<>();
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
                } else if (dbl) {
                    continue;
                } else if (c == '#' && (at == 0 || Character.isWhitespace(text.charAt(at - 1)))) {
                    return new Reading(false, at, documents);
                } else if (text.startsWith("<<<", at)) {
                    at += 2;
                } else if (text.startsWith("<<", at)) {
                    Matcher word = WORD.matcher(text).region(at + 2, text.length());
                    if (word.lookingAt()) {
                        documents.add(new Document(at, word.group(2)));
                        at = word.end() - 1;
                    }
                }
            }
            return new Reading(single || dbl, -1, documents);
        }
    }
}
