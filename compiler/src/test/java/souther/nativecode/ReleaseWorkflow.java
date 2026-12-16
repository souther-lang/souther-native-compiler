package souther.nativecode;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The release workflow as its tests read it: its jobs, each by its own text, in the order they are
 * written. Nothing runs the release before a tag, so what it promises is read here, job by job, and
 * not from the whole file, where what one job says could stand in for what another leaves out.
 */
final class ReleaseWorkflow {

    private static final Pattern JOB = Pattern.compile("^  ([a-z][a-z-]*):\\s*$", Pattern.MULTILINE);
    private static final Pattern NEEDS = Pattern.compile("^    needs: (\\S+)\\s*$", Pattern.MULTILINE);
    private static final Pattern PAIR = Pattern.compile(
            "^\\s*- platform: (\\S+)\\s*\\n\\s*on: (\\S+)\\s*$", Pattern.MULTILINE);

    private ReleaseWorkflow() {
    }

    /** The jobs of the release in the order they are written, by their text. */
    static Map<String, String> jobs() throws IOException {
        String workflow = Files.readString(Repository.file(".github", "workflows", "release.yml"));
        String body = workflow.substring(workflow.indexOf("\njobs:\n") + "\njobs:\n".length());
        Map<String, Integer> starts = new LinkedHashMap<>();
        Matcher job = JOB.matcher(body);
        while (job.find()) {
            starts.put(job.group(1), job.start());
        }
        Map<String, String> texts = new LinkedHashMap<>();
        Map<String, Integer> ends = new HashMap<>();
        String previous = null;
        for (Map.Entry<String, Integer> each : starts.entrySet()) {
            if (previous != null) {
                ends.put(previous, each.getValue());
            }
            previous = each.getKey();
        }
        if (previous != null) {
            ends.put(previous, body.length());
        }
        starts.forEach((name, start) -> texts.put(name, body.substring(start, ends.get(name))));
        return texts;
    }

    /** The one job {@code job} waits for, or null where it waits for none. */
    static String needs(String job) {
        Matcher needs = NEEDS.matcher(job);
        return needs.find() ? needs.group(1) : null;
    }

    /** The platform and the runner of each entry of a job's matrix, in the order written. */
    static List<Map.Entry<String, String>> platformsAndRunners(String job) {
        List<Map.Entry<String, String>> pairs = new ArrayList<>();
        Matcher pair = PAIR.matcher(job);
        while (pair.find()) {
            pairs.add(Map.entry(pair.group(1), pair.group(2)));
        }
        return pairs;
    }
}
