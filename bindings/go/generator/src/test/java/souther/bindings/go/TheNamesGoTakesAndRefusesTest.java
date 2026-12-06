package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.NotBindable;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a binding is called and what its members are called, as Go takes them, and what it refuses. */
class TheNamesGoTakesAndRefusesTest {

    @Test
    void anImportPathIsOneAnotherModuleCanRequire() {
        assertThat(GoNames.importPath("example.com/acme")).isEqualTo("example.com/acme");
        assertThat(GoNames.importPath("example.com/a-b/c_d~e")).isEqualTo("example.com/a-b/c_d~e");
        for (String refused : List.of("acme", "", "/example.com/x", "example.com/x/", "example.com//x",
                "example.com/../x", "example.com/./x", "example.com/a b", "example.com/.hidden",
                "example.com/1x", "example.com/main", "example.com/type", "example.com/é",
                "example.com/con/x", "example.com/NUL.d/x", "example.com/x./y", "-x.com/y")) {
            assertThatThrownBy(() -> GoNames.importPath(refused)).as(refused)
                    .isInstanceOf(NotBindable.class);
        }
    }

    /**
     * A name is a part of the path a host imports its package by, and Go takes fewer names there
     * than it takes for a package's: no name of a device, in any case, wherever Go runs. Each is
     * written before a hyphen as a word of Go's is, and what starts with one is left as it is.
     */
    @Test
    void aNameOfADeviceIsNoPartOfAnImportPathAndIsWrittenBeforeAHyphen() {
        Map<String, String> directories = Map.of("Order", "Order", "select", "select-",
                "CON", "CON-", "nul", "nul-", "Com1", "Com1-", "lpt9", "lpt9-", "prn", "prn-",
                "console", "console", "com10", "com10", "aux_", "aux_");

        directories.forEach((name, directory) -> {
            assertThat(GoNames.directory(name)).as(name).isEqualTo(directory);
            assertThat(GoNames.isPathPart(directory)).as(directory).isTrue();
        });
        assertThat(GoNames.packageIn("CON-")).isEqualTo("CON_");
        assertThat(GoNames.modulePath("shop.aux")).containsExactly("shop", "aux-");
    }

    @Test
    void aPackageIsNamedByTheLastPartAndNotByAMajorVersion() {
        assertThat(GoNames.packageName("example.com/acme")).isEqualTo("acme");
        assertThat(GoNames.packageName("example.com/a-b")).isEqualTo("a_b");
        assertThat(GoNames.packageName("example.com/a.b")).isEqualTo("a_b");
        assertThat(GoNames.packageName("example.com/acme/v2")).isEqualTo("acme");
    }

    /**
     * A name a package of the binding cannot be called is one a module's package cannot be called
     * either: each is refused where it names the binding, and written before a hyphen where it
     * names a module, by the one rule of what a package clause may say.
     */
    @Test
    void aNameNoPackageClauseSaysNamesNeitherTheBindingNorAModulesPackage() {
        for (String name : List.of("acme", "Order", "main", "init", "type", "go")) {
            boolean refused = GoNames.directory(name).endsWith("-");
            if (refused) {
                assertThatThrownBy(() -> GoNames.importPath("example.com/" + name)).as(name)
                        .isInstanceOf(NotBindable.class);
            } else {
                assertThat(GoNames.importPath("example.com/" + name)).as(name)
                        .isEqualTo("example.com/" + name);
            }
        }
        assertThat(GoNames.directory("init")).isEqualTo("init-");
    }

    @Test
    void aModuleIsADirectoryOfEachPartAndOneGoOrTheToolsReadAsMoreIsWrittenBeforeAHyphen() {
        assertThat(GoNames.modulePath("cart.lines")).containsExactly("cart", "lines");
        assertThat(GoNames.modulePath("internal.x")).containsExactly("internal-", "x");
        assertThat(GoNames.modulePath("x.vendor.testdata.main.init.type"))
                .containsExactly("x", "vendor-", "testdata-", "main-", "init-", "type-");
        assertThat(GoNames.packageIn("internal-")).isEqualTo("internal_");
        assertThat(GoNames.packageIn("cart")).isEqualTo("cart");
        for (String refused : List.of("_x.y", "x._y", "x.1y", "x.é")) {
            assertThatThrownBy(() -> GoNames.modulePath(refused)).as(refused)
                    .isInstanceOf(NotBindable.class);
        }
    }

    @Test
    void aTypeIsExportedByItsFirstLetterAndACaseNameWithNoCapitalIsRefused() {
        assertThat(GoNames.exported("price", "a type")).isEqualTo("Price");
        assertThat(GoNames.exported("Price", "a type")).isEqualTo("Price");
        assertThat(GoNames.exported("c", "a type")).isEqualTo("C");
        for (String refused : List.of("_x", "1a", "数量", "")) {
            assertThatThrownBy(() -> GoNames.exported(refused, "a type")).as(refused)
                    .isInstanceOf(NotBindable.class);
        }
    }

    /**
     * A name the generator writes in a function yields to the model's names there, whichever names
     * the generator would have chosen: a requirement called {@code fn} or {@code dependency0}
     * keeps its name, and the generator's local of that name is written apart, the same each time.
     */
    @Test
    void aNameTheGeneratorWritesYieldsToAModelsNameInTheSameFunction() {
        Names scope = new Names(List.of("fn", "dependency0"));

        assertThat(scope.fixed("fn")).isEqualTo("fn_1");
        assertThat(scope.fixed("dependency0")).isEqualTo("dependency0_1");
        assertThat(scope.fixed("fn")).isEqualTo("fn_1");
        assertThat(scope.fixed("dependency1")).isEqualTo("dependency1");
    }

    @Test
    void aParameterIsAsTheModelNamesItUnlessItMeansSomethingInGo() {
        for (String same : List.of("count0", "err", "fn", "answer", "sku", "M0", "mm", "m")) {
            assertThat(GoNames.local(same, "a parameter")).isEqualTo(same);
        }
        for (String escaped : List.of("type", "r", "v", "m0", "m12", "len", "nil", "string", "souther",
                "lib", "raoh", "unsafe", "C", "any", "make")) {
            assertThat(GoNames.local(escaped, "a parameter")).isEqualTo(escaped + "_");
        }
    }

    @Test
    void theNamesAFileGivesWhatItImportsAreReservedByTheOneRuleThatMakesThem() {
        Body.Imports imports = new Body.Imports("example.com/x", "example.com/x/here");
        for (int at = 0; at < 12; at++) {
            String alias = imports.module("example.com/x/there" + at).replace(".", "");
            assertThat(GoNames.reserved(alias)).as(alias).isTrue();
        }
    }
}
