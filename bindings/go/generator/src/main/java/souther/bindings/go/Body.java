package souther.bindings.go;

import souther.bindings.Manifest.Function;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BinaryOperator;

/**
 * The statements of one Go function as they are written, and the imports the file they are in
 * has to have for them.
 */
final class Body {

    /**
     * The imports of one generated file: each is noted where the code that needs it is written, so
     * that a file has exactly the imports it uses, which Go holds it to.
     */
    static final class Imports {

        static final String RAOH = "github.com/raoh-project/raoh-go";

        private final String runs;
        private boolean unsafe;
        private boolean souther;
        private boolean lib;
        private boolean raoh;
        private final Map<String, String> modules = new LinkedHashMap<>();
        private final String own;
        private final BinaryOperator<List<String>> offered;

        /**
         * @param runs the import path of the package this file names the binding's run, and what
         *             is made in one, by: the binding's own package for what a host imports,
         *             and the package those are defined in for what no host does
         * @param own  the import path of the package this file is in
         */
        Imports(String runs, String own) {
            this(runs, own, (defined, none) -> defined);
        }

        /**
         * @param offered the package and the name a file names a type by, given the package that
         *                defines it and its name there: what a host is offered it by, in a file a
         *                host reads
         */
        Imports(String runs, String own, BinaryOperator<List<String>> offered) {
            this.runs = runs;
            this.own = own;
            this.offered = offered;
        }

        String unsafe() {
            unsafe = true;
            return "unsafe";
        }

        /** The import paths of the packages of the binding this file imports. */
        java.util.Set<String> modulePaths() {
            return java.util.Collections.unmodifiableSet(modules.keySet());
        }

        String souther() {
            souther = true;
            return "souther";
        }

        String lib() {
            lib = true;
            return "lib";
        }

        String raoh() {
            raoh = true;
            return "raoh";
        }

        /** How this file names a package of the binding: unqualified where it is this one. */
        String module(String importPath) {
            if (importPath.equals(own)) {
                return "";
            }
            return modules.computeIfAbsent(importPath, it -> GoNames.MODULE_ALIAS + modules.size()) + ".";
        }

        /** How this file names the type the package {@code importPath} defines as {@code name}. */
        String named(String importPath, String name) {
            List<String> by = offered.apply(List.of(importPath, name), List.of());
            return module(by.get(0)) + by.get(1);
        }

        /** The import declarations, and nothing where the file imports nothing. */
        String written() {
            StringBuilder out = new StringBuilder();
            // Each group in the order of its paths, as gofmt writes one.
            TreeMap<String, String> others = new TreeMap<>();
            if (souther) {
                String runtime = RuntimeModule.the().path();
                others.put(runtime, "\tsouther \"" + runtime + "\"\n");
            }
            if (lib) {
                others.put(runs, "\tlib \"" + runs + "\"\n");
            }
            if (raoh) {
                others.put(RAOH, "\t\"" + RAOH + "\"\n");
            }
            modules.forEach((path, alias) -> others.put(path, "\t" + alias + " \"" + path + "\"\n"));
            if (!unsafe && others.isEmpty()) {
                return "";
            }
            out.append("import (\n");
            if (unsafe) {
                out.append("\t\"unsafe\"\n");
            }
            if (unsafe && !others.isEmpty()) {
                out.append("\n");
            }
            others.values().forEach(out::append);
            return out.append(")\n").toString();
        }
    }

    /** What calls a function of the library through its address: the C shim of it, noted to be written. */
    interface Shims {
        String call(Function function);
    }

    private final StringBuilder out = new StringBuilder();
    private int depth;

    final Imports imports;
    private final Shims shims;
    final Names names;

    /** The Go expression of the run the function works in. */
    final String run;

    /** The statement that ends the function with the failure {@code err} holds. */
    final String fail;

    Body(Imports imports, Shims shims, Names names, String run, String fail, int depth) {
        this.imports = imports;
        this.shims = shims;
        this.names = names;
        this.run = run;
        this.fail = fail;
        this.depth = depth;
    }

    /** One statement, indented. */
    Body line(String statement) {
        out.append("\t".repeat(depth)).append(statement).append("\n");
        return this;
    }

    /** Statements already written at the depth they belong at, as they are. */
    Body raw(String written) {
        out.append(written);
        return this;
    }

    /** A block's head, and what is written until {@link #close} is inside it. */
    Body open(String head) {
        line(head + " {");
        depth++;
        return this;
    }

    Body close() {
        depth--;
        return line("}");
    }

    /** A label of the switch this is inside, as gofmt writes it: level with the switch. */
    Body label(String head) {
        depth--;
        line(head);
        depth++;
        return this;
    }

    /**
     * The call of {@code function}, a Go expression, which is made here and not through {@code
     * souther.Call}: what the library answers is a number or an address and no status, and it is
     * made in the run the function works in.
     */
    String call(Function function, List<String> arguments) {
        List<String> handed = new java.util.ArrayList<>(List.of(run + ".Library().Symbol(\""
                + function.name() + "\")"));
        handed.addAll(arguments);
        return shims.call(function) + "(" + String.join(", ", handed) + ")";
    }

    /** A name no other of this function has ({@link Names#temp}). */
    String temp(String base) {
        return names.temp(base);
    }

    /** What this function calls the error it checks: a name of its own, however the model names things. */
    String err() {
        return names.fixed("err");
    }

    /** {@code if err != nil { fail }}. */
    Body checked() {
        return open("if " + err() + " != nil").line(fail).close();
    }

    @Override
    public String toString() {
        return out.toString();
    }
}
