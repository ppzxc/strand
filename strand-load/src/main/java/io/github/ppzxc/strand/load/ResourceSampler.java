package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ResourceSampler {
    static final String NANO_TIME = "nanoTime";
    static final String CPU_NANOS = "cpuNanos";
    static final String RSS_BYTES = "rssBytes";
    static final String THREADS = "threads";
    static final String ALLOCATED_BYTES = "allocatedBytes";
    static final String HEAP_USED_BYTES = "heapUsedBytes";
    static final String GC_COUNT = "gcCount";
    static final String GC_TIME_MILLIS = "gcTimeMillis";
    private static final Path PROC_STATUS = Paths.get("/proc/self/status");

    private ResourceSampler() {}

    static @Nullable String unavailableReason() {
        return Files.isReadable(PROC_STATUS) ? null : "자원 수집(RSS)은 /proc/self/status가 필요하다(Linux). 이 환경에는 없다";
    }

    @SuppressWarnings({"InitializeInline", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires a block-start declaration section; metric sampling keeps assignments in their original order to preserve capture timing.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "ManagementFactory is the JDK entry point for the current process heap metric; this sampler reads that single runtime value.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject sample() throws IOException {
        final JsonObject sample;
        final ThreadMXBean threads;
        long allocated;
        sample = new JsonObject();
        sample.addProperty(NANO_TIME, System.nanoTime());
        sample.addProperty(
                CPU_NANOS, ((OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime());
        sample.addProperty(RSS_BYTES, rssBytes());
        threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        sample.addProperty(THREADS, threads.getThreadCount());
        allocated = 0;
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

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "InitializeInline starts each garbage-collection accumulator at zero before the collector loop updates it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires a block-start declaration section; elapsed CPU and wall-time values keep their original calculation order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject delta(final JsonObject start, final JsonObject end) {
        final double wallSeconds;
        final double cpuSeconds;
        final JsonObject resources;
        wallSeconds = (end.get(NANO_TIME).getAsLong() - start.get(NANO_TIME).getAsLong()) / 1e9;
        cpuSeconds = (end.get(CPU_NANOS).getAsLong() - start.get(CPU_NANOS).getAsLong()) / 1e9;
        resources = new JsonObject();
        resources.addProperty("cpuSeconds", cpuSeconds);
        resources.addProperty("cpuCores", wallSeconds > 0 ? cpuSeconds / wallSeconds : 0);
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

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "The RSS digits are available only after the matching VmRSS line is read; PMD requires their declaration at the if-block start.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static long rssBytes() throws IOException {
        for (final String line : Files.readAllLines(PROC_STATUS, StandardCharsets.UTF_8)) {
            if (line.startsWith("VmRSS:")) {
                final String digits;
                digits = line.replaceAll("[^0-9]", "");
                return Long.parseLong(digits) * 1024;
            }
        }
        throw new IOException("/proc/self/status에 VmRSS가 없다");
    }
}
