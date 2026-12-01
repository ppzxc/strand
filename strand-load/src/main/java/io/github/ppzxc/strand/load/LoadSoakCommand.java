package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class LoadSoakCommand {

    private LoadSoakCommand() {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Soak options and parsed config are initialized after argument parsing completes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static int run(final List<String> args, final PrintStream out)
            throws IOException, InterruptedException, Orchestrator.RunFailed, RunConfig.Invalid {
        final Options options = new Options();
        options.parse(args);
        final RunConfig config = options.config();
        return options.plan ? plan(config, out) : runSoak(config, out);
    }

    private static int runSoak(final RunConfig config, final PrintStream out)
            throws IOException, InterruptedException, Orchestrator.RunFailed {
        new Orchestrator(config, out).runSoak();
        return 0;
    }

    @SuppressWarnings({"PMD.LawOfDemeter", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "RunConfig is an immutable data carrier; the plan output serializes one configuration snapshot.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The plan JSON objects are initialized where this report is assembled.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int plan(final RunConfig config, final PrintStream out) throws IOException {
        final JsonObject json = new JsonObject();
        final JsonObject configJson = new JsonObject();
        configJson.addProperty("durationMillis", config.measure.toMillis());
        configJson.addProperty("sampleIntervalMillis", config.sampleInterval.toMillis());
        configJson.addProperty("rateTargetPerSecond", config.ratePerSecond());
        configJson.addProperty("transport", config.transport);
        json.add("config", configJson);
        if (config.output == null) {
            out.println(json);
        } else {
            Files.writeString(Paths.get(config.output), json + System.lineSeparator());
        }
        return 0;
    }

    private static final class Options {
        private final List<String> arguments = new ArrayList<>();
        private boolean plan;
        private boolean longRun;
        private @Nullable String duration;
        private String rate = "1000";

        @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
        @PolicyException(
                rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                reason = "Each option value is consumed by the matching argument as parsing reaches it.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void parse(final List<String> args) throws RunConfig.Invalid {
            for (final Iterator<String> argumentIterator = args.iterator(); argumentIterator.hasNext(); ) {
                final String arg = argumentIterator.next();
                switch (arg) {
                    case "--plan" -> plan = true;
                    case "--long" -> longRun = true;
                    case "--duration" -> duration = valueOf(argumentIterator, arg);
                    case "--rate" -> rate = valueOf(argumentIterator, arg);
                    default -> arguments.add(arg);
                }
            }
        }

        private RunConfig config() throws RunConfig.Invalid {
            if (rate.endsWith("%")) {
                throw new RunConfig.Invalid("soak의 --rate는 요청/초 절대값이어야 한다(비율 불가): " + rate);
            }
            if (duration == null) {
                duration = longRun ? "480m" : "60m";
            }
            arguments.addAll(List.of(
                    "--load-model", "open", "--rate", rate, "--repetitions", "1", "--measure", duration, "--soak"));
            return RunConfig.parse(arguments);
        }

        private static String valueOf(final Iterator<String> arguments, final String name) throws RunConfig.Invalid {
            if (!arguments.hasNext()) {
                throw new RunConfig.Invalid(name + " 값이 없다");
            }
            return arguments.next();
        }
    }
}
