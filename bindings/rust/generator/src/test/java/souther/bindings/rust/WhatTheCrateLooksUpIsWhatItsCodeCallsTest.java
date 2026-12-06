package souther.bindings.rust;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.bindings.BindingInput;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Parameter;
import souther.bindings.Manifest.Word;
import souther.bindings.ValueCrossing;
import souther.bindings.testkit.TestLibrary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the crate looks up in the library is what its code calls through, and whether it loads the
 * runtime's words is whether its code reads them, whatever else the crate holds. A row's name and
 * why it cannot be run are written into the crate as strings: rows named after the expressions
 * that call through the table and read the words, and the crate's runtime, leave the table and
 * the library as rows named otherwise leave them.
 *
 * <p>The rows run nothing, so the crate calls only what makes an implementation and reads no
 * words. What is looked up is decided as the code is written, so no library is built.
 */
class WhatTheCrateLooksUpIsWhatItsCodeCallsTest {

    @Test
    void aRowNamedAfterACallLeavesWhatIsLookedUp(@TempDir Path into) throws Exception {
        String named = "library.__symbols.nothing_asked(library.__words.text) rt::Word";

        Path plain = generated(into.resolve("plain"), "a row");
        Path called = generated(into.resolve("called"), named);

        assertThat(Files.readString(called.resolve("lib.rs"))).contains("nothing_asked");
        for (String file : List.of("__ffi.rs", "__library.rs")) {
            assertThat(Files.readString(called.resolve(file)))
                    .isEqualTo(Files.readString(plain.resolve(file)));
        }
        assertThat(Files.readString(plain.resolve("__ffi.rs"))).contains("implement:")
                .doesNotContain("nothing_asked");
        assertThat(Files.readString(plain.resolve("__library.rs"))).doesNotContain("__words");
    }

    /** The sources of a crate whose one behavior has a row named and refused as {@code row}. */
    private static Path generated(Path into, String row) throws Exception {
        Manifest.Type.Primitive integer = new Manifest.Type.Primitive(Manifest.Primitive.INT);
        Manifest.Injection injection = new Manifest.Injection("counted", List.of(), integer,
                new Manifest.Crossings(List.of(), new ValueCrossing.Primitive(integer, Word.INT)),
                new Manifest.Implementation("counted_fn",
                        List.of(Parameter.given(Word.USERDATA), Parameter.room(Word.INT)), Word.STATUS),
                "implement", List.of(new Manifest.Example(0, new Manifest.RowIdentity.Named(row),
                        new Manifest.Row.Unreproducible(row))));
        BindingInput input = TestLibrary.restated(TestLibrary.ofModules("rows"),
                modules -> modules.stream().map(it -> new Manifest.Module(it.name(), it.behaviors(),
                        it.constructions(), List.of(injection), it.values(), it.declarations(),
                        it.lists(), it.functions())).toList());
        return RustHost.generated(input, into, "acme").root().resolve("src");
    }
}
