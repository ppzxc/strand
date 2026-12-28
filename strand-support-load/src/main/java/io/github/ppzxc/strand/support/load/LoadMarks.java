package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

final class LoadMarks {
    static final String PHASE = "PHASE ";
    static final String FINISHED = "FINISHED";

    private final RunConfig config;
    private final PrintStream control;
    private final Queue<JsonObject> soakSamples = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean sampling = new AtomicBoolean();
    private @Nullable JsonObject resourceStart;
    private @Nullable JsonObject resourceEnd;

    LoadMarks(final RunConfig config, final PrintStream control) {
        this.config = config;
        this.control = control;
    }

    void enter(final String phase) throws IOException {
        if (resourceStart == null) {
            resourceStart = ResourceSampler.sample();
            if (config.soak) {
                sampleUntilFinished();
            }
        }
        announce(PHASE + phase);
    }

    boolean entered() {
        return resourceStart != null;
    }

    void finish() throws IOException {
        resourceEnd = ResourceSampler.sample();
        sampling.set(false);
        announce(FINISHED);
    }

    void addTo(final JsonObject result) {
        final JsonObject resources =
                ResourceSampler.delta(Objects.requireNonNull(resourceStart), Objects.requireNonNull(resourceEnd));
        result.add("resources", resources);
        result.addProperty("loadgenCpuSaturated", ResourceSampler.cpuSaturated(resources));
        if (config.soak) {
            final JsonArray samples = new JsonArray();
            soakSamples.forEach(samples::add);
            result.add("samples", samples);
        }
    }

    private void sampleUntilFinished() {
        sampling.set(true);
        final Thread thread = new Thread(() -> {
            while (sampling.get()) {
                try {
                    soakSamples.add(ResourceSampler.sample());
                    Thread.sleep(config.sampleInterval);
                } catch (IOException | InterruptedException e) {
                    return;
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    private void announce(final String line) {
        control.println(line);
        control.flush();
    }
}
