package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class EngineClockFixture {
    static final long ACK_TIMEOUT_MS = 1000;
    static final long IDLE_INTERVAL_MS = 3000;
    static final int PING_FRAME_TYPE = 0x0002;
    static final int ACK_FLAG = 0x01;
    static final int FRAME_HEADER_SIZE = 20;
    static final int FLOOD_SIZE = 20_000;
    static final byte[] BODY = new byte[20];

    final FloodPassage flood = new FloodPassage();

    @Nullable
    EngineRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    static EngineRigTuning tuning(final UnaryOperator<EndpointConfig> config) {
        return new EngineRigTuning().config(config);
    }

    RequestHandle send() {
        return rig.controls().connectionControl().request(Request.of(EngineRig.TYPE, BODY));
    }

    void tick(final long millis) {
        rig.controls().clockControl().advance(Duration.ofMillis(millis));
        rig.controls().driver().settle();
    }

    void respondIfOpen(final SoftAssertions softly, final RequestHandle handle, final boolean closed) {
        if (!closed) {
            rig.controls()
                    .driver()
                    .peerRespond(rig.controls().peerWire().requestStreams().get(0), 0, new byte[] {1});
            final boolean done = handle.result().isDone();
            softly.assertThat(done).isTrue();
            RequestResultAssertions.certaintyWhenDone(softly, handle.result(), done, Certainty.RESPONSE);
        }
    }

    byte[] pingAndAdvanceClockOnFirstFrame(final int index) {
        if (index == 0) {
            rig.controls().clockControl().advance(Duration.ofMillis(105));
        }
        return pingFrame();
    }

    int pingsWritten() {
        int count = 0;
        for (final byte[] frame : rig.controls().passageControl().writes().written()) {
            final int type = ((frame[4] & 0xFF) << 8) | (frame[5] & 0xFF);
            final boolean ack = (frame[6] & ACK_FLAG) != 0;
            if (type == PING_FRAME_TYPE && !ack) {
                count++;
            }
        }
        return count;
    }

    static byte[] pingFrame() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int length = FRAME_HEADER_SIZE - 4 + 8;
        out.write(length >>> 24);
        out.write(length >>> 16);
        out.write(length >>> 8);
        out.write(length);
        out.write(PING_FRAME_TYPE >>> 8);
        out.write(PING_FRAME_TYPE);
        out.write(0);
        out.write(0);
        for (int i = 0; i < 12; i++) {
            out.write(0);
        }
        final byte[] payload = new byte[8];
        out.write(payload, 0, payload.length);
        return out.toByteArray();
    }

    static void waitFor(final BooleanSupplier condition) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean() && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(2);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }
}
