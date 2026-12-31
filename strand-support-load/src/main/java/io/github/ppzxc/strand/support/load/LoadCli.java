package io.github.ppzxc.strand.support.load;

import java.io.IOException;
import java.io.PrintStream;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

public final class LoadCli {
    private LoadCli() {}

    @SuppressWarnings({"SystemOut"})
    public static void main(final String[] args) {
        final int exit = execute(Arrays.asList(args), System.out, System.err);
        System.exit(exit);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    public static int execute(final List<String> args, final PrintStream out, final PrintStream err) {
        int status = 1;
        try {
            status = dispatch(args, out, err);
        } catch (RunConfig.Invalid e) {
            err.println("설정 오류: " + e.getMessage());
            status = 2;
        } catch (Orchestrator.RunFailed e) {
            err.println("실행 실패: " + e.getMessage());
            keepMeasured(e, args, out, err);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("실행 실패: " + e);
        } catch (IOException | GeneralSecurityException | ExecutionException | TimeoutException | RuntimeException e) {
            err.println("실행 실패: " + e);
        }
        return status;
    }

    private static void keepMeasured(
            final Orchestrator.RunFailed failure,
            final List<String> args,
            final PrintStream out,
            final PrintStream err) {
        final int option = args.lastIndexOf("--output");
        try {
            LoadOutput.emitFailed(failure, option < 0 ? null : args.get(option + 1), out);
        } catch (IOException e) {
            err.println("그때까지 잰 값을 쓰지 못했다: " + e);
        }
    }

    @SuppressWarnings({"PMD.CyclomaticComplexity"})
    private static int dispatch(final List<String> args, final PrintStream out, final PrintStream err)
            throws IOException, GeneralSecurityException, InterruptedException, ExecutionException, TimeoutException,
                    Orchestrator.RunFailed, RunConfig.Invalid {
        final String command = args.isEmpty() ? "" : args.get(0);
        final List<String> rest = args.isEmpty() ? List.of() : args.subList(1, args.size());
        return switch (command) {
            case "" -> {
                err.println("사용법: run|matrix|overload|soak|stall|table [옵션]. 자세한 옵션은 strand-support-load/README.md");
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
            case "overload" -> LoadOverloadCommand.run(rest, out);
            case "table" -> LoadTableCommand.run(rest, out, err);
            case "server" -> ServerRole.run(RunConfig.parse(LoadCliArguments.withoutPort(rest)), out, err);
            case "loadgen" -> {
                final int port = LoadCliArguments.portOf(rest);
                yield LoadGenRole.run(RunConfig.parse(LoadCliArguments.withoutPort(rest)), port, out);
            }
            default -> {
                err.println("모르는 명령 '" + command + "'. 지원: run, matrix, overload, soak, stall, table");
                yield 2;
            }
        };
    }
}
