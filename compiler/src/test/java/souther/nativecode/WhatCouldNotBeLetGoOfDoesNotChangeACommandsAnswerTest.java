package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A step lets go of what it held on every way out, and what it could not let go of is thrown, added
 * to what the step threw. The step a command answers from is the one exception: by the time it lets
 * go, what the command answers is decided, and a directory that would not delete says so on the
 * command's problems and takes the place of nothing.
 */
class WhatCouldNotBeLetGoOfDoesNotChangeACommandsAnswerTest {

    @Test
    void aCommandsStepSaysWhatItCouldNotLetGoOfAndLetsGoOfTheRest() throws IOException {
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        List<String> released = new ArrayList<>();

        String answered;
        try (Holding held = Holding.saying(new PrintStream(said, true, StandardCharsets.UTF_8))) {
            held.hold("first", () -> released.add("first"));
            held.hold("stuck", () -> {
                throw new IOException("it would not delete");
            });
            answered = "the answer";
        }

        assertThat(answered).isEqualTo("the answer");
        assertThat(released).containsExactly("first");
        assertThat(said.toString(StandardCharsets.UTF_8)).contains("it would not delete");
    }

    @Test
    void anyOtherStepThrowsWhatItCouldNotLetGoOf() {
        assertThatThrownBy(() -> {
            try (Holding held = new Holding()) {
                held.hold("stuck", () -> {
                    throw new IOException("it would not delete");
                });
            }
        }).isInstanceOf(IOException.class).hasMessageContaining("it would not delete");
    }
}
