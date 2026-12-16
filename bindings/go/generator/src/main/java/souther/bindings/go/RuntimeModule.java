package souther.bindings.go;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The runtime module the packages are written against, as the module says it of itself: its path
 * from its own {@code go.mod}, and its version from the {@code VERSION} beside it. Both are copied
 * into this generator's jar when it is built, so they are stated once, in the module, and nothing
 * here restates them.
 *
 * <p>The version is the runtime's own and moves when the runtime does, and not when the compiler
 * does: a compiler release that leaves the runtime as it was requires the version already
 * published. That the two are not one number is not a matter of taste: a Go module at version 2 or
 * later has {@code /v2} in its path, which a compiler's major version has no reason to put there.
 *
 * <p>The Go the module is written for is the {@code go} line of its {@code go.mod}, and the modules
 * this writes say the same: what the runtime needs of Go is what a package that requires it needs.
 *
 * <p>The protocol is the {@code const Protocol} declaration of the module's {@code protocol.go}, the
 * number of its public surface that a package is written for, copied in with the rest. The Raoh a
 * package asks for is the one the module's {@code go.mod} requires, since a package that imports
 * the runtime hands it Raoh's values.
 *
 * @param path     the module's path, which every import of the runtime is written with
 * @param version  the module's version, without the {@code v}
 * @param go       the version of Go the module says it needs
 * @param protocol the protocol the module's public surface is, which a package is written for
 * @param raoh     the version of Raoh the module requires, with its {@code v}
 */
record RuntimeModule(String path, String version, String go, int protocol, String raoh) {

    private static final String RESOURCES = "/souther/bindings/go/runtime/";

    /** What a {@code go.mod} requires this at. */
    String requirement() {
        return "v" + version;
    }

    /**
     * The runtime module this generator was built with, read where it is asked for.
     *
     * <p>Not a static field: a field's initializer that throws leaves its class one the JVM refuses
     * to initialize again, and every later use is a {@link NoClassDefFoundError} that says none of
     * why. Read here, a jar built without the module's files is refused with its reason wherever
     * the module is asked for.
     *
     * @throws IllegalStateException where the files were not built into this generator, or do not
     *         say what a module is
     */
    static RuntimeModule the() {
        String mod = text("go.mod");
        Matcher path = Pattern.compile("(?m)^module\\s+(\\S+)\\s*$").matcher(mod);
        if (!path.find()) {
            throw new IllegalStateException("the runtime module's go.mod names no module");
        }
        Matcher go = Pattern.compile("(?m)^go\\s+(\\d[\\d.]*)\\s*$").matcher(mod);
        if (!go.find()) {
            throw new IllegalStateException("the runtime module's go.mod says no Go version");
        }
        Matcher protocol = Pattern.compile("(?m)^const Protocol = (\\d+)$").matcher(text("protocol.go"));
        if (!protocol.find()) {
            throw new IllegalStateException("the runtime module's protocol.go declares no Protocol");
        }
        Matcher raoh = Pattern.compile("(?m)^\\s*github\\.com/raoh-project/raoh-go\\s+(v\\S+)\\s*$")
                .matcher(mod);
        if (!raoh.find()) {
            throw new IllegalStateException("the runtime module's go.mod requires no raoh-go");
        }
        return new RuntimeModule(path.group(1), text("VERSION").strip(), go.group(1),
                Integer.parseInt(protocol.group(1)), raoh.group(1));
    }

    private static String text(String name) {
        try (InputStream in = RuntimeModule.class.getResourceAsStream(RESOURCES + name)) {
            if (in == null) {
                throw new IllegalStateException("the runtime module's " + name
                        + " was not built into this generator");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
