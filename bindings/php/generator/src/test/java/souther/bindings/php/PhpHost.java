package souther.bindings.php;

import souther.bindings.BindingInput;
import souther.bindings.testkit.HostSuite;
import souther.nativecode.Generated;
import souther.nativecode.Php;
import souther.nativecode.Repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The PHP half of {@link HostSuite}: a PHP host of a library a test built, as an application would
 * be one, run by PHP over the runtime package this repository holds and the binding generated from
 * the library's manifest.
 *
 * <p>Nothing is linked, so the program is a script that runs the host a scenario names: each host
 * is the script a test wrote, handed the runtime's directory, then each of its bindings' directories,
 * then the arguments its scenario says, as {@code $argv} from the first. Every file the bindings
 * hold is linted by one PHP before any host runs, which is what each test did of its own binding.
 */
final class PhpHost extends HostSuite {

    /** Where the runtime package stands, with what Composer installed for it. */
    static final Path RUNTIME = Repository.file("bindings", "php", "runtime").toAbsolutePath();

    /** The hosts the tests here declare, each built into one program ({@link HostSuite}). */
    static final PhpHost HOSTS = new PhpHost();

    private PhpHost() {
    }

    @Override
    protected void generate(BindingInput input, Path into, String name) throws IOException {
        LibraryBinding.fromInput(input, into, name);
    }

    @Override
    protected void check(Path root) {
        // Each file is linted with every other binding's, by one PHP, when the program is built.
    }

    @Override
    protected Path build(Path into, List<Host> hosts) throws IOException, InterruptedException {
        List<Path> files = new ArrayList<>();
        StringBuilder table = new StringBuilder();
        Path scripts = into.resolve("hosts");
        Files.createDirectories(scripts);
        for (Host host : hosts) {
            Path script = scripts.resolve(host.name() + ".php");
            Files.writeString(script, host.main(), StandardCharsets.UTF_8);
            StringBuilder roots = new StringBuilder();
            for (Written binding : host.bindings()) {
                files.addAll(Generated.of(binding.root()).files().stream()
                        .filter(file -> file.toString().endsWith(".php")).toList());
                roots.append(", ").append(quoted(binding.root()));
            }
            table.append("    ").append(quoted(host.name())).append(" => [")
                    .append(quoted(script)).append(", [").append(quoted(RUNTIME))
                    .append(roots).append("]],\n");
        }
        for (Map.Entry<Path, Boolean> each : Php.compiles(files).entrySet()) {
            if (!each.getValue()) {
                throw new AssertionError("PHP does not compile " + each.getKey());
            }
        }
        Path dispatcher = into.resolve("hosts.php");
        Files.writeString(dispatcher, """
                <?php
                // Each host: its script, and what is handed to it ahead of its scenario's arguments.
                $hosts = [
                %s];
                $named = getenv('%s');
                if (!isset($hosts[$named])) {
                    fwrite(STDERR, "no host is named {$named}\\n");
                    exit(2);
                }
                [$script, $ahead] = $hosts[$named];
                $argv = array_merge([$script], $ahead, array_slice($argv, 1));
                $argc = count($argv);
                $_SERVER['argv'] = $argv;
                $_SERVER['argc'] = $argc;
                require $script;
                """.formatted(table, SCENARIO), StandardCharsets.UTF_8);
        // Beside the directory of scripts, which is named "hosts".
        Path program = into.resolve("run-host");
        StringBuilder command = new StringBuilder("#!/bin/sh\nexec php");
        for (String setting : Php.SETTINGS) {
            command.append(" '").append(setting).append("'");
        }
        command.append(" -d ffi.enable=1 '").append(dispatcher).append("' \"$@\"\n");
        Files.writeString(program, command, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(program, PosixFilePermissions.fromString("rwxr-xr-x"));
        return program;
    }

    /** {@code text} as a PHP string in single quotes holds it. */
    private static String quoted(Object text) {
        return "'" + text.toString().replace("\\", "\\\\").replace("'", "\\'") + "'";
    }
}
