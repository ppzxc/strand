package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

final class Machine {
    private static final String PID = "pid";
    private static final String JDK = "jdk";
    private static final String TOOL = "tool";
    private static final String BOOT_ID = "bootId";
    private static final Path BOOT_ID_FILE = Paths.get("/proc/sys/kernel/random/boot_id");

    private Machine() {}

    static JsonObject describe() throws IOException {
        final JsonObject json = new JsonObject();
        json.addProperty(PID, ProcessHandle.current().pid());
        json.addProperty(JDK, System.getProperty("java.vm.name") + " " + Runtime.version());
        json.addProperty(TOOL, toolFingerprint());
        json.addProperty("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        json.addProperty("cores", Runtime.getRuntime().availableProcessors());
        json.addProperty(
                BOOT_ID,
                Files.isReadable(BOOT_ID_FILE) ? Files.readString(BOOT_ID_FILE).strip() : "");
        return json;
    }

    static long pidIn(final JsonObject announced) {
        return announced.get(PID).getAsLong();
    }

    static String classPath() {
        return String.join(
                File.pathSeparator,
                classPathEntries()
                        .map(entry -> entry.toAbsolutePath().toString())
                        .toList());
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

    private static boolean sameHost(final JsonObject server, final JsonObject loadgen) {
        final String bootId = server.get(BOOT_ID).getAsString();
        return !bootId.isEmpty() && Objects.equals(bootId, loadgen.get(BOOT_ID).getAsString());
    }

    private static JsonObject conditions(final JsonObject announced) {
        final JsonObject json = new JsonObject();
        for (final String name : new String[] {JDK, "os", "cores"}) {
            json.add(name, announced.get(name));
        }
        return json;
    }

    private static Stream<Path> classPathEntries() {
        return Stream.of(System.getProperty("java.class.path").split(File.pathSeparator, -1))
                .map(Paths::get);
    }

    private static String toolFingerprint() throws IOException {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (final Path entry : classPathEntries().filter(Files::exists).toList()) {
                addFiles(digest, entry);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("도구 배포본의 지문을 계산하지 못했다", e);
        }
    }

    private static void addFiles(final MessageDigest digest, final Path entry) throws IOException {
        try (Stream<Path> files = Files.walk(entry)) {
            for (final Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                digest.update(file.toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(file));
            }
        }
    }
}
