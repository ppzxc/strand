package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigInteger;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorSchemaChecks {

    private VectorSchemaChecks() {}

    static void setup(final Check check, final String path, final JsonElement element) {
        final JsonObject setup = CheckObjects.object(check, path, element, VectorSchema.SETUP_SHAPE);
        checkServerAuth(check, path, setup);
        checkNextStreamId(check, path, setup);
    }

    private static void checkServerAuth(final Check check, final String path, final JsonObject setup) {
        if (setup.has(VectorSchema.AUTH_FIELD)
                && (setup.getAsJsonObject(VectorSchema.AUTH_FIELD).has(VectorSchema.AUTH_DECISION)
                        || setup.getAsJsonObject(VectorSchema.AUTH_FIELD).has("lifetime_seconds"))
                && Objects.equals(setup.get(VectorSchema.ROLE_FIELD).getAsString(), "client")) {
            final JsonObject auth = setup.getAsJsonObject(VectorSchema.AUTH_FIELD);
            final String field = auth.has(VectorSchema.AUTH_DECISION) ? VectorSchema.AUTH_DECISION : "lifetime_seconds";
            throw check.failAt(
                    Check.child(Check.child(path, VectorSchema.AUTH_FIELD), field), "서버 인증 설정은 서버 역할에서만 쓸 수 있다");
        }
    }

    private static void checkNextStreamId(final Check check, final String path, final JsonObject setup) {
        if (setup.has(VectorSchema.NEXT_STREAM_ID)) {
            final boolean client =
                    Objects.equals(setup.get(VectorSchema.ROLE_FIELD).getAsString(), "client");
            final BigInteger next =
                    new BigInteger(setup.get(VectorSchema.NEXT_STREAM_ID).getAsString());
            if (next.testBit(0) != client) {
                throw check.failAt(
                        Check.child(path, VectorSchema.NEXT_STREAM_ID),
                        "role이 " + (client ? "client이면 홀수" : "server이면 짝수") + "여야 한다: " + next);
            }
        }
    }

    static void localResult(final Check check, final String path, final JsonObject event) {
        if (event.has(VectorSchema.STREAM_ID_FIELD)) {
            return;
        }
        final String status = event.get("status").getAsString();
        if (!Objects.equals(status, "UNAVAILABLE")
                && !Objects.equals(status, "CANCELLED")
                && !Objects.equals(status, "DEADLINE_EXCEEDED")) {
            throw check.failAt(
                    Check.child(path, "status"),
                    "stream_id 없는 result의 status는 UNAVAILABLE, CANCELLED, DEADLINE_EXCEEDED 중 하나여야 한다");
        }
        if (!Objects.equals(event.get("certainty").getAsString(), "not_processed")) {
            throw check.failAt(Check.child(path, "certainty"), "stream_id 없는 result의 certainty는 not_processed여야 한다");
        }
    }

    static void steps(final Check check, final String path, final JsonElement element) {
        final JsonArray array = CheckArrays.array(check, path, element);
        if (array.isEmpty()) {
            throw check.failAt(path, "하나 이상이어야 한다");
        }
        for (int i = 0; i < array.size(); i++) {
            final String stepPath = Check.item(path, i);
            CheckObjects.objectNamedBy(
                    check, stepPath, array.get(i), StepKind.TAG, StepKind.LABEL, StepKind.SHAPES_BY_NAME);
        }
    }

    static void frames(final Check check, final String path, final JsonElement element) {
        final JsonArray array = CheckArrays.array(check, path, element);
        for (int i = 0; i < array.size(); i++) {
            frame(check, Check.item(path, i), array.get(i));
        }
    }

    static void events(final Check check, final String path, final JsonElement element) {
        final JsonArray array = CheckArrays.array(check, path, element);
        for (int i = 0; i < array.size(); i++) {
            final String eventPath = Check.item(path, i);
            final JsonObject event = CheckObjects.objectNamedBy(
                    check, eventPath, array.get(i), EventKind.TAG, VectorSchema.EVENT_LABEL, EventKind.shapesByName());
            if (Objects.equals(event.get(EventKind.TAG).getAsString(), "result")) {
                localResult(check, eventPath, event);
            }
        }
    }

    private static void frame(final Check check, final String path, final JsonElement element) {
        final JsonElement type = CheckObjects.tag(check, path, element, VectorSchema.FRAME_TAG);
        final String typePath = Check.child(path, VectorSchema.FRAME_TAG);
        final Shape shape;
        if (Check.isString(type)) {
            shape = CheckObjects.shapeFor(
                    check, typePath, VectorSchema.FRAME_LABEL, FrameQuery.shapesByName(), type.getAsString());
        } else {
            VectorSchema.APP_TYPE.check(check, typePath, type);
            shape = FrameQuery.applicationShape();
        }
        final JsonObject frame = CheckObjects.object(check, path, element, shape);
        if (Objects.equals(VectorSchema.frameType(frame), "AUTH")) {
            authFrame(check, path, frame);
        }
    }

    private static void authFrame(final Check check, final String path, final JsonObject frame) {
        if (VectorSchema.hasFlag(frame, "ACK")) {
            for (final String field : new String[] {"mechanism", "credentials"}) {
                if (frame.has(field)) {
                    throw check.failAt(
                            Check.child(path, field), "AUTH(ACK) 항목에는 " + field + "를 쓸 수 없다(ACK이면 params만 쓴다)");
                }
            }
        } else {
            if (!frame.has("mechanism")) {
                throw check.failAt(path, "필수 필드 누락: mechanism (ACK가 아닌 AUTH 항목)");
            }
            if (frame.has("params")) {
                throw check.failAt(Check.child(path, "params"), "ACK가 아닌 AUTH 항목에는 params를 쓸 수 없다(params는 ACK일 때만 쓴다)");
            }
        }
    }
}
