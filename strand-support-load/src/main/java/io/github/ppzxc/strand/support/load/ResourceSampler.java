package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

final class ResourceSampler {
    static final String NANO_TIME = "nanoTime";
    static final String CPU_NANOS = "cpuNanos";
    static final String RSS_BYTES = "rssBytes";
    static final String THREADS = "threads";
    static final String ALLOCATED_BYTES = "allocatedBytes";
    static final String HEAP_USED_BYTES = "heapUsedBytes";
    static final String GC_COUNT = "gcCount";
    static final String GC_TIME_MILLIS = "gcTimeMillis";
    static final String PHASE = "phase";
    static final String CPU_CORES = "cpuCores";
    private static final String ALLOWED_CORES = "Cpus_allowed_list:";
    private static final Path PROC_STATUS = Paths.get("/proc/self/status");

    private ResourceSampler() {}

    static @Nullable String unavailableReason() {
        return Files.isReadable(PROC_STATUS) ? null : "자원 수집(RSS)은 /proc/self/status가 필요하다(Linux). 이 환경에는 없다";
    }

    static String allowedCores() throws IOException {
        try (Stream<String> lines = Files.lines(PROC_STATUS)) {
            return lines.filter(line -> line.startsWith(ALLOWED_CORES))
                    .map(line -> line.substring(ALLOWED_CORES.length()).strip())
                    .findFirst()
                    .orElseThrow(() -> new IOException("/proc/self/status에 " + ALLOWED_CORES + "가 없다"));
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    static JsonObject sample() throws IOException {
        final JsonObject sample = new JsonObject();
        sample.addProperty(NANO_TIME, System.nanoTime());
        sample.addProperty(
                CPU_NANOS, ((OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime());
        sample.addProperty(RSS_BYTES, rssBytes());
        final ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        sample.addProperty(THREADS, threads.getThreadCount());
        long allocated = 0;
        for (final long bytes : threads.getThreadAllocatedBytes(threads.getAllThreadIds())) {
            allocated += Math.max(0, bytes);
        }
        sample.addProperty(ALLOCATED_BYTES, allocated);
        sample.addProperty(
                HEAP_USED_BYTES,
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        addGarbageCollectionMetrics(sample);
        return sample;
    }

    private static void addGarbageCollectionMetrics(final JsonObject sample) {
        long gcCount = 0;
        long gcTime = 0;
        for (final GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount());
            gcTime += Math.max(0, gc.getCollectionTime());
        }
        sample.addProperty(GC_COUNT, gcCount);
        sample.addProperty(GC_TIME_MILLIS, gcTime);
    }

    static JsonObject delta(final JsonObject start, final JsonObject end) {
        final double wallSeconds =
                (end.get(NANO_TIME).getAsLong() - start.get(NANO_TIME).getAsLong()) / 1e9;
        final double cpuSeconds =
                (end.get(CPU_NANOS).getAsLong() - start.get(CPU_NANOS).getAsLong()) / 1e9;
        final JsonObject resources = new JsonObject();
        resources.addProperty("cpuSeconds", cpuSeconds);
        resources.addProperty(CPU_CORES, wallSeconds > 0 ? cpuSeconds / wallSeconds : 0);
        resources.addProperty(RSS_BYTES, end.get(RSS_BYTES).getAsLong());
        resources.addProperty(
                "rssGrowthBytes",
                end.get(RSS_BYTES).getAsLong() - start.get(RSS_BYTES).getAsLong());
        resources.addProperty(THREADS, end.get(THREADS).getAsInt());
        resources.addProperty(HEAP_USED_BYTES, end.get(HEAP_USED_BYTES).getAsLong());
        resources.addProperty(
                GC_COUNT, end.get(GC_COUNT).getAsLong() - start.get(GC_COUNT).getAsLong());
        resources.addProperty(
                GC_TIME_MILLIS,
                end.get(GC_TIME_MILLIS).getAsLong() - start.get(GC_TIME_MILLIS).getAsLong());
        resources.addProperty(
                ALLOCATED_BYTES,
                Math.max(
                        0,
                        end.get(ALLOCATED_BYTES).getAsLong()
                                - start.get(ALLOCATED_BYTES).getAsLong()));
        return resources;
    }

    static JsonObject byPhase(final List<JsonObject> samples) {
        final JsonObject phases = new JsonObject();
        for (final JsonObject sample : samples) {
            final String phase = sample.get(PHASE).getAsString();
            if (!phases.has(phase)) {
                phases.add(phase, phaseResources(samples, phase));
            }
        }
        return phases;
    }

    private static JsonObject phaseResources(final List<JsonObject> samples, final String phase) {
        final List<JsonObject> inPhase = samples.stream()
                .dropWhile(sample -> !Objects.equals(sample.get(PHASE).getAsString(), phase))
                .toList();
        final long own = inPhase.stream()
                .takeWhile(sample -> Objects.equals(sample.get(PHASE).getAsString(), phase))
                .count();
        final List<JsonObject> untilNext = inPhase.stream().limit(own + 1).toList();
        final JsonObject resources = delta(untilNext.get(0), untilNext.get(untilNext.size() - 1));
        resources.addProperty(
                "peakRssBytes",
                untilNext.stream()
                        .mapToLong(sample -> sample.get(RSS_BYTES).getAsLong())
                        .max()
                        .orElse(0));
        resources.addProperty("samples", untilNext.size());
        return resources;
    }

    private static long rssBytes() throws IOException {
        for (final String line : Files.readAllLines(PROC_STATUS, StandardCharsets.UTF_8)) {
            if (line.startsWith("VmRSS:")) {
                final String digits = line.replaceAll("[^0-9]", "");
                return Long.parseLong(digits) * 1024;
            }
        }
        throw new IOException("/proc/self/status에 VmRSS가 없다");
    }
}
