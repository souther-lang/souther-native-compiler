package souther.bindings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * The C declarations the build wrote for an FFI to read, which a binding carries beside itself and
 * loads the library through.
 *
 * <p>A generator can put them somewhere, and write declarations of its own after the copy, and can
 * do nothing else with them. What they say about the library's ABI is the driver's answer, and a
 * generator that read it would be giving a second one, so the only thing it is handed is the copy.
 * What it writes after is its own and says nothing of the ABI: the PHP generator writes there the
 * {@link SurfaceFingerprint} it was handed, which an FFI scope declared by the file then says.
 */
public interface Declarations {

    /** Writes the declarations to {@code target}, which must not exist. */
    void copyTo(Path target) throws IOException;

    /**
     * The declarations as {@code bytes}, read once: every copy is of those bytes, whatever is at the
     * file they were read from later, so a copy is of what the {@link SurfaceFingerprint} was
     * worked out from.
     */
    static Declarations of(byte[] bytes) {
        byte[] held = bytes.clone();
        return target -> Files.write(target, held, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE);
    }
}
