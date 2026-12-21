package souther.nativecode;

import souther.compiler.command.Why;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * A directory written beside where it goes, and put in place of what is there whole.
 *
 * <p>Where it goes is the place the path names on the file system, as Souther's {@code Place}
 * answers it, worked out by whoever stages it, and it is written in the directory
 * that place is in: so a {@code ..} after a link in the path the user gave is where the system takes
 * it, and the move that puts it in place never leaves that directory. Every output of one command
 * is staged this way before any is put in place, and they are then put in place one after another.
 */
final class StagedDirectory {

    private final Path target;
    private final Path staging;

    private StagedDirectory(Path target, Path staging) {
        this.target = target;
        this.staging = staging;
    }

    /** An empty directory beside {@code target}, which is a place with a name in a directory. */
    static StagedDirectory beside(Path target) throws IOException {
        Path parent = target.getParent();
        Files.createDirectories(parent);
        return new StagedDirectory(target,
                Files.createTempDirectory(parent, target.getFileName() + ".writing-"));
    }

    /** Where what goes in it is written until it is put in place. */
    Path staging() {
        return staging;
    }

    /** Where it goes. */
    Path target() {
        return target;
    }

    /**
     * Puts what was written in place of what was there. What was there is {@code held}'s to remove
     * from then on: what was written is in place whether or not that goes, so removing it is no part
     * of this, and is let go of with the step that asked.
     *
     * <p>Where the move fails, what was there is moved back, and the move's failure is what this
     * throws. Where moving it back fails too, that is suppressed beside it, saying where what was
     * there was left.
     */
    void commit(Holding held) throws IOException {
        if (!Files.exists(target)) {
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
            return;
        }
        Path former = Files.createTempDirectory(target.getParent(),
                target.getFileName() + ".former-");
        Files.delete(former);
        Files.move(target, former, StandardCopyOption.ATOMIC_MOVE);
        try {
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                Files.move(former, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException restoring) {
                e.addSuppressed(new IOException("what was at " + target + " could not be put"
                        + " back, and is left at " + former + ": " + Why.of(restoring), restoring));
            }
            throw e;
        }
        held.hold(former, () -> remove(former));
    }

    /**
     * Drops what was written, where it was not put in place; after {@link #commit} there is nothing
     * left to drop, and this does nothing.
     */
    void abandon() throws IOException {
        remove(staging);
    }

    private static void remove(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walked = Files.walk(directory)) {
            for (Path each : walked.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }
}
