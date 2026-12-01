package souther.nativecode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.compiler.command.Environment;
import souther.compiler.program.CheckedProgram;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The driver is another process, and what it says besides what it was asked for it says on its
 * own stderr, which nobody reads but what started it. So what it says reaches whoever the run
 * answers whichever way it ended: as why it wrote nothing, where it wrote nothing, and beside
 * what it wrote, where it has something to say of that, a linker's warning or something of its
 * own it could not remove.
 *
 * <p>Held with drivers that are scripts, since what is asked is what this side does with what a
 * driver said and not what a driver says.
 */
@BuildsInTheTest("what the driver says when it is run")
class WhatTheDriverSaysReachesWhoeverTheRunAnswersTest {

    private static final Fixture<CheckedProgram> PROGRAM = Checked.fixture("""
            module calculation exposing ( add )

            behavior add : (a: Int, b: Int) -> Int

            let add (a, b) = a + b
            """);

    @Test
    void whatADriverThatWroteItsObjectSaysBesideItIsSaid(@TempDir Path into) throws Exception {
        Path driver = driver(into, """
                cat > /dev/null
                echo 'the linker said: a warning of its own' >&2
                printf 'the object'
                """);
        ByteArrayOutputStream said = new ByteArrayOutputStream();

        byte[] object = NativeCompiler.compile(PROGRAM.get(), driver, saying(said));

        assertThat(new String(object, StandardCharsets.UTF_8)).isEqualTo("the object");
        assertThat(said.toString(StandardCharsets.UTF_8))
                .contains("the linker said: a warning of its own");
    }

    /**
     * What a driver said beside what it wrote is read for whoever the run answers, and is nothing
     * the run answers with: one that cannot be read leaves the object written, and is said in the
     * place of what it held.
     */
    @Test
    void whatADriverSaidThatCannotBeReadLeavesWhatItWrote(@TempDir Path into) throws Exception {
        Path driver = driver(into, """
                cat > /dev/null
                printf '\\377\\376 no text' >&2
                printf 'the object'
                """);
        ByteArrayOutputStream said = new ByteArrayOutputStream();

        byte[] object = NativeCompiler.compile(PROGRAM.get(), driver, saying(said));

        assertThat(new String(object, StandardCharsets.UTF_8)).isEqualTo("the object");
        assertThat(said.toString(StandardCharsets.UTF_8))
                .contains("what the driver said could not be read");
    }

    @Test
    void aDriverWithNothingToSaySaysNothing(@TempDir Path into) throws Exception {
        Path driver = driver(into, """
                cat > /dev/null
                printf 'the object'
                """);
        ByteArrayOutputStream said = new ByteArrayOutputStream();

        NativeCompiler.compile(PROGRAM.get(), driver, saying(said));

        assertThat(said.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    void whatADriverThatWroteNothingSaysIsWhyItWroteNothing(@TempDir Path into) throws Exception {
        Path driver = driver(into, """
                cat > /dev/null
                echo 'could not put the build in place: no room' >&2
                exit 1
                """);
        CheckedProgram program = PROGRAM.get();

        assertThatThrownBy(() -> NativeCompiler.compile(program, driver,
                saying(new ByteArrayOutputStream())))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("could not put the build in place: no room");
    }

    private static Path driver(Path into, String script) throws IOException {
        Path driver = into.resolve("driver");
        Files.writeString(driver, "#!/bin/sh\n" + script, StandardCharsets.UTF_8);
        assertThat(driver.toFile().setExecutable(true)).isTrue();
        return driver;
    }

    private static Environment saying(ByteArrayOutputStream said) {
        return ThisProcess.writing(new PrintStream(new ByteArrayOutputStream(), true,
                StandardCharsets.UTF_8), new PrintStream(said, true, StandardCharsets.UTF_8));
    }
}
