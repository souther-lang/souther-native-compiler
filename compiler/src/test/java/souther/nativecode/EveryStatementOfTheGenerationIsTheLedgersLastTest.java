package souther.nativecode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ABI generation is the abi crate's: the last of its ledger, whose record is the last under
 * {@code native/crates/abi/generations}, which the crate's own tests hold to the ledger. Each place
 * outside the crate that states it states it in its own language, for a runtime or a jar that is
 * published without the crate beside it, and each is held here to the ledger's: a statement left
 * behind when the generation moves is a failure of this, and not a library a host refuses to load.
 *
 * <p>The Rust binding runtime's statement is held to the crate's by that runtime's own test, which
 * has the crate as a dependency.
 */
class EveryStatementOfTheGenerationIsTheLedgersLastTest {

    private static final Pattern RECORD = Pattern.compile("(\\d+)\\.txt");

    @Test
    void everyStatementIsTheGenerationTheLastRecordIs() throws IOException {
        int last;
        try (Stream<Path> records = Files.list(Repository.file("native", "crates", "abi", "generations"))) {
            last = records.map(record -> RECORD.matcher(record.getFileName().toString()))
                    .filter(Matcher::matches)
                    .mapToInt(record -> Integer.parseInt(record.group(1)))
                    .max().orElseThrow();
        }

        Map<String, Integer> stated = new LinkedHashMap<>();
        stated.put("ManifestReader.ABI", ManifestReader.ABI);
        stated.put("souther.abi.generations in pom.xml",
                declared(Repository.file("pom.xml"),
                        "<souther\\.abi\\.generations>(\\d+)</souther\\.abi\\.generations>"));
        stated.put("ABIGeneration of the Go runtime",
                declared(Repository.file("bindings", "go", "runtime", "native_unix.go"),
                        "(?m)^const ABIGeneration uint32 = (\\d+)$"));
        stated.put("NativeLibrary::ABI_GENERATION of the PHP runtime",
                declared(Repository.file("bindings", "php", "runtime", "src", "NativeLibrary.php"),
                        "(?m)^    public const ABI_GENERATION = (\\d+);$"));

        assertThat(stated).allSatisfy((where, generation) -> assertThat(generation)
                .as("%s states generation %s, and the ledger's last is %s", where, generation, last)
                .isEqualTo(last));
    }

    private static int declared(Path file, String declaration) throws IOException {
        Matcher it = Pattern.compile(declaration).matcher(Files.readString(file, StandardCharsets.UTF_8));
        assertThat(it.find()).as("%s declares the generation as %s", file, declaration).isTrue();
        return Integer.parseInt(it.group(1));
    }
}
