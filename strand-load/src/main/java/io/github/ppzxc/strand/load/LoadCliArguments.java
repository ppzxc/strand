package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LoadCliArguments {

    private LoadCliArguments() {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The copied command arguments are edited after the option location is found.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static List<String> withoutPort(final List<String> args) {
        final List<String> result = new ArrayList<>(args);
        final int index = result.indexOf("--port");
        if (index >= 0 && index + 1 < result.size() && !result.get(index + 1).startsWith("--")) {
            result.remove(index + 1);
            result.remove(index);
        }
        return result;
    }

    static int portOf(final List<String> args) throws RunConfig.Invalid {
        return parsePort(portValue(args));
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The option location is initialized where this parser validates the port value.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String portValue(final List<String> args) throws RunConfig.Invalid {
        final int index = args.indexOf("--port");
        if (index < 0) {
            throw new RunConfig.Invalid("--port 값이 필요하다");
        }
        if (index + 1 >= args.size() || args.get(index + 1).startsWith("--")) {
            throw new RunConfig.Invalid("--port 값이 없다");
        }
        return args.get(index + 1);
    }

    private static int parsePort(final String raw) throws RunConfig.Invalid {
        final int port;
        try {
            port = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new RunConfig.Invalid("--port는 정수여야 한다: " + raw, e);
        }
        if (port < 1 || port > 65_535) {
            throw new RunConfig.Invalid("--port는 1~65535 범위여야 한다: " + port);
        }
        return port;
    }
}
