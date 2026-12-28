package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

final class Machine {
    private static final String PID = "pid";
    private static final String JDK = "jdk";
    private static final String TOOL = "tool";
    private static final String CORES = "cores";
    private static final double CPU_LIMIT_SHARE = 0.8;
    private static final String BOOT_ID = "bootId";
    private static final String ALLOWED_CORES = "allowedCores";
    private static final Path BOOT_ID_FILE = Paths.get("/proc/sys/kernel/random/boot_id");

    private Machine() {}

    static JsonObject describe() throws IOException {
        final JsonObject json = new JsonObject();
        json.addProperty(PID, ProcessHandle.current().pid());
        json.addProperty(JDK, System.getProperty("java.vm.name") + " " + Runtime.version());
        json.addProperty(TOOL, ToolDistribution.fingerprint());
        json.addProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        json.addProperty(CORES, Runtime.getRuntime().availableProcessors());
        json.addProperty(
                BOOT_ID,
                Files.isReadable(BOOT_ID_FILE) ? Files.readString(BOOT_ID_FILE).strip() : "");
        json.addProperty(ALLOWED_CORES, ResourceSampler.allowedCores());
        return json;
    }

    static long pidIn(final JsonObject announced) {
        return announced.get(PID).getAsLong();
    }

    static void requireSameTool(final JsonObject announced, final String who)
            throws IOException, Orchestrator.RunFailed {
        final JsonObject own = describe();
        for (final String name : new String[] {JDK, TOOL}) {
            if (!Objects.equals(announced.get(name), own.get(name))) {
                throw new Orchestrator.RunFailed(who + "의 " + (Objects.equals(name, JDK) ? "JDK 버전" : "도구 배포본")
                        + "이 다르다. 모든 머신에 같은 JDK와 같은 도구를 둔다. 명령을 실행한 쪽: " + own.get(name) + ", " + who + ": "
                        + announced.get(name));
            }
        }
    }

    static void addTo(final JsonObject run, final JsonObject server, final List<JsonObject> loadgens) {
        final JsonArray generators = new JsonArray();
        loadgens.forEach(loadgen -> generators.add(conditions(loadgen)));
        final JsonObject machines = new JsonObject();
        machines.add("server", conditions(server));
        machines.add("loadgens", generators);
        run.add("machines", machines);
        run.addProperty("sharedHost", loadgens.stream().anyMatch(loadgen -> sameHost(server, loadgen)));
    }

    static boolean cpuSaturated(final List<JsonObject> loadgens, final List<JsonObject> reports) {
        return loadgens.stream()
                .anyMatch(machine -> saturated(machine, List.of(machine), loadgens, reports)
                        || saturated(
                                machine,
                                loadgens.stream()
                                        .filter(other -> shareCores(machine, other))
                                        .toList(),
                                loadgens,
                                reports));
    }

    private static boolean saturated(
            final JsonObject machine,
            final List<JsonObject> sharing,
            final List<JsonObject> loadgens,
            final List<JsonObject> reports) {
        final double used = IntStream.range(0, reports.size())
                .filter(i -> sharing.contains(loadgens.get(i)))
                .mapToDouble(i -> reports.get(i)
                        .getAsJsonObject("resources")
                        .get(ResourceSampler.CPU_CORES)
                        .getAsDouble())
                .sum();
        final BitSet own = allowedCores(machine);
        final BitSet all = new BitSet();
        sharing.forEach(loadgen -> all.or(allowedCores(loadgen)));
        final int cores = all.equals(own) ? machine.get(CORES).getAsInt() : all.cardinality();
        return used >= CPU_LIMIT_SHARE * cores;
    }

    private static boolean shareCores(final JsonObject one, final JsonObject other) {
        return Objects.equals(one.get(BOOT_ID), other.get(BOOT_ID))
                && allowedCores(one).intersects(allowedCores(other));
    }

    private static BitSet allowedCores(final JsonObject machine) {
        final BitSet cores = new BitSet();
        for (final String range : machine.get(ALLOWED_CORES).getAsString().split(",", -1)) {
            final String[] ends = range.split("-", -1);
            cores.set(Integer.parseInt(ends[0]), Integer.parseInt(ends[ends.length - 1]) + 1);
        }
        return cores;
    }

    private static boolean sameHost(final JsonObject server, final JsonObject loadgen) {
        final String bootId = server.get(BOOT_ID).getAsString();
        return !bootId.isEmpty() && Objects.equals(bootId, loadgen.get(BOOT_ID).getAsString());
    }

    private static JsonObject conditions(final JsonObject announced) {
        final JsonObject json = new JsonObject();
        for (final String name : new String[] {JDK, "os", CORES}) {
            json.add(name, announced.get(name));
        }
        return json;
    }
}
