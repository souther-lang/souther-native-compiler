package souther.nativecode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Another library of the same build, for a test that needs two libraries of one model: the five
 * files copied into {@code into}, which are other files to a loader, as a second build's are, and
 * the same bytes, since a build writes the same bytes wherever it is written (the driver's library
 * test holds that).
 */
public final class Copied {

    private Copied() {
    }

    /** {@code built}'s files, copied into {@code into}, which is made where it is not there. */
    public static NativeCompiler.Library library(NativeCompiler.Library built, Path into)
            throws IOException {
        Files.createDirectories(into);
        List<Path> copies = new ArrayList<>(5);
        for (Path file : List.of(built.object(), built.header(), built.declarations(),
                built.manifest(), built.library())) {
            Path copy = into.resolve(file.getFileName());
            Files.copy(file, copy, StandardCopyOption.COPY_ATTRIBUTES);
            copies.add(copy);
        }
        return new NativeCompiler.Library(copies.get(0), copies.get(1), copies.get(2),
                copies.get(3), copies.get(4));
    }
}
