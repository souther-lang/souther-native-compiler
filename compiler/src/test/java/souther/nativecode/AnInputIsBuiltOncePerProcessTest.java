package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.compiler.program.CheckedProgram;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests and the testkit build one model in many places, and a build is the driver's answer to its
 * input and nothing else, so a process asks the driver once for each input and copies what it
 * wrote into every other place a library of it is asked for. The driver here counts its runs and
 * hands each to the real one.
 */
class AnInputIsBuiltOncePerProcessTest {

    /** A program no other test builds, so that no other test's build is the one shared here. */
    private static final CheckedProgram PROGRAM = Checked.of(List.of("""
            module once.only exposing ( same )

            behavior same : (n: Int) -> Int

            let same (n) = n
            """));

    @Test
    void aLibraryOfOneInputIsBuiltOnceAndCopiedIntoEveryOtherPlace(@TempDir Path into)
            throws Exception {
        Path runs = into.resolve("runs");
        Path driver = counting(into, runs);

        NativeCompiler.Library first = NativeCompiler.library(PROGRAM, List.of(),
                into.resolve("first"), driver);
        NativeCompiler.Library second = NativeCompiler.library(PROGRAM, List.of(),
                into.resolve("second"), driver);

        assertThat(Files.readAllLines(runs)).hasSize(1);
        assertThat(second.library()).isNotEqualTo(first.library());
        assertThat(Files.isSameFile(second.library(), first.library())).isFalse();
        assertThat(Files.readAllBytes(second.library())).isEqualTo(Files.readAllBytes(first.library()));
        assertThat(Files.readAllBytes(second.manifest()))
                .isEqualTo(Files.readAllBytes(first.manifest()));

        // A place holding a build already is the driver's to replace, and is asked of it.
        NativeCompiler.library(PROGRAM, List.of(), into.resolve("first"), driver);
        assertThat(Files.readAllLines(runs)).hasSize(2);
    }

    /**
     * The command's way to the driver takes the environment it runs in, and builds every time. A
     * test can reach it only holding an {@code Environment}, so a test naming one beside the
     * compiler is one of these, each testing what the driver says or how the command runs it.
     */
    private static final java.util.Set<String> ASKING_THE_DRIVER_ITSELF =
            java.util.Set.of("WhatTheDriverSaysReachesWhoeverTheRunAnswersTest.java");

    /**
     * No test reaches the driver by the command's way but the ones that test the driver itself:
     * a build in a test is shared with every other of its input.
     */
    @Test
    void noTestBuildsByTheCommandsWayButTheOnesAskingTheDriverItself() throws Exception {
        java.util.regex.Pattern environment = java.util.regex.Pattern.compile("\\bEnvironment\\b");
        List<String> found = new java.util.ArrayList<>();
        for (Path source : Repository.ownFiles(name -> name.endsWith(".java"))) {
            String path = Repository.root().relativize(source).toString();
            boolean aTest = path.contains("/src/test/") || path.startsWith("bindings/testkit/");
            if (!aTest || source.getFileName().toString().equals(getClass().getSimpleName() + ".java")) {
                continue;
            }
            String text = Files.readString(source, StandardCharsets.UTF_8);
            if (text.contains("NativeCompiler.") && environment.matcher(text).find()
                    && !ASKING_THE_DRIVER_ITSELF.contains(source.getFileName().toString())) {
                found.add(path);
            }
        }
        assertThat(found).isEmpty();
    }

    /** {@code driver} as a driver that writes a line to {@code runs} each time it is run. */
    private static Path counting(Path into, Path runs) throws Exception {
        Path real = Path.of(System.getProperty(NativeCompiler.DRIVER_PROPERTY)).toAbsolutePath();
        Path driver = into.resolve("counting-driver");
        Files.writeString(driver, "#!/bin/sh\necho run >> '" + runs + "'\nexec '" + real
                + "' \"$@\"\n", StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(driver, PosixFilePermissions.fromString("rwx------"));
        return driver;
    }
}
