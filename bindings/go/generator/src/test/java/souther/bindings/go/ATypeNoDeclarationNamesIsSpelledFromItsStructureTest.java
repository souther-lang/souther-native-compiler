package souther.bindings.go;

import org.junit.jupiter.api.Test;
import souther.bindings.Manifest;
import souther.bindings.Manifest.Case;
import souther.bindings.Manifest.Type;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The name of a type no declaration names is a function of the type and the module that says it,
 * and of nothing else: the same type is the same name whatever else the model declares, and two
 * types are two names, however the names inside them are spelled. The pairs here are the ones a
 * spelling that only joined the names would make one.
 */
class ATypeNoDeclarationNamesIsSpelledFromItsStructureTest {

    private static final Type INT = new Type.Primitive(Manifest.Primitive.INT);

    private static Type declared(String name) {
        return new Type.Declared("m", name);
    }

    private static Type union(String... members) {
        return new Type.Union(List.<Case>copyOf(java.util.Arrays.stream(members)
                .map(it -> new Case.Declared("m", it)).toList()));
    }

    private static Type function(Type answers, Type... takes) {
        return new Type.Function(List.of(takes), answers);
    }

    @Test
    void theSpellingReadsAsItsParts() {
        assertThat(Structure.of("m", union("Owed", "Settled"))).isEqualTo("OneOf2_4Owed_7Settled");
        assertThat(Structure.of("m", function(INT, INT))).isEqualTo("Fn1_Int_Int");
        assertThat(Structure.of("m", new Type.ListOf(new Type.Declared("other.sub", "Price"))))
                .isEqualTo("List_In2_5other_3sub_5Price");
    }

    @Test
    void twoTypesAreNeverOneName() {
        Map<String, Type> names = new LinkedHashMap<>();
        List<Type> types = List.of(
                // What joining the members with a word made one.
                union("A", "BOrC"), union("AOrB", "C"), union("A", "B", "C"),
                function(INT, declared("AAndB")), function(INT, declared("A"), declared("B")),
                function(function(INT, INT), INT), function(INT, function(INT, INT)),
                function(INT, INT, INT), function(INT),
                // A declared name with the marks of the spelling in it.
                declared("A"), declared("A_"), declared("A_1B"), declared("A1"), declared("A11"),
                union("A_1B", "C"), union("A", "B_1C"), union("A1", "B"), union("A", "B1B"),
                declared("Int"), INT, declared("OneOf2_1A_1B"), union("A", "B"),
                declared("List_Int"), new Type.ListOf(INT), new Type.SetOf(INT),
                new Type.Option(INT), new Type.Option(new Type.ListOf(INT)),
                new Type.ListOf(new Type.Option(INT)),
                new Type.MapOf(INT, new Type.ListOf(INT)), new Type.MapOf(new Type.ListOf(INT), INT),
                new Type.Tuple(List.of(INT, INT)), new Type.Tuple(List.of(INT, INT, INT)),
                new Type.Tuple(List.of(new Type.Tuple(List.of(INT, INT)), INT)),
                new Type.Tuple(List.of(INT, new Type.Tuple(List.of(INT, INT)))),
                // One name in two modules, and a module whose parts join to another's.
                new Type.Declared("n", "A"), new Type.Declared("n.o", "A"),
                new Type.Declared("n_o", "A"), new Type.Declared("n", "o_A"),
                new Type.Union(List.of(new Case.Declared("m", "A"), new Case.Declared("n", "A"))),
                new Type.Union(List.of(new Case.Declared("n", "A"), new Case.Declared("n", "A"))),
                new Type.Union(List.of(new Case.Primitive(Manifest.Primitive.INT),
                        new Case.Declared("m", "A"))),
                new Type.Union(List.of(new Case.Language("None"), new Case.Declared("m", "A"))),
                new Type.Union(List.of(new Case.Declared("m", "None"), new Case.Declared("m", "A"))));
        for (Type type : types) {
            Type before = names.put(Structure.of("m", type), type);
            assertThat(before).as("what is also %s", Structure.of("m", type)).isNull();
        }
    }

    @Test
    void theNameIsOfTheTypeAndTheModuleThatSaysIt() {
        Type type = function(union("Owed", "Settled"), new Type.ListOf(declared("Order")));

        assertThat(Structure.of("m", type)).isEqualTo(Structure.of("m",
                function(union("Owed", "Settled"), new Type.ListOf(declared("Order")))));
        assertThat(Structure.of("n", type)).isNotEqualTo(Structure.of("m", type));
    }
}
