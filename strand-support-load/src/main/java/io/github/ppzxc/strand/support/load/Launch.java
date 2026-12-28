package io.github.ppzxc.strand.support.load;

import java.io.IOException;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class Launch {
    static final String SERVER_HOST = "--server-host";
    static final String SERVER_LAUNCHER = "--server-launcher";
    static final String LOADGEN_LAUNCHER = "--loadgen-launcher";
    private static final String BETWEEN = "\n";
    private static final Pattern SHELL_SAFE = Pattern.compile("[\\w@%+=:,./-]+", Pattern.UNICODE_CHARACTER_CLASS);

    private final InetAddress address;
    private final String hostName;
    private final String serverLauncher;
    private final String loadgenLaunchers;

    Launch(final Map<String, String> options) throws RunConfig.Invalid {
        this.hostName = options.getOrDefault(SERVER_HOST, "");
        this.address = hostName.isEmpty() ? InetAddress.getLoopbackAddress() : resolve(hostName);
        this.serverLauncher = launcher(options, SERVER_LAUNCHER);
        this.loadgenLaunchers = launcher(options, LOADGEN_LAUNCHER);
        if (address.isAnyLocalAddress()) {
            throw new RunConfig.Invalid(SERVER_HOST + "에 모든 인터페이스를 뜻하는 주소는 쓸 수 없다: " + hostName);
        }
    }

    private static InetAddress resolve(final String name) throws RunConfig.Invalid {
        try {
            return InetAddress.getByName(name);
        } catch (IOException e) {
            throw new RunConfig.Invalid(SERVER_HOST + " 주소를 찾을 수 없다: " + name, e);
        }
    }

    private static String launcher(final Map<String, String> options, final String name) throws RunConfig.Invalid {
        final String value = options.getOrDefault(name, "");
        if (options.containsKey(name)
                && (value.isBlank() || Stream.of(value.split(BETWEEN, -1)).anyMatch(String::isBlank))) {
            throw new RunConfig.Invalid(name + " 값이 비었다");
        }
        return value;
    }

    static void put(final Map<String, String> options, final String name, final String value) {
        options.merge(
                name,
                value,
                (before, after) -> Objects.equals(name, LOADGEN_LAUNCHER) ? before + BETWEEN + after : after);
    }

    InetAddress host() {
        return address;
    }

    boolean remote() {
        return !serverLauncher.isEmpty() || !loadgenLaunchers.isEmpty();
    }

    int loadgens() {
        return loadgenLaunchers.split(BETWEEN, -1).length;
    }

    List<String> childArgs() {
        return hostName.isEmpty() ? List.of() : List.of(SERVER_HOST, hostName);
    }

    String certificateName() {
        final String name;
        if (hostName.isEmpty()) {
            name = "";
        } else if (hostName.contains(":") || hostName.chars().allMatch(c -> c == '.' || Character.isDigit(c))) {
            name = "ip:" + address.getHostAddress().replaceFirst("%.*", "");
        } else {
            name = "dns:" + hostName;
        }
        return name;
    }

    static List<String> prefixed(final Launch launch, final String role, final int index, final List<String> command) {
        final String[] launchers = launch.loadgenLaunchers.split(BETWEEN, -1);
        final String launcher = Objects.equals(role, ChildProcess.SERVER_ROLE)
                ? launch.serverLauncher
                : launchers[index % launchers.length];
        return Stream.concat(Stream.of(launcher.split("\\s+", -1)).filter(word -> !word.isEmpty()), command.stream())
                .toList();
    }

    static void requireShellSafe(final List<String> command) throws RunConfig.Invalid {
        for (final String argument : command) {
            if (!SHELL_SAFE.matcher(argument).matches()) {
                throw new RunConfig.Invalid("실행 명령을 쓰면 원격 셸이 인자를 다시 해석하므로 공백이나 셸 특수 문자가 든 인자를 넘길 수 없다: " + argument);
            }
        }
    }
}
