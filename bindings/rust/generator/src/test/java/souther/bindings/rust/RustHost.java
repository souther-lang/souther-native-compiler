package souther.bindings.rust;

import souther.bindings.BindingInput;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.ManifestReader;
import souther.nativecode.NativeCompiler;
import souther.nativecode.Generated;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import souther.nativecode.Repository;

/**
 * The Rust half of {@link HostSuite}: a host is a module of one crate {@code hosts}, depending on
 * the bindings generated from the manifests of the libraries its test built, as an application
 * would depend on them, with the runtime crate this repository holds patched in for the one a
 * registry would have.
 *
 * <p>What a host prints is what a test compares. What Cargo and rustc say go apart from it, and a
 * build saying anything there fails: a warning in what a binding wrote, or in a host, is a
 * failure, since a binding a host cannot build without warnings is one it builds with
 * {@code -D warnings} at its peril.
 *
 * <p>A host that must not build is not one of the program's, which would then not build at all.
 * A test asks Cargo for it on its own ({@link #refused}), and holds what rustc said.
 */
final class RustHost extends HostSuite {

    /** Where the runtime crate stands. */
    static final Path RUNTIME = Repository.file("bindings", "rust", "runtime").toAbsolutePath();

    /**
     * Where every host is built: the runtime's own target. Within a run, what a host shares with
     * the runtime (the runtime itself, Raoh and what those depend on) is built once, by whichever
     * of the runtime's tests and the hosts gets to it first. Between runs, CI's cache of that
     * target keeps the dependencies and not the runtime: rust-cache drops a workspace's own crates
     * and whatever else is not one of its dependencies, the hosts among them.
     *
     * <p>Builds into it take no lock of their own. The program is built before any test runs, and
     * a test runs a copy of it, which no later build writes over. A refused host is a crate
     * {@code host} in a workspace laid out as every other refused one is, and Cargo tells crates
     * apart by their path from the workspace's root, so two of them are one crate to Cargo; but
     * Cargo holds its lock on the target while it builds, which is all a refusal does, and a build
     * that fails records no fingerprint a later one could take as fresh.
     */
    private static final Path TARGET = RUNTIME.resolve("target");

    /** The hosts the tests here declare, each built into one program ({@link HostSuite}). */
    static final RustHost HOSTS = new RustHost();

    private RustHost() {
    }

    @Override
    protected void generate(BindingInput input, Path into, String name) throws IOException {
        RustBindings.generate(input, into, name);
    }

    @Override
    protected void check(Path root) throws IOException {
        Generated binding = Generated.of(root);
        handsOverOnlyWhatItChecks(binding);
        exposesNoNativeWord(binding);
        reservesEveryRootName(binding);
        holdsNoCodeBesideAModelsName(binding);
    }

    /**
     * One workspace of every generated crate and a crate {@code hosts} with a module for each host,
     * its main moved in and made public, and a main that calls the one {@link HostSuite#SCENARIO}
     * names. Every generated crate passes Clippy with every warning an error, and the program is
     * built, at once.
     */
    @Override
    protected Path build(Path into, List<Host> hosts) throws IOException, InterruptedException {
        Path program = into.resolve("hosts");
        Files.createDirectories(program.resolve("src"));
        StringBuilder members = new StringBuilder("\"hosts\"");
        StringBuilder dependencies = new StringBuilder();
        StringBuilder modules = new StringBuilder();
        StringBuilder arms = new StringBuilder();
        List<String> clippy = new ArrayList<>(List.of("clippy", "--quiet", "--manifest-path",
                into.resolve("Cargo.toml").toString()));
        for (Host host : hosts) {
            for (Written binding : host.bindings()) {
                members.append(", \"").append(toml(into.relativize(binding.root()))).append("\"");
                dependencies.append(binding.name()).append(" = { path = \"")
                        .append(toml(binding.root())).append("\" }\n");
                clippy.addAll(List.of("-p", binding.name()));
            }
            Files.writeString(program.resolve("src").resolve(host.name() + ".rs"), moved(host),
                    StandardCharsets.UTF_8);
            modules.append("mod ").append(host.name()).append(";\n");
            arms.append("        Ok(\"").append(host.name()).append("\") => ")
                    .append(host.name()).append("::main(),\n");
        }
        Files.writeString(into.resolve("Cargo.toml"), """
                [workspace]
                resolver = "3"
                members = [%s]

                [patch.crates-io]
                souther-binding-runtime = { path = "%s" }
                """.formatted(members, toml(RUNTIME)), StandardCharsets.UTF_8);
        Files.writeString(program.resolve("Cargo.toml"), """
                [package]
                name = "hosts"
                version = "0.0.0"
                edition = "2024"
                publish = false

                [dependencies]
                %s""".formatted(dependencies), StandardCharsets.UTF_8);
        Files.writeString(program.resolve("src").resolve("main.rs"), """
                %s
                fn main() {
                    match std::env::var("%s").as_deref() {
                %s        named => {
                            eprintln!("no host is named {named:?}");
                            std::process::exit(2);
                        }
                    }
                }
                """.formatted(modules, SCENARIO, arms), StandardCharsets.UTF_8);
        clippy.addAll(List.of("--", "-D", "warnings"));
        cargo(clippy);
        cargo(List.of("build", "--quiet", "--manifest-path", into.resolve("Cargo.toml").toString(),
                "-p", "hosts"));
        Path built = into.resolve("hosts.bin");
        Files.copy(TARGET.resolve("debug").resolve("hosts"), built);
        return built;
    }

    /** A host's main as a module of its own named for the host, whose public {@code main} it is. */
    private static String moved(Host host) {
        java.util.regex.Matcher main =
                java.util.regex.Pattern.compile("(?m)^fn main\\(\\) \\{$").matcher(host.main());
        if (!main.find()) {
            throw new AssertionError("host " + host.name() + " has no main");
        }
        return host.main().substring(0, main.start()) + "pub " + host.main().substring(main.start());
    }

    /** The binding of {@code library} generated into {@code into} as the crate {@code crate}. */
    static Generated generated(TestLibrary library, Path into, String crate)
            throws IOException {
        return generated(library.bindingInput(), into, crate);
    }

    /** What the generator writes from {@code input}, which may be no library's: nothing loads it. */
    static Generated generated(BindingInput input, Path into, String crate)
            throws IOException {
        Files.createDirectories(into);
        RustBindings.generate(input, into, crate);
        return Generated.of(into);
    }

    /**
     * From a library the compiler built from a document no checked program writes, which is nothing
     * the testkit builds.
     */
    static Generated generated(NativeCompiler.Surface library, Path into, String crate)
            throws IOException {
        Files.createDirectories(into);
        RustBindings.generate(ManifestReader.input(library.manifest(),
                library.declarations()), into, crate);
        return Generated.of(into);
    }

    /** Where a function of the generated crate starts. */
    private static final java.util.regex.Pattern FUNCTION = java.util.regex.Pattern.compile(
            "(?m)^\\s*(?:pub(?:\\(crate\\))? )?(?:unsafe )?(?:extern \"C\" )?fn ");

    /**
     * Refuses a generated function that calls into the library and reaches a value's address
     * through what reads a value ({@code own()}): what a computation is handed goes through what
     * checks the runtime that made it ({@code word_in}), and a function doing both is one that
     * could hand over what it read without the check. Held here, on every crate a test generates,
     * so that the generator cannot come to write one without a test saying so.
     */
    private static void handsOverOnlyWhatItChecks(Generated binding)
            throws IOException {
        for (Path file : binding.files()) {
            if (!file.toString().endsWith(".rs")) {
                continue;
            }
            String written = Files.readString(file, StandardCharsets.UTF_8);
            java.util.regex.Matcher starts = FUNCTION.matcher(written);
            List<Integer> at = new ArrayList<>();
            while (starts.find()) {
                at.add(starts.start());
            }
            at.add(written.length());
            for (int one = 0; one + 1 < at.size(); one++) {
                String body = written.substring(at.get(one), at.get(one + 1));
                if (body.contains(".own()") && body.contains("run.call(")) {
                    throw new AssertionError(file + " calls into the library in a function that"
                            + " reads a value's address unchecked:\n" + body);
                }
            }
        }
    }

    /**
     * What a public item of the generated crate is written with: a line declaring one, up to where
     * its body or its fields begin. A native word or a handle the runtime made ({@code rt::Held},
     * {@code rt::Word}) written in one is a way for safe Rust to hold a native value under a type
     * that says nothing of what it is, and to put it under another: a value of one function type
     * in another's variant, an address of one type where a call reads another. What is public says
     * what a value is; the words stay in what is {@code pub(crate)} or hidden.
     */
    private static final java.util.regex.Pattern PUBLIC_ITEM = java.util.regex.Pattern.compile(
            "(?m)^(?<attributes>(?:\\s*#\\[[^\\n]*\\]\\n)*)\\s*pub (?!\\(crate\\))(?<head>[^\\n{;]*)");

    /**
     * Refuses a public item of a generated crate that names {@code rt::Held} or {@code rt::Word}
     * and is not hidden from the documentation, which is where a name for what the crate itself
     * calls (a constructor the library answers through) is kept out of what a host is told of.
     */
    private static void exposesNoNativeWord(Generated binding) throws IOException {
        for (Path file : binding.files()) {
            if (!file.toString().endsWith(".rs")) {
                continue;
            }
            java.util.regex.Matcher item =
                    PUBLIC_ITEM.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (item.find()) {
                String head = item.group("head");
                boolean hidden = item.group("attributes").contains("doc(hidden)");
                if (!hidden && (head.contains("rt::Held") || head.contains("rt::Word"))) {
                    throw new AssertionError(file + " shows a native value in what a host reads: "
                            + item.group().strip());
                }
            }
        }
    }

    /** A name the root of a generated crate declares in the namespace its modules are in. */
    private static final java.util.regex.Pattern ROOT_ITEM = java.util.regex.Pattern.compile(
            "(?m)^(?<pub>pub )?(?:(?<kind>type|struct|enum|trait|union|mod) |extern crate \\w+ as )"
                    + "(?<name>\\w+)");

    /**
     * What the root of a generated crate offers that is not a module of the model's: a
     * {@code pub use} of a list, from the runtime and from the module that defines the library.
     */
    private static final java.util.regex.Pattern ROOT_USE = java.util.regex.Pattern.compile(
            "(?m)^pub use (?:::souther_binding_runtime|self::__library)::\\{(?<names>[^}]*)}");

    /**
     * What a scope holding a name of the model's is written of, line by line: a comment, an
     * attribute, a module declared, the runtime named as the places name it, a name offered from
     * where it is defined, and the two modules the generated places are under. Nothing that does
     * anything is among them, so no name a model chooses is read where generated code meant Rust's
     * own or the runtime's.
     */
    private static final java.util.regex.Pattern NO_CODE = java.util.regex.Pattern.compile(
            "|//.*|#!?\\[.*|\\)\\]|mod __\\w+;|extern crate souther_binding_runtime as __rt;"
                    + "|pub mod (behavior|data) \\{|\\}"
                    + "|pub use (::souther_binding_runtime::\\{|self::__library::\\{.*\\};"
                    + "|self::data::declared::(r#)?\\w+::Type as (r#)?\\w+;)|\\};");

    /** What a reader of a published value is written of, beside its signature: a path called. */
    private static final java.util.regex.Pattern READER = java.util.regex.Pattern.compile(
            "|///.*|pub fn (r#)?\\w+<'run>\\(run: &mut crate::Run<'run>\\) -> .* \\{"
                    + "|super::read::v\\d+\\(run\\)|\\}");

    /**
     * Refuses a generated crate with code in a scope that holds a name of the model's: the root,
     * where the top modules are; a module of the model's, where its types and child modules are;
     * and the module of its published values, where each reader may do no more than call a path.
     */
    private static void holdsNoCodeBesideAModelsName(Generated binding) throws IOException {
        for (Map.Entry<List<String>, String> module : modules(binding).entrySet()) {
            String file = "module `" + String.join("::", module.getKey()) + "`";
            boolean values = false;
            for (String line : module.getValue().lines().toList()) {
                if (line.equals("    pub mod values {")) {
                    values = true;
                } else if (values && line.equals("    }")) {
                    values = false;
                } else if (values && !READER.matcher(line.strip()).matches()) {
                    throw new AssertionError(file + " does more than call a path beside the names of"
                            + " the model's values: " + line);
                }
                if (!line.startsWith(" ") && !NO_CODE.matcher(line).matches()) {
                    throw new AssertionError(file + " has code in a scope that holds a name of the"
                            + " model's: " + line);
                }
            }
        }
    }

    /** Where a module of the model's begins: {@code behavior} and {@code data} are places. */
    private static final java.util.regex.Pattern MODULE = java.util.regex.Pattern.compile(
            "pub mod (?!(?:behavior|data) )(?<name>\\S+) \\{");

    /**
     * What each module of the model holds in a generated crate, by its path, the root's under the
     * empty one: the lines of its own scope and of the places in it, as far left as its own scope
     * is, without the modules under it.
     */
    static Map<List<String>, String> modules(Generated binding) throws IOException {
        Map<List<String>, StringBuilder> texts = new LinkedHashMap<>();
        List<String> at = new ArrayList<>();
        texts.put(List.of(), new StringBuilder());
        boolean place = false;
        for (String line : Files.readAllLines(binding.root().resolve("src").resolve("lib.rs"),
                StandardCharsets.UTF_8)) {
            String margin = "    ".repeat(at.size());
            String own = line.startsWith(margin) ? line.substring(margin.length()) : line;
            java.util.regex.Matcher begins = MODULE.matcher(own);
            if (!place && begins.matches()) {
                at.add(begins.group("name"));
                texts.put(List.copyOf(at), new StringBuilder());
                continue;
            }
            if (!place && !at.isEmpty() && line.equals("    ".repeat(at.size() - 1) + "}")) {
                at.removeLast();
                continue;
            }
            if (own.matches("pub mod (behavior|data) \\{")) {
                place = true;
            } else if (place && own.equals("}")) {
                place = false;
            }
            texts.get(at).append(own).append('\n');
        }
        Map<List<String>, String> modules = new LinkedHashMap<>();
        texts.forEach((path, text) -> modules.put(path, text.toString()));
        return modules;
    }

    /**
     * Refuses a name the root of a generated crate declares that {@link RustBindings#ROOT} does not
     * reserve and that does not begin with {@code __}, which begins no name of a model's: a top
     * module of a model named so passes the generator and fails in rustc. A {@code pub mod} alone
     * is the model's own, one of its top modules.
     */
    private static void reservesEveryRootName(Generated binding) throws IOException {
        Path lib = binding.root().resolve("src").resolve("lib.rs");
        String written = Files.readString(lib, StandardCharsets.UTF_8);
        List<String> declared = new ArrayList<>();
        java.util.regex.Matcher item = ROOT_ITEM.matcher(written);
        while (item.find()) {
            if (!(item.group("pub") != null && "mod".equals(item.group("kind")))) {
                declared.add(item.group("name"));
            }
        }
        java.util.regex.Matcher uses = ROOT_USE.matcher(written);
        int offered = 0;
        while (uses.find()) {
            offered++;
            for (String name : uses.group("names").split(",")) {
                if (!name.isBlank()) {
                    declared.add(name.strip());
                }
            }
        }
        if (offered != 2) {
            throw new AssertionError(lib + " offers what is its own in another form than this reads");
        }
        List<String> unreserved = declared.stream()
                .filter(it -> !RustBindings.ROOT.contains(it) && !it.startsWith("__")).toList();
        if (!unreserved.isEmpty()) {
            throw new AssertionError(lib + " declares at its root what no top module is kept from: "
                    + unreserved);
        }
    }

    /**
     * What rustc said of a host that must not build: a workspace in {@code into} of
     * {@code binding}, generated there as the crate {@code crate}, and a crate {@code host} whose
     * {@code main.rs} is {@code main}, built as the program is. Where it built, the test fails,
     * since what it asserts is that the binding refuses it.
     *
     * @return what Cargo said, for the test to hold to the reason
     */
    static String refused(Path into, Generated binding, String crate, String main)
            throws IOException, InterruptedException {
        Path host = into.resolve("host");
        Files.createDirectories(host.resolve("src"));
        Files.writeString(into.resolve("Cargo.toml"), """
                [workspace]
                resolver = "3"
                members = ["host", "%s"]

                [patch.crates-io]
                souther-binding-runtime = { path = "%s" }
                """.formatted(toml(into.relativize(binding.root())), toml(RUNTIME)),
                StandardCharsets.UTF_8);
        Files.writeString(host.resolve("Cargo.toml"), """
                [package]
                name = "host"
                version = "0.0.0"
                edition = "2024"
                publish = false

                [dependencies]
                %s = { path = "%s" }
                """.formatted(crate, toml(binding.root())), StandardCharsets.UTF_8);
        Files.writeString(host.resolve("src").resolve("main.rs"), main, StandardCharsets.UTF_8);
        Path said = Files.createTempFile("cargo-", ".said");
        try {
            ProcessBuilder builder = new ProcessBuilder("cargo", "check", "--quiet",
                    "--manifest-path", into.resolve("Cargo.toml").toString(), "-p", "host")
                    .redirectError(said.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("CARGO_TARGET_DIR", TARGET.toString());
            builder.environment().remove("RUSTFLAGS");
            builder.environment().put("CARGO_TERM_COLOR", "never");
            int status = builder.start().waitFor();
            if (status == 0) {
                throw new AssertionError("a host that must not build built, beside " + binding.root());
            }
            return Files.readString(said, StandardCharsets.UTF_8);
        } finally {
            Files.deleteIfExists(said);
        }
    }

    /** What Cargo printed, run with {@code arguments}, where it ended well and said nothing else. */
    private static String cargo(List<String> arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("cargo"));
        command.addAll(arguments);
        // What it says goes to a file rather than to a pipe read second: two pipes read one after
        // the other deadlock where the one not being read fills up first.
        Path said = Files.createTempFile("cargo-", ".said");
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(said.toFile());
            builder.environment().put("CARGO_TARGET_DIR", TARGET.toString());
            // Nothing a developer's own settings add: a warning is a warning here whatever they
            // set, and colour would be bytes in what is compared.
            builder.environment().remove("RUSTFLAGS");
            builder.environment().put("CARGO_TERM_COLOR", "never");
            Process process = builder.start();
            String printed =
                    new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int status = process.waitFor();
            String saidThere = Files.readString(said, StandardCharsets.UTF_8);
            if (status != 0 || !saidThere.isEmpty()) {
                throw new AssertionError(command + " ended with " + status + "\nprinted:\n"
                        + printed + "\nsaid:\n" + saidThere);
            }
            return printed;
        } finally {
            Files.deleteIfExists(said);
        }
    }

    /** {@code path} as a TOML basic string holds it. */
    private static String toml(Path path) {
        return path.toString().replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
