package souther.bindings.go;

import souther.bindings.Manifest.Declaration;

/**
 * A declared type, and where the binding writes it.
 *
 * @param module     the module of the model it is declared in
 * @param importPath the import path of the package that module is written as
 * @param name       what the package that defines it calls it
 * @param offered    what a host is offered it by, in the package of its module
 */
record Declared(String module, Declaration declaration, String importPath, String name,
                String offered) {

    /** The handle {@code value} holds, asked of the package that defines the type. */
    String ref(Body.Imports imports, String value) {
        return imports.module(importPath) + "Ref_" + name + "(" + value + ")";
    }

    /** A value of the type holding {@code ref}, made by the package that defines the type. */
    String of(Body.Imports imports, String ref) {
        return imports.module(importPath) + "Of_" + name + "(" + ref + ")";
    }

    String key() {
        return module + "." + declaration.name();
    }
}
