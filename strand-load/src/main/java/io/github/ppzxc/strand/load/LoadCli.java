package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

/// Command-line entry point for load generation and result reporting.
@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This standalone command-line harness is not a J2EE web application; its interruption handling uses the current thread.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public final class LoadCli {
    private LoadCli() {}

    /// Starts the load command with the process streams.
    @SuppressWarnings({"SystemOut", "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock"})
    @PolicyException(
            rule = "SystemOut",
            reason = "The JVM entry point binds injectable command streams to the process standard streams.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static void main(final String[] args) {
        final int exit = execute(Arrays.asList(args), System.out, System.err);
        System.exit(exit);
    }

    /// Runs a load command with injectable input and output streams.
    @SuppressWarnings({"InitializeInline", "PMD.AvoidCatchingGenericException"})
    @PolicyException(
            rule = "InitializeInline",
            reason = "Each checked failure branch assigns one exit code before the final return.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "The CLI boundary formats unexpected runtime failures as one-line command errors and returns a process status.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static int execute(final List<String> args, final PrintStream out, final PrintStream err) {
        int status;
        try {
            status = dispatch(args, out, err);
        } catch (RunConfig.Invalid e) {
            err.println("설정 오류: " + e.getMessage());
            status = 2;
        } catch (Orchestrator.RunFailed e) {
            err.println("실행 실패: " + e.getMessage());
            status = 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("실행 실패: " + e);
            status = 1;
        } catch (IOException | GeneralSecurityException | ExecutionException | TimeoutException | RuntimeException e) {
            err.println("실행 실패: " + e);
            status = 1;
        }
        return status;
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.CyclomaticComplexity"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The command and its arguments are initialized at the point where dispatch selects a route.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.CyclomaticComplexity",
            reason = "This dispatcher has one branch per public CLI command and delegates each command's work.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static int dispatch(final List<String> args, final PrintStream out, final PrintStream err)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException,
                    Orchestrator.RunFailed, RunConfig.Invalid {
        final String command = args.isEmpty() ? "" : args.get(0);
        final List<String> rest = args.isEmpty() ? List.of() : args.subList(1, args.size());
        return switch (command) {
            case "" -> {
                err.println("사용법: run|server|loadgen [옵션]. 자세한 옵션은 strand-load/README.md");
                yield 2;
            }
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
            case "soak" -> LoadSoakCommand.run(rest, out);
            case "table" -> LoadTableCommand.run(rest, out, err);
            case "server" -> ServerRole.run(RunConfig.parse(LoadCliArguments.withoutPort(rest)), out, err);
            case "loadgen" -> {
                final int port = LoadCliArguments.portOf(rest);
                yield LoadGenRole.run(RunConfig.parse(LoadCliArguments.withoutPort(rest)), port, out);
            }
            default -> {
                err.println("모르는 명령 '" + command + "'. 지원: run, matrix, stall, soak, table");
                yield 2;
            }
        };
    }
}
