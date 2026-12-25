package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@SuppressWarnings("NullAway.Init")
class NettyEngineClockTest {
    private static final long ACK_TIMEOUT_MS = 1000;
    private static final long IDLE_INTERVAL_MS = 3000;
    private static final int PING_FRAME_TYPE = 0x0002;
    private static final int ACK_FLAG = 0x01;
    private static final int FRAME_HEADER_SIZE = 20;
    private static final int PING_FRAME = FRAME_HEADER_SIZE + 8;
    private static final int FLOOD_SIZE = 20_000;
    private static final byte[] BODY = new byte[20];

    private NettyEngineRig rig;
    private final ByteArrayOutputStream swallowed = new ByteArrayOutputStream();

    @AfterEach
    void tearDown() throws IOException {
        rig.close();
    }

    private static NettyEngineRig.Tuning tuning(final UnaryOperator<EndpointConfig> config) {
        return new NettyEngineRig.Tuning().config(config);
    }

    private RequestHandle send() {
        return rig.local().request(Request.of(NettyEngineRig.TYPE, BODY));
    }

    private int pingsWritten() {
        final byte[] more = rig.testChannel().swallowedBytes();
        swallowed.write(more, 0, more.length);
        final byte[] all = swallowed.toByteArray();
        final ByteBuffer frames = ByteBuffer.wrap(all);
        int count = 0;
        while (frames.remaining() >= FRAME_HEADER_SIZE) {
            final int start = frames.position();
            final int length = frames.getInt();
            final int type = Short.toUnsignedInt(frames.getShort());
            final boolean ack = (frames.get() & ACK_FLAG) != 0;
            if (type == PING_FRAME_TYPE && !ack) {
                count++;
            }
            final int end = start + Integer.BYTES + length;
            if (end > frames.limit()) {
                break;
            }
            frames.position(end);
        }
        return count;
    }

    private static byte[] pingFrame() {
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

    @Test
    void whenThePeerNeverAcknowledgesTheConnectionEndsAndEveryPendingRequestEnds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(
                tuning(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS))
                        .closeFinish(Duration.ofMillis(100)));
        rig.testChannel().mute();
        final RequestHandle first = send();
        final RequestHandle second = send();
        rig.loop().settleLoop();

        rig.loop().tick(IDLE_INTERVAL_MS);
        rig.loop().tick(ACK_TIMEOUT_MS);
        softly.assertThat(first.result().isDone()).isFalse();

        rig.loop().tick(5);
        rig.loop().tick(100);
        softly.assertThat(rig.local().result(first.result()).status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertThat(rig.local().result(second.result()).status()).isEqualTo(Status.UNAVAILABLE);
        softly.assertAll();
    }

    @Test
    void anAcknowledgementReadInTheSameStepAsTheElapsedTimeIsNotMistakenForATimeout()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(
                tuning(config -> config.ackTimeoutMs(ACK_TIMEOUT_MS).idleIntervalMs(IDLE_INTERVAL_MS))
                        .closeFinish(Duration.ofMillis(100)));
        rig.testChannel().mute();
        rig.loop().tick(IDLE_INTERVAL_MS);
        final byte[] ping = rig.testChannel().swallowedBytes();
        softly.assertThat(ping).isNotEmpty();
        final byte[] acknowledgement = rig.peer().receive(ping);
        softly.assertThat(acknowledgement).isNotEmpty();

        rig.loop().inSameStep(() -> rig.loop().advanceClock(Duration.ofSeconds(5)), acknowledgement);
        rig.loop().tick(IDLE_INTERVAL_MS - 1);
        softly.assertThat(rig.testChannel().swallowedBytes()).isEmpty();
        rig.loop().tick(1);

        final byte[] after = rig.testChannel().swallowedBytes();
        softly.assertThat(after).hasSize(PING_FRAME);
        softly.assertThat(((after[4] & 0xFF) << 8) | (after[5] & 0xFF)).isEqualTo(PING_FRAME_TYPE);
        softly.assertThat(rig.local().closed()).isFalse();
        softly.assertAll();
    }

    @Test
    void anIdleConnectionSendsAnIdlePing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning(config -> config.idleIntervalMs(IDLE_INTERVAL_MS)));
        rig.testChannel().mute();
        softly.assertThat(pingsWritten()).isZero();

        rig.loop().tick(IDLE_INTERVAL_MS - 1);
        softly.assertThat(pingsWritten()).isZero();

        rig.loop().tick(1);
        softly.assertThat(pingsWritten()).isEqualTo(1);
        softly.assertAll();
    }

    @Test
    void theEngineWakesItselfForTheNextDeadlineWithoutAnyInput()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        rig = NettyEngineRig.client(tuning(config -> config.idleIntervalMs(0)));
        final RequestHandle handle = rig.local()
                .request(Request.of(NettyEngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
        rig.peer().awaitRequests(1);

        rig.loop().advanceClock(Duration.ofMillis(105));

        assertThat(rig.local().result(handle.result()).status()).isEqualTo(Status.DEADLINE_EXCEEDED);
    }

    @Test
    void aFloodOfInputDoesNotStarveTheClockAndTheRestIsReadOnTheFollowingSteps()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        rig = NettyEngineRig.client(tuning(config ->
                        config.maxFrameSize(16_384).maxConcurrentStreams(2).idleIntervalMs(0))
                .perConnection(10_000));
        rig.testChannel().capacity(0);
        final RequestHandle handle = rig.local()
                .request(Request.of(NettyEngineRig.TYPE, BODY), RequestOptions.deadlineAfter(Duration.ofMillis(100)));
        rig.loop().awaitStalls(1);
        final AtomicLong writtenWhenEnded = new AtomicLong(-1);
        handle.result().observe(result -> writtenWhenEnded.set(rig.testChannel().written()));

        rig.loop().advanceClock(Duration.ofMillis(105));
        final CompletableFuture<@Nullable Void> flood = rig.sockets().flood(FLOOD_SIZE, index -> pingFrame());

        softly.assertThat(rig.local().result(handle.result()).status()).isEqualTo(Status.DEADLINE_EXCEEDED);
        NettyRigSupport.awaitTrue(() -> !rig.loop().autoReadEnabled());
        softly.assertThat(flood.isDone()).isFalse();

        rig.testChannel().addCapacity(100_000_000);
        flood.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        NettyRigSupport.awaitTrue(() -> rig.testChannel().written() >= (long) FLOOD_SIZE * PING_FRAME);
        softly.assertAll();
    }
}
