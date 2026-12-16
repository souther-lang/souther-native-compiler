package souther.bindings.rust;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The runtime crate the crates are written against, as the crate says it of itself: its version
 * and the oldest Rust it builds with from its {@code Cargo.toml}, and its protocol from the
 * {@code PROTOCOL} declaration of its {@code lib.rs}. The files are copied into this generator's
 * jar when it is built, so each is stated once, in the crate, and nothing here restates it.
 *
 * @param version  the crate's version
 * @param rust     the oldest Rust the crate builds with, which a crate depending on it builds with
 *                 too, since Raoh asks for no newer
 * @param protocol the version of what a generated crate calls of the runtime crate
 */
record RuntimeCrate(String version, String rust, int protocol) {

    private static final String RESOURCES = "/souther/bindings/rust/runtime/";

    /**
     * What a generated crate's {@code Cargo.toml} asks for the runtime at: a caret requirement of the
     * crate's major and minor, which Cargo takes as any later release compatible with it.
     */
    String requirement() {
        String[] parts = version.split("\\.");
        return parts[0] + "." + parts[1];
    }

    /**
     * The runtime crate this generator was built with, read where it is asked for.
     *
     * <p>Not a static field: a field's initializer that throws leaves its class one the JVM refuses
     * to initialize again, and every later use is a {@link NoClassDefFoundError} that says none of
     * why.
     *
     * @throws IllegalStateException where the files were not built into this generator, or do not
     *         say what the crate is
     */
    static RuntimeCrate the() {
        String toml = text("Cargo.toml");
        return new RuntimeCrate(
                found(toml, "(?m)^version = \"(\\d+\\.\\d+\\.\\d+)\"$", "version"),
                found(toml, "(?m)^rust-version = \"([\\d.]+)\"$", "rust-version"),
                Integer.parseInt(found(text("src/lib.rs"), "(?m)^pub const PROTOCOL: u32 = (\\d+);$",
                        "PROTOCOL")));
    }

    private static String found(String text, String declaration, String what) {
        Matcher it = Pattern.compile(declaration).matcher(text);
        if (!it.find()) {
            throw new IllegalStateException("the runtime crate states no " + what);
        }
        return it.group(1);
    }

    private static String text(String name) {
        try (InputStream in = RuntimeCrate.class.getResourceAsStream(RESOURCES + name)) {
            if (in == null) {
                throw new IllegalStateException("the runtime crate's " + name
                        + " was not built into this generator");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
