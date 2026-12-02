package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class FrameQuery {
    private FrameQuery() {}

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This ordered map builds the read-only frame schema in protocol declaration order.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, Shape> shapesByName() {
        final Map<String, Shape> shapes = new LinkedHashMap<>();
        for (final FrameKind kind : FrameCatalog.NAMED) {
            shapes.put(kind.name, kind.shape);
        }
        return Collections.unmodifiableMap(shapes);
    }

    static Shape applicationShape() {
        return FrameCatalog.APPLICATION_KIND.shape;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Support checks the package-private wire predicate stored on the application kind.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static boolean isSupported(final JsonObject frame) {
        final String type = VectorSchema.frameType(frame);
        final boolean supported;
        if (type != null) {
            supported = byName(type) != null;
        } else {
            supported = (!frame.has(FrameCatalog.FIELD_EXTENSIONS)
                            || frame.getAsJsonArray(FrameCatalog.FIELD_EXTENSIONS)
                                            .size()
                                    == 0)
                    && FrameCatalog.APPLICATION_KIND.onWire.test(
                            frame.get(FrameCatalog.FIELD_TYPE).getAsInt());
        }
        return supported;
    }

    static boolean hasSupportedFlags(final JsonObject frame) {
        return !frame.has(FrameCatalog.FIELD_FLAGS)
                || frame.getAsJsonArray(FrameCatalog.FIELD_FLAGS).size() == 0
                || VectorSchema.hasFlag(frame, FrameCatalog.ACK_FLAG_TEXT);
    }

    static @Nullable FrameKind byName(final String name) {
        @Nullable FrameKind found = null;
        for (final FrameKind kind : FrameCatalog.NAMED) {
            if (kind.name.equals(name)) {
                found = kind;
                break;
            }
        }
        return found;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static FrameKind of(final JsonObject frame) {
        final String type = VectorSchema.frameType(frame);
        final FrameKind result;
        if (type == null) {
            result = FrameCatalog.APPLICATION_KIND;
        } else {
            final FrameKind kind = byName(type);
            if (kind == null) {
                throw new IllegalArgumentException("알 수 없는 프레임 종류: " + type);
            }
            result = kind;
        }
        return result;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Expected text calls the package-private field formatter stored on the catalog kind.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static String expected(final JsonObject frame) {
        final FrameKind kind = of(frame);
        return FrameDescribe.format(kind.name, kind.expectedFields.apply(frame));
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Encoding calls the package-private encoder stored on the catalog kind.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static byte[] encode(final JsonObject frame) {
        final FrameKind kind = of(frame);
        if (kind.encoder == null) {
            throw new IllegalArgumentException(kind.name + "은 바이트로 인코딩하지 않는다");
        }
        return kind.encoder.apply(frame);
    }

    static String webSocketClose(final int code) {
        return FrameDescribe.format(FrameCatalog.WEBSOCKET_CLOSE, webSocketCloseFields(code));
    }

    static Fields webSocketCloseFields(final int code) {
        return new Fields().with("code", String.valueOf(code));
    }
}
