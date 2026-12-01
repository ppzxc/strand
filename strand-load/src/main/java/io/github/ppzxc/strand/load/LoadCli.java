package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

/// Command-line entry point for load generation and result reporting.
@NullMarked
public final class LoadCli {
    private LoadCli() {}

    /// Starts the load command with the process streams.
    @SuppressWarnings("SystemOut")
    @PolicyException(
            rule = "SystemOut",
            reason = "The JVM entry point binds injectable command streams to the process standard streams.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static void main(final String[] args) {
        final int exit = execute(Arrays.asList(args), System.out, System.err);

        System.exit(exit);
    }

    /// Runs a load command with injectable input and output streams.
    @SuppressWarnings("PMD.OnlyOneReturn")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "The CLI maps distinct command failures to distinct exit codes while preserving interruption status.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static int execute(final List<String> args, final PrintStream out, final PrintStream err) {
        if (args.isEmpty()) {
            err.println("사용법: run|server|loadgen [옵션]. 자세한 옵션은 strand-load/README.md");
            return 2;
        }
        final String command = args.get(0);
        final List<String> rest = args.subList(1, args.size());
        try {
            return switch (command) {
                case "run" -> {
                    new Orchestrator(RunConfig.parse(rest), out).run();
                    yield 0;
                }
                case "matrix" -> {
                    Matrix.parse(rest, out).run();
                    yield 0;
                }
                case "stall" -> {
                    final List<String> withFlag = new ArrayList<>(rest);
                    withFlag.add("--stall");
                    new Orchestrator(RunConfig.parse(withFlag), out).runStall();
                    yield 0;
                }
                case "soak" -> soak(rest, out);
                case "table" -> table(rest, out, err);
                case "server" -> ServerRole.run(RunConfig.parse(withoutPort(rest)), out, err);
                case "loadgen" -> {
                    final int port = portOf(rest);
                    yield LoadGenRole.run(RunConfig.parse(withoutPort(rest)), port, out);
                }
                default -> {
                    err.println("모르는 명령 '" + command + "'. 지원: run, matrix, stall, soak, table");
                    yield 2;
                }
            };
        } catch (RunConfig.Invalid e) {
            err.println("설정 오류: " + e.getMessage());
            return 2;
        } catch (Orchestrator.RunFailed e) {
            err.println("실행 실패: " + e.getMessage());
            return 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("실행 실패: " + e);
            return 1;
        } catch (IOException | GeneralSecurityException | ExecutionException | TimeoutException | RuntimeException e) {
            err.println("실행 실패: " + e);
            return 1;
        }
    }

    private static int soak(final List<String> args, final PrintStream out)
            throws IOException, InterruptedException, Orchestrator.RunFailed, RunConfig.Invalid {
        final List<String> translated = new ArrayList<>();
        boolean plan = false;
        boolean longRun = false;
        String duration = null;
        String rate = "1000";
        final Iterator<String> arguments = args.iterator();
        while (arguments.hasNext()) {
            final String arg = arguments.next();
            switch (arg) {
                case "--plan" -> plan = true;
                case "--long" -> longRun = true;
                case "--duration" -> duration = valueOf(arguments, arg);
                case "--rate" -> rate = valueOf(arguments, arg);
                default -> translated.add(arg);
            }
        }
        if (rate.endsWith("%")) {

            throw new RunConfig.Invalid("soak의 --rate는 요청/초 절대값이어야 한다(비율 불가): " + rate);
        }
        if (duration == null) {
            duration = longRun ? "480m" : "60m";
        }
        translated.addAll(
                List.of("--load-model", "open", "--rate", rate, "--repetitions", "1", "--measure", duration, "--soak"));
        final RunConfig config = RunConfig.parse(translated);
        if (plan) {
            final JsonObject json = new JsonObject();
            final JsonObject configurationJson = new JsonObject();
            configurationJson.addProperty("durationMillis", config.measureMillis());
            configurationJson.addProperty("sampleIntervalMillis", config.sampleIntervalMillis());
            configurationJson.addProperty("rateTargetPerSecond", config.rate);
            configurationJson.addProperty("transport", config.transport);
            json.add("config", configurationJson);
            if (config.output == null) {
                out.println(json);
            } else {
                Files.writeString(Paths.get(config.output), json + System.lineSeparator());
            }
        } else {
            new Orchestrator(config, out).runSoak();
        }
        return 0;
    }

    private static String valueOf(final Iterator<String> arguments, final String name) throws RunConfig.Invalid {
        if (!arguments.hasNext()) {
            throw new RunConfig.Invalid(name + " 값이 없다");
        }
        return arguments.next();
    }

    @SuppressWarnings("PMD.OnlyOneReturn")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "The table CLI keeps argument, file, and result validation as clear early exits with one error code.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int table(final List<String> args, final PrintStream out, final PrintStream err) throws IOException {
        if (args.size() != 2 || !Objects.equals(args.get(0), "--input")) {
            err.println("사용법: table --input <matrix.json>");
            return 2;
        }
        final Path input = Paths.get(args.get(1));
        if (!Files.isRegularFile(input)) {
            err.println("설정 오류: 입력 파일이 없다: " + input);
            return 2;
        }
        final JsonObject json = JsonParser.parseString(Files.readString(input)).getAsJsonObject();
        if (!json.has("status") || !Objects.equals(json.get("status").getAsString(), "OK")) {
            err.println("설정 오류: 측정 결과가 아닌 파일이다(--plan 출력 등). status=" + json.get("status"));
            return 2;
        }
        out.print(TableReport.markdown(json));
        return 0;
    }

    private static List<String> withoutPort(final List<String> args) {
        final List<String> result = new ArrayList<>(args);
        final int index = result.indexOf("--port");
        if (index >= 0) {
            result.remove(index + 1);
            result.remove(index);
        }
        return result;
    }

    private static int portOf(final List<String> args) throws RunConfig.Invalid {
        final int index = args.indexOf("--port");
        if (index < 0) {
            throw new RunConfig.Invalid("--port 값이 필요하다");
        }
        if (index + 1 >= args.size() || args.get(index + 1).startsWith("--")) {
            throw new RunConfig.Invalid("--port 값이 없다");
        }
        final int port;
        try {
            port = Integer.parseInt(args.get(index + 1));
        } catch (NumberFormatException e) {
            throw new RunConfig.Invalid("--port는 정수여야 한다: " + args.get(index + 1), e);
        }
        if (port < 1 || port > 65_535) {
            throw new RunConfig.Invalid("--port는 1~65535 범위여야 한다: " + port);
        }
        return port;
    }
}
