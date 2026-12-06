package souther.bindings;

import souther.nativecode.ManifestReader;

import souther.nativecode.Checked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import souther.nativecode.Documents;
import souther.nativecode.Fixture;
import souther.nativecode.NativeCompiler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What a manifest promises a generator, whichever host it writes for, held where it is read: a
 * manifest breaking a promise is refused as one this does not read, before any generator takes it
 * apart, and is not a model a host cannot be given.
 */
class AManifestIsReadAsTheDriverPromisesItTest {

    /** Two modules each holding a list of values of a type of its own. */
    private static final String TWO_MODULES_OF_LISTS = """
            module shop exposing ( Item, Cart )

            data Item = { n: Int }
            data Cart = { items: List<Item> }
            """;

    private static final String SECOND_MODULE_OF_LISTS = """
            module stock exposing ( Part, Bin )

            data Part = { n: Int }
            data Bin = { parts: List<Part> }
            """;

    /** A published behavior depending on one its module keeps, which depends on one a host implements. */
    private static final String CONSTRUCTED = """
            module demo exposing ( Price, outer )

            data Price = Int

            behavior listed : () -> Price

            behavior adjusted : () -> Price
                depends on listed
            let adjusted (listed) = listed()

            behavior outer : () -> Price
                depends on adjusted
            let outer (adjusted) = adjusted()
            """;

    /** A behavior answering a union with an `Int` among its cases, and an injection answering one. */
    private static final String CARRYING = """
            module owing exposing ( Free, quantityOf, doubled )

            data Free

            behavior quantityOf : (paid: Int) -> Int | Free
            let quantityOf (paid) = if paid > 0 then paid else Free

            behavior chooseQuantity : (paid: Int) -> Int | Free

            behavior doubled : (paid: Int) -> Int
                depends on chooseQuantity
            let doubled (paid, chooseQuantity) = match chooseQuantity(paid) with
                | Int as n -> n * 2
                | Free -> 0
            """;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Reads the library's manifest after {@code changing} the whole of it. */
    private static Manifest readWholeAfter(Path into, NativeCompiler.Surface library,
                                           Consumer<ObjectNode> changing) throws Exception {
        ObjectNode manifest = (ObjectNode) JSON.readTree(library.manifest().toFile());
        changing.accept(manifest);
        Path changed = into.resolve("changed.json");
        Files.writeString(changed, JSON.writeValueAsString(manifest), StandardCharsets.UTF_8);
        return ManifestReader.read(changed);
    }

    /** The behavior named {@code name} of {@code module}. */
    private static ObjectNode behavior(ObjectNode module, String name) {
        for (JsonNode it : module.get("behaviors")) {
            if (it.get("name").stringValue().equals(name)) {
                return (ObjectNode) it;
            }
        }
        throw new IllegalArgumentException("no behavior " + name);
    }

    /**
     * What a build of {@code sources} writes for a binding, once for the class in a directory of
     * its own, linking nothing: no test changes it, and each case writes what it changes into its
     * own directory.
     */
    private static Fixture<NativeCompiler.Surface> library(String... sources) {
        return Checked.fixture(sources).map(program -> NativeCompiler.surface(program,
                souther.nativecode.Fixture.directory("manifest")));
    }

    private static final Fixture<NativeCompiler.Surface> CONSTRUCTED_BUILT = library(CONSTRUCTED);

    private static final Fixture<NativeCompiler.Surface> LISTS_BUILT =
            library(TWO_MODULES_OF_LISTS, SECOND_MODULE_OF_LISTS);

    private static final Fixture<NativeCompiler.Surface> CARRYING_BUILT = library(CARRYING);

    /** Reads the library's manifest after {@code changing} the module named {@code module}. */
    private static Manifest readAfter(Path into, NativeCompiler.Surface library, String module,
                                      Consumer<ObjectNode> changing) throws Exception {
        JsonNode manifest = JSON.readTree(library.manifest().toFile());
        for (JsonNode it : manifest.get("modules")) {
            if (it.get("name").stringValue().equals(module)) {
                changing.accept((ObjectNode) it);
            }
        }
        Path changed = into.resolve("changed.json");
        Files.writeString(changed, JSON.writeValueAsString(manifest), StandardCharsets.UTF_8);
        return ManifestReader.read(changed);
    }

    /**
     * What the driver writes is read, the cases a host makes and reads through the runtime among
     * it; the runtime's other functions are the ABI generation's, and in no manifest.
     */
    @Test
    void theManifestTheDriverWroteIsRead() throws Exception {
        Manifest read = ManifestReader.read(CONSTRUCTED_BUILT.get().manifest());

        assertThat(read.cases()).extracting(it -> it.make().name()).contains("souther_case_int_make");
        assertThat(read.modules()).extracting(Manifest.Module::name).containsExactly("demo");
    }

    /**
     * A manifest of a version this was not written for is refused as that, and not as whichever
     * member moved since: version 3, as the driver wrote it, said what a behavior answers as a
     * type.
     */
    @Test
    void aManifestOfAnotherVersionIsRefusedByItsVersion() {
        Path earlier = Path.of("src", "test", "resources", "souther", "bindings",
                "interface-v3.json");

        assertThatThrownBy(() -> ManifestReader.read(earlier))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is version 3 of souther-native-interface for ABI generation"
                        + " 3, and this generator reads version 16")
                .hasMessageNotContaining("answers");
    }

    /**
     * What constructing a behavior requires is closed: a construction naming what nothing in the
     * manifest constructs or asks a host to implement is one a host would find out about at a call,
     * as something no binding can build.
     */
    @Test
    void aConstructionRequiringWhatNothingConstructsIsRefused(@TempDir Path into)
            throws Exception {
        NativeCompiler.Surface library = CONSTRUCTED_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "demo",
                module -> ((ArrayNode) module.get("injections")).removeAll()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("requires demo.listed, which nothing in it constructs");
    }

    /**
     * Every list a module says is held to what a list of its element is built and read through,
     * whether or not a generator goes on to use it.
     */
    @Test
    void aListAModuleSaysOtherThanAListIsRefused(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = LISTS_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "stock", module -> {
            ObjectNode at = (ObjectNode) module.get("lists").get(0).get("read").get("at");
            ((ArrayNode) at.get("takes")).remove(2);
        }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("souther" + ManifestReader.ABI + "_m_stock_l_value_at");
    }

    /**
     * How a case no declaration names is made and read is said for every such case a host crosses,
     * wherever the manifest names it, and not only where a behavior answers it: here what a host
     * implements answers the `Int`, and no behavior does. A manifest leaving it out is refused as
     * incomplete, and not read as a union a host's language cannot hold.
     */
    @Test
    void aCaseAHostCrossesCarriedWithNothingToMakeItIsRefused(@TempDir Path into)
            throws Exception {
        NativeCompiler.Surface library = CARRYING_BUILT.get();

        assertThatThrownBy(() -> readWholeAfter(into, library, manifest -> {
            ArrayNode cases = (ArrayNode) manifest.get("cases");
            for (int at = cases.size() - 1; at >= 0; at--) {
                if (cases.get(at).get("case").get("name").stringValue().equals("Int")) {
                    cases.remove(at);
                }
            }
            ArrayNode behaviors = (ArrayNode) manifest.get("modules").get(0).get("behaviors");
            for (int at = behaviors.size() - 1; at >= 0; at--) {
                if (behaviors.get(at).get("name").stringValue().equals("quantityOf")) {
                    behaviors.remove(at);
                }
            }
        }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("hands across Primitive[primitive=INT], and nothing of how a value"
                        + " of it is made or read");
    }

    /**
     * An answer that is a union says what tells its cases apart, and that is there exactly where
     * the behavior can be called; a set of cases is never empty. A manifest breaking any of these
     * is refused, and not read as a behavior a host cannot be handed the answer of.
     */
    @Test
    void aUnionAnswerIsSaidWholeOrTheManifestIsRefused(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = CARRYING_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "owing",
                module -> ((ObjectNode) behavior(module, "quantityOf").get("answers"))
                        .putNull("union")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("says nothing of its cases");
        assertThatThrownBy(() -> readAfter(into, library, "owing",
                module -> ((ObjectNode) behavior(module, "quantityOf").get("answers").get("union"))
                        .putNull("case")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("its answer's case is told no way");
        assertThatThrownBy(() -> readAfter(into, library, "owing",
                module -> ((ArrayNode) behavior(module, "quantityOf").get("answers").get("union")
                        .get("cases")).removeAll()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("with no case in it");
    }

    /**
     * Every case of a sum is a declaration, as the language says (E1020): a manifest saying a sum
     * has a primitive among its cases describes what no program is, and is refused rather than
     * handed to a generator to find a way to read.
     */
    private static final Fixture<NativeCompiler.Surface> SETTLED = library("""
                module settled exposing ( Free, Paid, Settled )

                data Free
                data Paid = { amount: Int }
                data Settled = Free | Paid
                """);

    @Test
    void aSumWhoseCaseIsNoDeclarationIsRefused(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = SETTLED.get();

        assertThatThrownBy(() -> readAfter(into, library, "settled", module -> {
            for (JsonNode declaration : module.get("declarations")) {
                if (declaration.get("kind").stringValue().equals("sum")) {
                    ((ArrayNode) declaration.get("cases")).set(0,
                            JSON.readTree("{\"kind\": \"primitive\", \"name\": \"Int\"}"));
                }
            }
        }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is not a manifest this generator reads");
    }

    /**
     * A list is reached the way it crosses: a cart's items are handed over to its constructor and
     * handed back by its reader, so the manifest has to say what builds such a list as well as what
     * reads one, and saying only the one is refused.
     */
    @Test
    void aListHandedOverWithNothingToBuildItThroughIsRefused(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = LISTS_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "shop",
                module -> ((ObjectNode) module.get("lists").get(0)).putNull("construct")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("says nothing to build one through");
        assertThatThrownBy(() -> readAfter(into, library, "shop",
                module -> ((ObjectNode) module.get("lists").get(0)).putNull("read")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("says nothing to read one through");
    }

    /** One element twice in a module is two things said of one list. */
    @Test
    void aListOfOneElementSaidTwiceIsRefused(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = LISTS_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "shop", module -> {
            ArrayNode lists = (ArrayNode) module.get("lists");
            lists.add(lists.get(0).deepCopy());
        }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("module `shop` says two lists of");
    }

    private static final Manifest.Shape VALUES = new Manifest.Shape.Leaf(Manifest.Word.VALUE);

    private static Manifest.ListCrossing listOf(Manifest.Shape element, String name) {
        List<Manifest.Parameter> built = new ArrayList<>(
                List.of(Manifest.Parameter.given(Manifest.Word.COUNT)));
        element.words().forEach(word -> built.add(Manifest.Parameter.slice(word)));
        built.add(Manifest.Parameter.room(Manifest.Word.LIST));
        List<Manifest.Parameter> at = new ArrayList<>(List.of(
                Manifest.Parameter.given(Manifest.Word.LIST),
                Manifest.Parameter.given(Manifest.Word.COUNT)));
        element.words().forEach(word -> at.add(Manifest.Parameter.room(word)));
        return new Manifest.ListCrossing(element,
                new Manifest.Function(name + "_construct", built, Manifest.Word.BOOL),
                new Manifest.ListRead(new Manifest.Function(name + "_length",
                        List.of(Manifest.Parameter.given(Manifest.Word.LIST)), Manifest.Word.COUNT),
                        new Manifest.Function(name + "_at", at, Manifest.Word.BOOL)));
    }

    private static Manifest.Module moduleOf(List<Manifest.ListCrossing> lists) {
        return new Manifest.Module("m", List.of(), List.of(), List.of(), List.of(), List.of(), lists,
                List.of());
    }

    /**
     * A part of a manifest holds what the driver promises of it however it is made, and not only
     * where a manifest is read: a generator handed a module is handed one that keeps its promises.
     */
    @Test
    void aPartOfAManifestIsNotMadeBreakingAPromise() {
        Manifest.ListCrossing values = listOf(VALUES, "values");

        assertThatThrownBy(() -> new Manifest.ListCrossing(
                new Manifest.Shape.Option(new Manifest.Shape.Leaf(Manifest.Word.INT)),
                values.construct(), values.read()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("values_construct");
        assertThatThrownBy(() -> moduleOf(List.of(values, listOf(VALUES, "again"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("module `m` says two lists of");
    }

    /**
     * Which word a value crosses as is the driver's to say, and is read as it says it, whatever the
     * type: a member of a pair said to be a `Date` where it crosses as a whole number, as a later
     * driver may say, is read as a date crossing as that word, and not held to how any type
     * crosses today.
     */
    @Test
    void aWordIsReadAsTheDriverSaysItWhateverTheType(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = SHAPED_BUILT.get();

        Manifest read = readAfter(into, library, "shaped", module -> {
            ObjectNode pair = (ObjectNode) named(module.get("values"), "pair");
            ((ArrayNode) pair.get("type").get("of")).set(0,
                    JSON.readTree("{\"kind\": \"primitive\", \"name\": \"Date\"}"));
        });

        Manifest.PublishedValue pair = read.modules().getFirst().values().stream()
                .filter(it -> it.name().equals("pair")).findFirst().orElseThrow();
        Manifest.Call answered = (Manifest.Call) pair.read().available();
        assertThat(((ValueCrossing.Tuple) answered.crossings().answers()).members().getFirst())
                .isEqualTo(new ValueCrossing.Primitive(
                        new Manifest.Type.Primitive(Manifest.Primitive.DATE), Manifest.Word.INT));
    }

    /**
     * A shape is what a value of its type is taken apart into, and the command pairs the two once,
     * as it reads them: a `Date` said to cross as a product of two words is no value of a `Date`
     * at all, and the manifest is refused rather than handed to a generator to pair its own way.
     */
    @Test
    void aShapeNoValueOfItsTypeIsIsRefused(@TempDir Path into) throws Exception {
        NativeCompiler.Surface library = SHAPED_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "shaped", module -> {
            ObjectNode pair = (ObjectNode) named(module.get("values"), "pair");
            pair.set("type", JSON.readTree("{\"kind\": \"primitive\", \"name\": \"Date\"}"));
        }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("module `shaped` says")
                .hasMessageContaining("which no value of it is");
    }

    private static JsonNode named(JsonNode all, String name) {
        for (JsonNode it : all) {
            if (it.get("name").stringValue().equals(name)) {
                return it;
            }
        }
        throw new IllegalArgumentException("nothing named " + name);
    }

    /**
     * A list a module hands across is one it says the functions of: one handed across with
     * nothing to build it through is one no host can reach.
     */
    @Test
    void aListHandedAcrossWithNothingToBuildItThroughIsRefused(@TempDir Path into)
            throws Exception {
        NativeCompiler.Surface library = SHAPED_BUILT.get();

        assertThatThrownBy(() -> readAfter(into, library, "shaped",
                module -> ((ArrayNode) module.get("lists")).removeAll()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("module `shaped` hands a list of");
    }

    private static final Fixture<NativeCompiler.Surface> FUNCTIONS = Fixture.of(() ->
            Documents.surface(Documents.FUNCTIONS,
                    souther.nativecode.Fixture.directory("functions").resolve("native")));

    /**
     * A function value a module hands across is one it says the functions of, as a list is: one
     * handed across with nothing to call it through is one no host can reach.
     */
    @Test
    void aFunctionValueHandedAcrossWithNothingToCallItThroughIsRefused(@TempDir Path into)
            throws Exception {
        NativeCompiler.Surface library = FUNCTIONS.get();

        assertThat(ManifestReader.read(library.manifest()).modules().getFirst().functions())
                .isNotEmpty();
        assertThatThrownBy(() -> readAfter(into, library, "m",
                module -> ((ArrayNode) module.get("functions")).remove(0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("module `m` hands a function of");
    }

    /**
     * A value nothing reaches is read as that: the model still has it, and a generator knows it is
     * there. Why, which the driver writes, is read strictly and kept by nothing a generator is
     * handed.
     */
    @Test
    void aValueNothingReachesIsReadAsThat() throws Exception {
        Manifest read = ManifestReader.read(SHAPED_BUILT.get().manifest());

        Manifest.PublishedValue either = read.modules().getFirst().values().stream()
                .filter(it -> it.name().equals("either")).findFirst().orElseThrow();
        assertThat(either.read()).isEqualTo(new Manifest.Reach.Unavailable<>());
    }

    /** A tuple, a list of tuples, and a union a host would be handed with nothing to say which case it is. */
    private static final String SHAPED = """
            module shaped exposing ( Free, pair, pairs, either )

            data Free

            let pair: (Int, Bool) = (3, true)

            let pairs = [(1, true)]

            let either: Int | Free = Free
            """;

    private static final Fixture<NativeCompiler.Surface> SHAPED_BUILT = library(SHAPED);

    /** What a module was made of is copied, so changing it afterwards changes nothing it holds. */
    @Test
    void aModuleHoldsWhatItWasMadeOfAndNotTheListItWasHanded() {
        List<Manifest.ListCrossing> handed = new ArrayList<>(List.of(listOf(VALUES, "values")));
        Manifest.Module module = moduleOf(handed);

        handed.add(listOf(VALUES, "again"));

        assertThat(module.lists()).hasSize(1);
    }
}
