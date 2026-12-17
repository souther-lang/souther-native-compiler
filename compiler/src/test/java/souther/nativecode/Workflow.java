package souther.nativecode;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.NodeId;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A workflow of {@code .github/workflows}, or a composite action of {@code .github/actions}, read as
 * the YAML it is. A test that holds what a workflow says reads it here, by the keys GitHub reads,
 * and not by the lines it happens to be written on: a value is the same value written on one line,
 * quoted, in {@code ${{ }}} or as a block scalar, and a reading of lines misses all but the form it
 * was written for. Where it misses, what it holds is not asked of what it did not find.
 */
final class Workflow {

    /** A runner named by a value of the job's matrix, by its name. */
    private static final Pattern MATRIX = Pattern.compile("\\$\\{\\{\\s*matrix\\.([A-Za-z0-9_-]+)\\s*}}");

    private final String name;
    private final Map<String, Object> yaml;

    private Workflow(String name, Map<String, Object> yaml) {
        this.name = name;
        this.yaml = yaml;
    }

    /** The workflow {@code .github/workflows/<file>}. */
    static Workflow named(String file) {
        Path path = Repository.file(".github", "workflows", file);
        try {
            return of(file, Files.readString(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** <text>, read as a workflow called <name>. */
    static Workflow of(String name, String text) {
        LoaderOptions options = new LoaderOptions();
        Object read = new Yaml(new SafeConstructor(options), new Representer(new DumperOptions()),
                new DumperOptions(), options, new TrueAndFalseAlone()).load(text);
        if (!(read instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(name + " is not a mapping");
        }
        return new Workflow(name, strings(map));
    }

    /**
     * Every workflow, which GitHub reads only directly in {@code .github/workflows}, and every
     * composite action, which a step may use from any depth of {@code .github/actions}, as one: what
     * holds of a step holds in both.
     */
    static List<Workflow> everyOne() {
        List<Workflow> all = new ArrayList<>();
        for (Path workflow : files(Repository.file(".github", "workflows"), 1)) {
            all.add(named(workflow.getFileName().toString()));
        }
        for (Path action : files(Repository.file(".github", "actions"), Integer.MAX_VALUE)) {
            if (action.getFileName().toString().matches("action\\.ya?ml")) {
                try {
                    all.add(of(Repository.root().relativize(action).toString(), Files.readString(action)));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        return all;
    }

    private static List<Path> files(Path directory, int depth) {
        try (Stream<Path> files = Files.walk(directory, depth)) {
            return files.filter(Files::isRegularFile)
                    .filter(it -> it.toString().endsWith(".yml") || it.toString().endsWith(".yaml"))
                    .sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String name() {
        return name;
    }

    /** Whether it is a composite action, whose steps a step of a workflow runs by using it. */
    boolean isAction() {
        return yaml.containsKey("runs");
    }

    /** What a step writes in {@code uses} to run this action: {@code ./} and its directory. */
    String usedAs() {
        return "./" + Path.of(name).getParent().toString().replace('\\', '/');
    }

    /** The permissions every job is given that says none of its own, or null where none is said. */
    Object permissions() {
        return yaml.get("permissions");
    }

    /** The jobs, in the order they are written. */
    Map<String, Job> jobs() {
        Map<String, Job> jobs = new LinkedHashMap<>();
        String shell = shellOf(yaml);
        mapping(yaml.get("jobs")).forEach((job, body) -> {
            Map<String, Object> read = mapping(body);
            String byDefault = shellOf(read);
            jobs.put(job, new Job(job, read,
                    !byDefault.isEmpty() ? byDefault : !shell.isEmpty() ? shell : runnersShell(read)));
        });
        return jobs;
    }

    /**
     * Every step: of every job of a workflow, and of a composite action. Each with where it is, for
     * a test to name it.
     */
    List<Step> steps() {
        List<Step> steps = new ArrayList<>();
        for (Job job : jobs().values()) {
            steps.addAll(steps(name + " " + job.name(), job.yaml().get("steps"), job.shell()));
        }
        steps.addAll(steps(name, mapping(yaml.get("runs")).get("steps"), ""));
        return steps;
    }

    private static List<Step> steps(String in, Object steps, String shell) {
        List<Step> read = new ArrayList<>();
        for (Object step : list(steps)) {
            Map<String, Object> body = mapping(step);
            String runs = String.valueOf(body.getOrDefault("run", "")).strip();
            Object named = body.getOrDefault("name", body.getOrDefault("uses", runs.lines().findFirst().orElse("")));
            read.add(new Step(in + " steps[" + read.size() + "]: " + named, body, shell));
        }
        return read;
    }

    /** The shell <yaml>, a workflow's or a job's, names for the runs of its steps, or "". */
    private static String shellOf(Map<String, Object> yaml) {
        Object shell = mapping(mapping(yaml.get("defaults")).get("run")).get("shell");
        return shell == null ? "" : String.valueOf(shell);
    }

    /**
     * The shell GitHub runs a step's run with on the runners of <job>, where the step and the job
     * name none: pwsh on Windows and bash elsewhere. A runner named {@code ${{ matrix.<name> }}} is
     * each value the job's matrix gives that name, in its list or in an entry it includes; where
     * those are not all of one kind, or a runner is named by any other expression, "", which the
     * text does not tell.
     */
    private static String runnersShell(Map<String, Object> job) {
        Object runsOn = job.get("runs-on");
        List<Object> runners = new ArrayList<>();
        Matcher named = MATRIX.matcher(String.valueOf(runsOn));
        if (named.matches()) {
            Map<String, Object> matrix = mapping(mapping(job.get("strategy")).get("matrix"));
            Object values = matrix.get(named.group(1));
            if (values instanceof List<?> many) {
                runners.addAll(many);
            } else if (values != null) {
                runners.add(values);
            }
            for (Object included : list(matrix.get("include"))) {
                Object value = mapping(included).get(named.group(1));
                if (value != null) {
                    runners.add(value);
                }
            }
        } else {
            runners.add(runsOn);
        }
        List<String> shells = runners.stream().map(String::valueOf)
                .map(it -> it.contains("${{") ? "" : it.contains("windows") ? "pwsh" : "bash").distinct().toList();
        return shells.size() == 1 ? shells.getFirst() : "";
    }

    /**
     * A job: its name, what it is written with, and the shell its steps' runs are run with where a
     * step names none, or "" where that is not told.
     */
    record Job(String name, Map<String, Object> yaml, String shell) {

        /** The jobs it waits for, written as one or as a list. */
        List<String> needs() {
            Object needs = yaml.get("needs");
            if (needs == null) {
                return List.of();
            }
            return needs instanceof List<?> many ? many.stream().map(String::valueOf).toList() : List.of(String.valueOf(needs));
        }

        /** Its own condition, or "" where it has none. */
        String condition() {
            Object condition = yaml.get("if");
            return condition == null ? "" : String.valueOf(condition);
        }

        /** What it says of whether its failure fails the run, or null where it says nothing. */
        Object continueOnError() {
            return yaml.get("continue-on-error");
        }

        /** Its own permissions, or null where it says none. */
        Object permissions() {
            return yaml.get("permissions");
        }

        /** The workflow it calls, or "" where it runs steps. */
        String uses() {
            Object uses = yaml.get("uses");
            return uses == null ? "" : String.valueOf(uses);
        }

        List<Step> steps() {
            return Workflow.steps(name, yaml.get("steps"), shell);
        }

        /** The entries of its matrix's {@code include}, each a mapping of its keys to their values. */
        List<Map<String, Object>> include() {
            Object matrix = mapping(yaml.get("strategy")).get("matrix");
            return list(mapping(matrix).get("include")).stream().map(Workflow::mapping).toList();
        }
    }

    /**
     * A step: where it is, for a test to name it, by its place among its job's steps and what it is
     * called, what it is written with, and the shell its job runs a step's run with where the step
     * names none. What it is called is no step's own, and two may share it; where it is says which of
     * them a test means, and it says it to a reader, not to a key.
     */
    record Step(String where, Map<String, Object> yaml, String byDefault) {

        /** The shell its run is run with, or "" where that is not told. */
        String shell() {
            Object shell = yaml.get("shell");
            return shell == null ? byDefault : String.valueOf(shell);
        }

        /** Whether its run is bash's, which reads it as a script of this repository is read. */
        boolean runByBash() {
            String shell = shell();
            return shell.equals("bash") || shell.equals("sh") || shell.startsWith("bash ");
        }

        /** The action it uses, as written, or "". */
        String uses() {
            Object uses = yaml.get("uses");
            return uses == null ? "" : String.valueOf(uses);
        }

        /**
         * Whether it uses <action>, as GitHub resolves the name: one of this repository's, {@code ./}
         * and a path, by the path as written, which a Linux runner reads as it is; one on GitHub,
         * {@code owner/repository}, at whatever ref, by a name whose case GitHub does not read.
         */
        boolean uses(String action) {
            String uses = uses();
            if (action.startsWith("./")) {
                return uses.equals(action);
            }
            int at = uses.indexOf('@');
            return at >= 0 && uses.substring(0, at).equalsIgnoreCase(action);
        }

        /** What it runs, or "". */
        String run() {
            Object run = yaml.get("run");
            return run == null ? "" : String.valueOf(run);
        }

        /** What it gives the action it uses. */
        Map<String, Object> with() {
            return mapping(yaml.get("with"));
        }

        /** Its condition, or "" where it has none. */
        String condition() {
            Object condition = yaml.get("if");
            return condition == null ? "" : String.valueOf(condition);
        }

        /** What it says of whether its failure fails the job, or null where it says nothing. */
        Object continueOnError() {
            return yaml.get("continue-on-error");
        }
    }

    private static Map<String, Object> mapping(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("not a mapping: " + value);
        }
        return strings(map);
    }

    private static List<?> list(Object value) {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException("not a list: " + value);
        }
        return list;
    }

    /**
     * Booleans as GitHub reads them, true and false alone. YAML 1.1, which SnakeYAML reads, has
     * {@code on}, {@code off}, {@code yes} and {@code no} besides, and a workflow's {@code on:} and a
     * matrix entry's {@code on:} are the words.
     */
    private static final class TrueAndFalseAlone extends Resolver {

        private static final Pattern TRUE_OR_FALSE = Pattern.compile("true|True|TRUE|false|False|FALSE");

        @Override
        public Tag resolve(NodeId kind, String value, boolean implicit) {
            Tag tag = super.resolve(kind, value, implicit);
            return (Tag.BOOL.equals(tag) && !TRUE_OR_FALSE.matcher(value).matches()) ? Tag.STR : tag;
        }
    }

    /** A mapping by the text of its keys. */
    private static Map<String, Object> strings(Map<?, ?> map) {
        Map<String, Object> keyed = new LinkedHashMap<>();
        map.forEach((key, value) -> keyed.put(String.valueOf(key), value));
        return keyed;
    }
}
