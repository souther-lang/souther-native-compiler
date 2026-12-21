package souther.bindings.php;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The version of what generated code calls of the runtime package that the classes are written
 * for: the {@code public const PROTOCOL} declaration of the runtime's {@code Binding} class, which
 * is copied into this generator's jar when it is built, so that the number is stated once, in the
 * runtime, and nothing here restates it.
 */
final class RuntimeProtocol {

    private static final String RESOURCE = "/souther/bindings/php/runtime/Binding.php";

    private static final Pattern DECLARED = Pattern.compile("(?m)^    public const PROTOCOL = (\\d+);$");

    private RuntimeProtocol() {
    }

    /**
     * The protocol of the runtime this generator was built with, read where it is asked for.
     *
     * <p>Not a static field: a field's initializer that throws leaves its class one the JVM refuses
     * to initialize again, and every later use is a {@link NoClassDefFoundError} that says none of
     * why.
     *
     * @throws IllegalStateException where the runtime's {@code Binding.php} was not built into this
     *         generator, or declares no protocol
     */
    static int the() {
        try (InputStream in = RuntimeProtocol.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("the runtime's Binding.php was not built into this generator");
            }
            Matcher declared = DECLARED.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            if (!declared.find()) {
                throw new IllegalStateException("the runtime's Binding.php declares no PROTOCOL");
            }
            return Integer.parseInt(declared.group(1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
