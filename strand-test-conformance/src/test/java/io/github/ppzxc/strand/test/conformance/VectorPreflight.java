package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorPreflight {

    private VectorPreflight() {}

    static List<String> unsupportedFeatures(final ConformanceVector vector) {
        return unsupportedFeatures(vector, VectorRunner.DIRECT);
    }

    static List<String> unsupportedFeatures(final ConformanceVector vector, final VectorRunner.Medium medium) {
        final JsonObject setup = vector.setup();
        final List<String> unsupported = new ArrayList<>();
        final Set<String> supportedSetup = new HashSet<>(VectorSchema.setupKeys());
        unsupported.addAll(medium.unsupportedSetup(setup));
        for (final String key : setup.keySet()) {
            addIfUnsupported(unsupported, supportedSetup.contains(key), "setup." + key);
        }
        if (setup.has("config")) {
            for (final String key : setup.getAsJsonObject("config").keySet()) {
                addIfUnsupported(unsupported, Protocol.CONFIG_DEFAULTS.containsKey(key), "config." + key);
            }
        }
        for (final JsonObject step : vector.steps()) {
            collectUnsupportedStep(unsupported, step, setup, medium);
        }
        return Collections.unmodifiableList(new ArrayList<>(unsupported));
    }

    private static void collectUnsupportedStep(
            final List<String> unsupported,
            final JsonObject step,
            final JsonObject setup,
            final VectorRunner.Medium medium) {
        addIfUnsupported(
                unsupported, !(step.has("write_limit_bytes") && isWebSocket(setup)), "request.write_limit_bytes");
        final String kindName = step.get(StepKind.TAG).getAsString();
        final StepKind kind = StepKind.named(kindName);
        addIfUnsupported(unsupported, kind != null, "단계 " + kindName);
        if (kind != null) {
            for (final String unsupportedPart : kind.unsupportedParts(step)) {
                addIfUnsupported(unsupported, false, unsupportedPart);
            }
        }
        for (final JsonElement element : step.getAsJsonArray("send")) {
            final JsonObject frame = element.getAsJsonObject();
            addIfUnsupported(unsupported, FrameQuery.isSupported(frame), "프레임 " + frame.get("type"));
            addIfUnsupported(unsupported, medium.carriesFrame(frame), "프레임 " + frame.get("type"));
            addIfUnsupported(unsupported, FrameQuery.hasSupportedFlags(frame), "프레임 flags");
        }
        for (final JsonElement event : step.getAsJsonArray("events")) {
            addIfUnsupported(
                    unsupported,
                    EventKind.isSupported(event.getAsJsonObject().get("event").getAsString()),
                    "이벤트 " + event);
        }
    }

    private static void addIfUnsupported(final List<String> unsupported, final boolean supported, final String what) {
        if (!supported && !unsupported.contains(what)) {
            unsupported.add(what);
        }
    }

    static boolean isWebSocket(final JsonObject setup) {
        return setup.has("transport") && Objects.equals(setup.get("transport").getAsString(), VectorSchema.WEBSOCKET);
    }
}
