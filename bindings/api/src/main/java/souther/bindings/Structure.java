package souther.bindings;

import souther.bindings.Manifest.Case;
import souther.bindings.Manifest.Type;

import java.util.List;

/**
 * A type as a name spelled from its structure, for a type no declaration names. Each part is
 * delimited, so the spelling reads back to one type and two types never come to one name: a
 * declared name is written after its length, a word of the spelling begins with a letter and a
 * declared name with a digit, and what has parts says how many where the number is not fixed.
 * Every binding spells such a type this way, so what a type is called does not turn on the
 * language a host is written in.
 *
 * <pre>
 * Owed | Settled            OneOf2_4Owed_7Settled
 * (Int) -> Int              Fn1_Int_Int
 * List&lt;other.sub.Price&gt;     List_In2_5other_3sub_5Price
 * </pre>
 */
public final class Structure {

    private Structure() {
    }

    /** {@code type} as {@code module} says it: a type declared there is written without its module. */
    public static String of(String module, Type type) {
        return switch (type) {
            case Type.Primitive it -> it.primitive().spelt();
            case Type.Declared it -> declared(module, it.module(), it.name());
            case Type.Union it -> "OneOf" + it.cases().size() + each(it.cases().stream()
                    .map(of -> of(module, of)).toList());
            case Type.Option it -> "Option_" + of(module, it.of());
            case Type.Tuple it -> "Tuple" + it.of().size() + each(module, it.of());
            case Type.Function it -> "Fn" + it.takes().size() + each(module, it.takes()) + "_"
                    + of(module, it.answers());
            case Type.ListOf it -> "List_" + of(module, it.of());
            case Type.SetOf it -> "Set_" + of(module, it.of());
            case Type.MapOf it -> "Map_" + of(module, it.key()) + "_" + of(module, it.value());
            case Type.Never it -> "Never";
            case Type.Nothing it -> "Nothing";
        };
    }

    private static String of(String module, Case of) {
        return switch (of) {
            case Case.Declared it -> declared(module, it.module(), it.name());
            case Case.Primitive it -> it.primitive().spelt();
            case Case.Language it -> "The" + counted(it.name());
        };
    }

    private static String declared(String from, String module, String name) {
        if (module.equals(from)) {
            return counted(name);
        }
        String[] parts = module.split("\\.", -1);
        StringBuilder out = new StringBuilder("In").append(parts.length);
        for (String part : parts) {
            out.append("_").append(counted(part));
        }
        return out.append("_").append(counted(name)).toString();
    }

    /** {@code name} after the number of characters it has, which says where it ends. */
    public static String counted(String name) {
        return name.length() + name;
    }

    private static String each(String module, List<Type> types) {
        return each(types.stream().map(it -> of(module, it)).toList());
    }

    private static String each(List<String> parts) {
        StringBuilder out = new StringBuilder();
        parts.forEach(part -> out.append("_").append(part));
        return out.toString();
    }
}
