package souther.nativecode;

import souther.compiler.command.Environment;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * The environment a test runs the command in: this process's, as the build started it, with the
 * streams the test reads back in place of the process's own.
 *
 * <p>Read from the process each time it is asked, so a test that names a driver or a generator by a
 * property, or takes one away, runs the command with the properties as they then stand.
 */
final class ThisProcess {

    private ThisProcess() {
    }

    /** The command {@code args} say, their paths read from the directory this process runs in. */
    static Main.Command read(String[] args) throws Main.NotACommand {
        return Main.read(args, Environment.ofThisProcess());
    }

    /** This process's environment, writing to {@code out} and {@code err}. */
    static Environment writing(PrintStream out, PrintStream err) {
        return writing(out, err, Map.of());
    }

    /** The same, with {@code properties} among its properties over what this process says. */
    static Environment writing(PrintStream out, PrintStream err, Map<String, String> properties) {
        Environment process = Environment.ofThisProcess();
        Map<String, String> given = new HashMap<>(process.properties());
        given.putAll(properties);
        return new Environment(process.variables(), given,
                process.workingDirectory(), process.in(), out, err, false, process.today());
    }

    /** What a build from a clone fetches, which is nothing, keeping what it has in {@code cache}. */
    static Fetching unreleased(Path cache) {
        return new Fetching(cache, false, URI.create("http://127.0.0.1:9/maven"),
                URI.create("http://127.0.0.1:9/releases"), null, null, Map.of(), address -> {
                    throw new IOException("a build that is not a release fetches nothing: " + address);
                });
    }
}
