package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorCrossCheck {
    private VectorCrossCheck() {}

    static void check(final Check check, final JsonObject vector) {
        final JsonObject setup = vector.getAsJsonObject("setup");
        final String transport =
                setup.has("transport") ? setup.get("transport").getAsString() : VectorSchema.DEFAULT_TRANSPORT;
        final JsonArray steps = vector.getAsJsonArray(VectorSchema.STEPS_FIELD);
        final boolean server = Objects.equals(setup.get(VectorSchema.ROLE_FIELD).getAsString(), "server");
        final boolean established = setup.get("established").getAsBoolean();
        final boolean[] authAckReceived = AuthGate.ackReceivedThrough(vector);
        boolean authGateOpen = established;
        final Set<String> requestNames = new HashSet<>();
        for (int index = 0; index < steps.size(); index++) {
            final JsonObject step = steps.get(index).getAsJsonObject();
            final StepKind kind = StepKind.of(step);
            checkRequest(check, index, step, kind, requestNames);
            checkCancel(check, index, step, kind, requestNames);
            checkCredentialNotification(check, index, kind, server, authGateOpen);
            checkTransport(check, index, kind, transport);
            checkPing(check, index, kind, established, authGateOpen);
            rejectWebSocketClose(check, index, step, transport);
            authGateOpen |= server ? sendsAuthAck(step) : authAckReceived[index];
        }
    }

    private static void checkRequest(
            final Check check, final int index, final JsonObject step, final StepKind kind, final Set<String> names) {
        checkWriteLimit(check, index, step, kind);
        if (Objects.equals(kind.name(), StepKind.REQUEST_NAME) && step.has(StepKind.NAME_FIELD)) {
            final String name = step.get(StepKind.NAME_FIELD).getAsString();
            if (Java8Strings.isEmptyAfterTrim(name) || !names.add(name)) {
                throw check.failAt(
                        Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.NAME_FIELD),
                        "요청 이름은 비어 있지 않고 벡터 안에서 유일해야 한다");
            }
        }
    }

    private static void checkWriteLimit(
            final Check check, final int index, final JsonObject step, final StepKind kind) {
        if (Objects.equals(kind.name(), StepKind.REQUEST_NAME)
                && step.has(StepKind.WRITE_LIMIT_BYTES)
                && step.get(StepKind.WRITE_LIMIT_BYTES).getAsLong() >= VectorSchema.requestFrameSize(step)) {
            throw check.failAt(
                    Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.WRITE_LIMIT_BYTES),
                    "부분 쓰기 한도는 요청 프레임 크기보다 작아야 한다");
        }
    }

    private static void checkCancel(
            final Check check, final int index, final JsonObject step, final StepKind kind, final Set<String> names) {
        if (Objects.equals(kind.name(), StepKind.CANCEL_NAME)) {
            final boolean byStreamId = step.has(VectorSchema.STREAM_ID_FIELD);
            final boolean byName = step.has(StepKind.REQUEST_NAME);
            if (byStreamId == byName) {
                throw check.failAt(
                        Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.TAG),
                        "cancel은 stream_id 또는 request 이름 하나로 지정한다");
            }
            if (byName && !names.contains(step.get(StepKind.REQUEST_NAME).getAsString())) {
                throw check.failAt(
                        Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.REQUEST_NAME),
                        "앞에서 선언한 request 이름이어야 한다");
            }
        }
    }

    private static void checkCredentialNotification(
            final Check check, final int index, final StepKind kind, final boolean server, final boolean authGateOpen) {
        if (kind.isCredentialNotification() && (!server || !authGateOpen)) {
            throw check.failAt(
                    Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.TAG),
                    "자격 증명 통지는 서버 역할의 AUTH 관문 통과 뒤에만 쓸 수 있다");
        }
    }

    private static void checkTransport(
            final Check check, final int index, final StepKind kind, final String transport) {
        final String onlyOnTransport = kind.onlyOnTransport();
        if (onlyOnTransport != null && !onlyOnTransport.equals(transport)) {
            throw check.failAt(
                    Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.TAG),
                    "transport가 " + transport + "인 벡터에는 " + kind.name() + " 단계를 쓸 수 없다");
        }
    }

    private static void checkPing(
            final Check check,
            final int index,
            final StepKind kind,
            final boolean established,
            final boolean authGateOpen) {
        if (kind.sendsPing() && !established && !authGateOpen) {
            throw check.failAt(
                    Check.child(Check.item(VectorSchema.STEPS_FIELD, index), StepKind.TAG),
                    "established가 false인 벡터는 AUTH 관문 통과(서버 역할은 send의 AUTH ACK, 클라이언트 역할은 recv한 AUTH ACK) 이전에 ping 단계를 쓸 수 없다");
        }
    }

    private static void rejectWebSocketClose(
            final Check check, final int stepIndex, final JsonObject step, final String transport) {
        if (Objects.equals(transport, VectorSchema.TCP)) {
            final JsonArray send = step.getAsJsonArray(StepKind.SEND);
            for (int index = 0; index < send.size(); index++) {
                if (Objects.equals(VectorSchema.frameType(send.get(index).getAsJsonObject()), "WEBSOCKET_CLOSE")) {
                    throw check.failAt(
                            Check.child(
                                    Check.item(
                                            Check.child(Check.item(VectorSchema.STEPS_FIELD, stepIndex), StepKind.SEND),
                                            index),
                                    VectorSchema.FRAME_TAG),
                            "transport가 tcp인 벡터에는 WEBSOCKET_CLOSE 항목을 쓸 수 없다");
                }
            }
        }
    }

    private static boolean sendsAuthAck(final JsonObject step) {
        boolean sendsAuthAck = false;
        for (final JsonElement frame : step.getAsJsonArray(StepKind.SEND)) {
            final JsonObject sendFrame = frame.getAsJsonObject();
            if (Objects.equals(VectorSchema.frameType(sendFrame), "AUTH") && VectorSchema.hasFlag(sendFrame, "ACK")) {
                sendsAuthAck = true;
                break;
            }
        }
        return sendsAuthAck;
    }
}
