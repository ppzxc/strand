package io.github.ppzxc.strand.support.load;

import java.net.InetAddress;
import java.util.List;

final class LaunchRules {
    private LaunchRules() {}

    static void check(final RunConfig config, final Launch launch) throws RunConfig.Invalid {
        requireTls(config.tls, launch.host());
        requireEnoughConnections(config, launch.loadgens());
        if (launch.remote()) {
            requireNoSignals(config);
            final List<String> args =
                    config.loadgenArgs(0, config.ratePerSecond(), RunConfig.LoadModelMode.CONFIGURED, 0);
            ChildProcess.requireShellSafe(config, args);
        }
    }

    private static void requireTls(final boolean tls, final InetAddress host) throws RunConfig.Invalid {
        if (!tls && !host.isLoopbackAddress()) {
            throw new RunConfig.Invalid("루프백이 아닌 " + Launch.SERVER_HOST + "에는 TLS가 필요하다. --plaintext와 함께 쓸 수 없다");
        }
    }

    private static void requireEnoughConnections(final RunConfig config, final int launchers) throws RunConfig.Invalid {
        if (config.loadgens > config.connections) {
            throw new RunConfig.Invalid(
                    "--connections(" + config.connections + ")는 --loadgens(" + config.loadgens + ") 이상이어야 한다");
        }
        if (config.loadgens < launchers) {
            throw new RunConfig.Invalid("--loadgens(" + config.loadgens + ")는 " + Launch.LOADGEN_LAUNCHER + " 개수("
                    + launchers + ") 이상이어야 한다");
        }
        if (config.stall && config.loadgens > 1) {
            throw new RunConfig.Invalid("stall은 부하 생성기를 하나만 쓴다: --loadgens " + config.loadgens);
        }
    }

    private static void requireNoSignals(final RunConfig config) throws RunConfig.Invalid {
        if (config.stall || config.serverKillDelay != null) {
            throw new RunConfig.Invalid((config.stall ? "stall" : "--chaos-kill-server-after")
                    + "은(는) 로컬 프로세스에 신호를 보내므로 " + Launch.SERVER_LAUNCHER + ", " + Launch.LOADGEN_LAUNCHER
                    + "와 함께 쓸 수 없다");
        }
    }
}
