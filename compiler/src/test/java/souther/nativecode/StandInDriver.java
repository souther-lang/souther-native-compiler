package souther.nativecode;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;

/**
 * A driver for a test of the command whose question is not what the driver builds: it hands back
 * the library the real driver built of one program, once, before the tests started, and refuses
 * any other.
 *
 * <p>A command that writes a library starts the driver, which links the runtime's archive into it;
 * that link is most of what such a command costs, and a test asking what a generator is asked, or
 * which directory a binding owns, asked for it each time. So the command is run once, with the
 * real driver behind a script that keeps the document it was handed and the names of what it
 * wrote, and the driver a test names is a script that, handed that same document, writes copies of
 * those files where it is told and says where, as the driver does. Handed any other document it
 * fails, so a test that changed its program is told, rather than handed another program's library.
 */
final class StandInDriver {

    private StandInDriver() {}

    /**
     * A driver standing in for the real one for the program {@code model}, a source file named
     * {@code file}, as the command builds it into a library.
     */
    static Fixture<Path> forLibraryOf(String file, String model) {
        return Fixture.of(() -> built(file, model));
    }

    /**
     * A driver standing in for the real one where the command writes an object: it answers the
     * same few bytes for whatever program it is handed, for a test whose question is settled
     * before the driver is reached, or by which driver is.
     */
    static Fixture<Path> forAnObject() {
        return Fixture.of(() -> script(Fixture.directory("driver").resolve("standing-in"), """
                #!/bin/sh
                if [ $# -ne 0 ]; then
                    echo "a stand-in driver writes an object and nothing else: $*" >&2
                    exit 64
                fi
                cat > /dev/null
                printf 'an object'
                """));
    }

    private static Path built(String file, String model) throws Exception {
        Path at = Fixture.directory("driver");
        Path library = at.resolve("library");
        Path real = Path.of(System.getProperty(NativeCompiler.DRIVER_PROPERTY));
        // What the scripts read is beside them, and found from where they are, so that no path is
        // written into a script for a shell to read a quote or a space in.
        Files.writeString(at.resolve("real"), real.toString(), StandardCharsets.UTF_8);
        Path recording = script(at.resolve("recording"), """
                #!/bin/sh
                here=$(dirname "$0")
                cat > "$here/document"
                "$(cat "$here/real")" "$@" < "$here/document" > "$here/said" || exit $?
                while read -r written; do basename "$written"; done < "$here/said" > "$here/names"
                cat "$here/said"
                """);
        Path sources = Files.createDirectories(at.resolve("model"));
        Files.writeString(sources.resolve(file), model, StandardCharsets.UTF_8);
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        int ended = Main.run(List.of("--library", library.toString(), sources.toString()),
                ThisProcess.writing(new PrintStream(new ByteArrayOutputStream(), true,
                                StandardCharsets.UTF_8),
                        new PrintStream(said, true, StandardCharsets.UTF_8),
                        Map.of(NativeCompiler.DRIVER_PROPERTY, recording.toString())),
                ThisProcess.unreleased(at.resolve("cache")));
        if (ended != 0) {
            throw new AssertionError("the command did not build the library a stand-in hands"
                    + " back: " + said.toString(StandardCharsets.UTF_8));
        }
        return script(at.resolve("standing-in"), """
                #!/bin/sh
                here=$(dirname "$0")
                if [ "$1" != --library ] || [ $# -ne 2 ]; then
                    echo "a stand-in driver writes a library and nothing else: $*" >&2
                    exit 64
                fi
                if ! cmp -s - "$here/document"; then
                    echo "a stand-in driver builds only the program it was made from" >&2
                    exit 65
                fi
                mkdir -p "$2" || exit 1
                while read -r name; do
                    cp "$here/library/$name" "$2/$name" || exit 1
                    echo "$2/$name"
                done < "$here/names"
                """);
    }

    private static Path script(Path at, String text) throws Exception {
        Files.writeString(at, text, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(at, PosixFilePermissions.fromString("rwx------"));
        return at;
    }
}
