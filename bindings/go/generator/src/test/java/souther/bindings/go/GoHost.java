package souther.bindings.go;

import souther.bindings.BindingInput;
import souther.bindings.testkit.HostSuite;
import souther.bindings.testkit.TestLibrary;
import souther.nativecode.Generated;
import souther.nativecode.Repository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Go half of {@link HostSuite}: a binding generated as {@link GoBindings} writes it, refused
 * where it holds what the tests here refuse, and every host the tests here declare built into one
 * program.
 *
 * <p>The program is one workspace of every binding, the runtime module this repository holds in
 * place of the one a registry would have, and a module holding each host's main as a package of its
 * own, so that vet reads what the generator wrote as a package of the workspace's own. What Go says
 * goes apart from what it prints, and a build saying anything there fails: a vet finding or a C
 * warning in what a binding wrote, or in a host, is a failure, since a binding a host cannot build
 * without them is one it builds with {@code -Werror} at its peril.
 */
final class GoHost extends HostSuite {

    /** Where the runtime module stands. */
    static final Path RUNTIME = Repository.file("bindings", "go", "runtime").toAbsolutePath();

    /** The hosts the tests here declare, each built into one program ({@link HostSuite}). */
    static final GoHost HOSTS = new GoHost();

    private GoHost() {
    }

    @Override
    protected void generate(BindingInput input, Path into, String name) throws IOException {
        GoBindings.generate(input, into, name);
    }

    @Override
    protected void check(Path root) throws IOException, InterruptedException {
        Generated binding = Generated.of(root);
        formatted(binding);
        askedTheRunFirst(binding);
        declaredSumTypes(binding);
    }

    /**
     * One workspace of every binding, the runtime and a module {@code host} with a package for each
     * host, its main moved in and called {@code Main}, and a main that calls the one
     * {@link HostSuite#SCENARIO} names. Every binding and every host is vetted, and the program
     * built, at once.
     */
    @Override
    protected Path build(Path into, List<Host> hosts) throws IOException, InterruptedException {
        RuntimeModule runtime = RuntimeModule.the();
        StringBuilder work = new StringBuilder("go " + runtime.go() + "\n\nuse (\n");
        StringBuilder require = new StringBuilder();
        StringBuilder replace = new StringBuilder();
        StringBuilder imports = new StringBuilder();
        StringBuilder cases = new StringBuilder();
        List<String> vet = new ArrayList<>(List.of("vet"));
        Path module = into.resolve("host");
        for (Host host : hosts) {
            for (Written binding : host.bindings()) {
                work.append("\t").append(binding.root()).append("\n");
                require.append("require ").append(binding.name()).append(" v0.0.0\n");
                replace.append("\nreplace ").append(binding.name()).append(" v0.0.0 => ")
                        .append(binding.root()).append("\n");
                vet.add(binding.name() + "/...");
            }
            Path own = module.resolve(host.name());
            Files.createDirectories(own);
            Files.writeString(own.resolve("main.go"), moved(host), StandardCharsets.UTF_8);
            imports.append("\t\"host/").append(host.name()).append("\"\n");
            cases.append("\tcase \"").append(host.name()).append("\":\n\t\t")
                    .append(host.name()).append(".Main()\n");
        }
        work.append("\t").append(RUNTIME).append("\n\t./host\n)\n\nreplace ")
                .append(runtime.path()).append(" ").append(runtime.requirement())
                .append(" => ").append(RUNTIME).append("\n").append(replace);
        Files.writeString(into.resolve("go.work"), work.toString(), StandardCharsets.UTF_8);
        Files.writeString(module.resolve("go.mod"), "module host\n\ngo " + runtime.go() + "\n\n"
                + require + "require github.com/raoh-project/raoh-go " + raohVersion() + "\n",
                StandardCharsets.UTF_8);
        Files.writeString(module.resolve("main.go"), """
                package main

                import (
                \t"fmt"
                \t"os"

                %s)

                func main() {
                \tswitch os.Getenv("%s") {
                %s\tdefault:
                \t\tfmt.Fprintln(os.Stderr, "no host is named", os.Getenv("%s"))
                \t\tos.Exit(2)
                \t}
                }
                """.formatted(imports, SCENARIO, cases, SCENARIO), StandardCharsets.UTF_8);
        vet.add("host/...");
        go(into, vet);
        Path program = into.resolve("hosts");
        go(into, List.of("build", "-o", program.toString(), "host"));
        return program;
    }

    /** A host's main as a package of its own named for the host, whose {@code Main} it is. */
    private static String moved(Host host) {
        String main = host.main();
        if (!main.startsWith("package main\n") || !main.contains("\nfunc main() {\n")) {
            throw new AssertionError("host " + host.name() + " is not a package main with a main");
        }
        return "package " + host.name() + main.substring("package main".length())
                .replace("\nfunc main() {\n", "\nfunc Main() {\n");
    }

    /** The binding of {@code library} generated into {@code into} as the package {@code importPath}. */
    static Generated generated(TestLibrary library, Path into, String importPath)
            throws IOException {
        return generated(library.bindingInput(), into, importPath);
    }

    /** What the generator writes from {@code input}, which may be no library's: nothing loads it. */
    static Generated generated(BindingInput input, Path into, String importPath)
            throws IOException {
        Files.createDirectories(into);
        GoBindings.generate(input, into, importPath);
        return Generated.of(into);
    }

    /** A function of a generated package that takes a run, up to the end of it. */
    private static final Pattern RUN_FUNCTION = Pattern.compile(
            "(?ms)^func (?:\\([^)]*\\) )?\\w+\\(r \\*lib\\.Run[^\\n]*\\{\\n(.*?)\\n\\}\\n");

    /**
     * Refuses a generated function that takes a run and makes a computation in it without asking the
     * run first. Every such function begins {@code souther.Making(r)}: the check is what a function
     * that takes a run does, in the one place, and no function has it only because of what else it
     * writes. So a function that calls the library ({@code souther.Called}) or a function of the
     * host's ({@code Host__.Fn}) is held to it whatever it is made of.
     */
    private static void askedTheRunFirst(Generated binding) throws IOException {
        for (Path file : binding.files()) {
            if (!file.toString().endsWith(".go")) {
                continue;
            }
            Matcher function = RUN_FUNCTION.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (function.find()) {
                String body = function.group(1);
                boolean computes = body.contains("souther.Called(") || body.contains("Host__.Fn(");
                if (computes && !body.startsWith("\tsouther.Making(r)\n")) {
                    throw new AssertionError(file + " has a function that computes before it asks its run:\n"
                            + function.group());
                }
            }
        }
    }

    /** A sealed interface: one unexported method and nothing else, which only this package can meet. */
    private static final Pattern SEALED = Pattern.compile(
            "(?m)^(?<doc>(?://[^\\n]*\\n)*)type (?<name>\\w+) interface \\{\\n\\t[a-z]\\w*\\(\\)\\n\\}\\n");

    /**
     * Refuses a sealed interface that is not declared a sum type to go-check-sumtype: every such
     * interface is a union or a sum's cases, whose members the model closes, and a type switch over
     * one that leaves a case out is found only where the check knows it is a sum.
     */
    private static void declaredSumTypes(Generated binding) throws IOException {
        for (Path file : binding.files()) {
            if (!file.toString().endsWith(".go")) {
                continue;
            }
            Matcher sealed = SEALED.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (sealed.find()) {
                if (!sealed.group("doc").endsWith("//sumtype:decl\n")) {
                    throw new AssertionError(file + " has a sealed interface " + sealed.group("name")
                            + " that is not declared a sum type:\n" + sealed.group());
                }
            }
        }
    }

    /**
     * Refuses a generated file that gofmt would write differently: what the generator writes is
     * what a Go programmer would have, and a host that formats its dependencies is not left with a
     * diff.
     */
    static void formatted(Generated binding) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder("gofmt", "-d", ".")
                .directory(binding.root().toFile());
        Process process = builder.start();
        String difference =
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        if (!difference.isEmpty()) {
            throw new AssertionError("gofmt would change what the generator wrote:\n" + difference);
        }
    }

    /** The version of Raoh the runtime module asks for, which a host that imports it asks for too. */
    private static String raohVersion() throws IOException {
        Matcher it = Pattern.compile("github.com/raoh-project/raoh-go (\\S+)")
                .matcher(Files.readString(RUNTIME.resolve("go.mod"), StandardCharsets.UTF_8));
        if (!it.find()) {
            throw new AssertionError("the runtime module asks for no Raoh");
        }
        return it.group(1);
    }

    /** What Go printed, run with {@code arguments} in {@code into}, where it ended well and said nothing else. */
    private static String go(Path into, List<String> arguments)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("go"));
        command.addAll(arguments);
        // What it says goes to a file rather than to a pipe read second: two pipes read one after
        // the other deadlock where the one not being read fills up first.
        Path said = Files.createTempFile("go-", ".said");
        try {
            ProcessBuilder builder = new ProcessBuilder(command).directory(into.toFile())
                    .redirectError(said.toFile());
            // A warning of the C compiler is a failure, whatever a developer's own settings add.
            builder.environment().put("CGO_CFLAGS", "-Wall -Wextra -Werror");
            builder.environment().remove("GOFLAGS");
            // The Go that is installed, and never another that Go would fetch on its own.
            builder.environment().put("GOTOOLCHAIN", "local");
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
}
