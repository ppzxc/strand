package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class EndpointStreamSplitTest {

    private static final String GOLDEN_RESOURCE = "stream-split-golden.txt";
    private static final int REQUEST_TYPE = 0x0100;
    private static final int RESERVED_TYPE = 0x0006;
    private static final int MAX_FRAME_SIZE = 1_048_576;

    private static final int EXHAUSTIVE_LIMIT = 2000;

    private static final class Case {
        final Supplier<Endpoint> endpoint;
        final byte[] stream;

        Case(final Supplier<Endpoint> endpoint, final byte[] stream) {
            this.endpoint = endpoint;
            this.stream = stream;
        }
    }

    private static Supplier<Endpoint> server(final EndpointConfig config) {
        return () -> Drive.server(config);
    }

    private static byte[] establishing(final EndpointConfig peer) {
        return join(
                Frames.preface(),
                Frames.hello(peer),
                Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]),
                Frames.auth("ANONYMOUS", new byte[0]));
    }

    private static Map<String, Case> cases() {
        final EndpointConfig defaults = EndpointConfig.defaults();
        final EndpointConfig big = EndpointConfig.defaults().maxFrameSize(MAX_FRAME_SIZE);
        final byte[] established = establishing(defaults);
        final Map<String, Case> cases = new LinkedHashMap<>();
        cases.put(
                "valid-server",
                new Case(
                        server(defaults),
                        join(
                                established,
                                Frames.request(REQUEST_TYPE, 1, new byte[0]),
                                Frames.control(FrameType.PING, 0, new byte[] {1, 2, 3, 4, 5, 6, 7, 8}),
                                Frames.request(REQUEST_TYPE, 3, filled(300, 7)),
                                Frames.control(RESERVED_TYPE, 0, new byte[0]),
                                Frames.request(REQUEST_TYPE, 5, filled(5000, 9)),
                                Frames.reset(3, ErrorCode.CANCEL),
                                Frames.request(REQUEST_TYPE, 7, filled(1, 1)),
                                Frames.close(ErrorCode.NO_ERROR, 0))));
        cases.put(
                "bad-length-then-request",
                new Case(
                        server(defaults), join(established, Frames.request(REQUEST_TYPE, 1, filled(40, 3)), new byte[] {
                            0, 0, 0, 5, 0x01, 0x00, 0, 0, 0, 0
                        })));

        cases.put(
                "bad-length-close",
                new Case(
                        server(defaults), join(established, Frames.request(REQUEST_TYPE, 1, filled(10, 2)), new byte[] {
                            0, 0, 0, 5, 0x00, 0x03, 0, 0, 0, 0
                        })));
        cases.put("oversized-length-request", new Case(server(defaults), join(established, new byte[] {
            0, 0x20, 0, 0, 0x01, 0x00, 0, 0, 0, 0
        })));
        cases.put("oversized-length-close", new Case(server(defaults), join(established, new byte[] {
            0, 0x20, 0, 0, 0x00, 0x03, 0, 0, 0, 0
        })));
        final byte[] badPreface = Frames.preface();
        badPreface[3] = 0x00;
        cases.put("bad-preface", new Case(server(defaults), join(badPreface, Frames.hello(defaults))));
        cases.put(
                "first-frame-not-hello",
                new Case(
                        server(defaults),
                        join(
                                Frames.preface(),
                                Frames.control(FrameType.PING, 0, new byte[8]),
                                Frames.hello(defaults))));
        cases.put("first-frame-tiny-length", new Case(server(defaults), join(Frames.preface(), new byte[] {
            0, 0, 0, 3, 0x00, 0x01, 0, 0
        })));
        cases.put(
                "client-role",
                new Case(
                        () -> Endpoint.client(defaults),
                        join(
                                Frames.hello(defaults),
                                Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]),
                                Frames.control(FrameType.AUTH, Flags.ACK, new byte[0]),
                                Frames.request(REQUEST_TYPE, 2, filled(50, 4)),
                                Frames.control(FrameType.PING, 0, new byte[8]),
                                Frames.request(REQUEST_TYPE, 4, filled(2000, 5)))));

        cases.put(
                "big-frame-then-small",
                new Case(
                        server(big),
                        join(
                                establishing(big),
                                Frames.request(REQUEST_TYPE, 1, filled(131_072, 5)),
                                Frames.control(FrameType.PING, 0, new byte[8]),
                                Frames.request(REQUEST_TYPE, 3, filled(70_000, 6)),
                                Frames.request(REQUEST_TYPE, 5, filled(10, 7)),
                                Frames.close(ErrorCode.NO_ERROR, 0))));
        return cases;
    }

    private static byte[] filled(final int size, final int value) {
        final byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }

    private static byte[] join(final byte[]... parts) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    private static String observe(final Endpoint endpoint) {
        final StringBuilder out = new StringBuilder();
        for (final Event event : Drive.drainEvents(endpoint)) {
            out.append("event ")
                    .append(event.kind())
                    .append(' ')
                    .append(event.streamId())
                    .append(' ')
                    .append(event.status())
                    .append(' ')
                    .append(event.type())
                    .append('\n');
        }
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            out.append("message ").append(Arrays.toString(message.bytes())).append('\n');
        }
        return out.toString();
    }

    private static String receivedAs(final Case c, final List<Integer> sizes, final boolean overwriteAfterEach) {
        final Endpoint endpoint = c.endpoint.get();
        int at = 0;
        for (final int size : sizes) {
            final byte[] chunk = Arrays.copyOfRange(c.stream, at, at + size);
            Drive.receive(endpoint, chunk);
            if (overwriteAfterEach) {
                Arrays.fill(chunk, (byte) 0xFF);
            }
            at += size;
        }
        return observe(endpoint);
    }

    private static String receivedWhole(final Case c) {
        return receivedAs(c, Collections.singletonList(c.stream.length), false);
    }

    private static List<Integer> oneByteEach(final int length) {
        final List<Integer> sizes = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            sizes.add(1);
        }
        return sizes;
    }

    private static List<Integer> randomSizes(final int length, final long seed, final int maxPiece) {
        final Random random = new Random(seed);
        final List<Integer> sizes = new ArrayList<>();
        int remaining = length;
        while (remaining > 0) {
            final int size = Math.min(remaining, 1 + random.nextInt(random.nextBoolean() ? 8 : maxPiece));
            sizes.add(size);
            remaining -= size;
        }
        return sizes;
    }

    private static List<Integer> splitPoints(final int length) {
        final List<Integer> points = new ArrayList<>();
        if (length <= EXHAUSTIVE_LIMIT) {
            for (int point = 1; point < length; point++) {
                points.add(point);
            }
            return points;
        }
        final int[] around = {1, 3, 4, 5, 6, 7, 8, 9, 19, 20, 21, 24, 65_536, 131_072, 131_073};
        for (final int offset : new int[] {0, 40, 60}) {
            for (final int k : around) {
                final int point = offset + k;
                if (point > 0 && point < length) {
                    points.add(point);
                }
            }
        }
        points.add(length / 2);
        points.add(length - 1);
        return points;
    }

    private static void assertSplitInvariant(final Case c) {
        final String whole = receivedWhole(c);
        final int length = c.stream.length;
        for (final int point : splitPoints(length)) {
            assertThat(receivedAs(c, Arrays.asList(point, length - point), false))
                    .as("둘로 나눈 지점 %d", point)
                    .isEqualTo(whole);
        }
        if (length <= EXHAUSTIVE_LIMIT) {
            assertThat(receivedAs(c, oneByteEach(length), false)).as("1바이트씩").isEqualTo(whole);
        }
        final int maxPiece = length <= EXHAUSTIVE_LIMIT ? 700 : 5000;
        for (long seed = 1; seed <= 20; seed++) {
            final List<Integer> sizes = randomSizes(length, seed, maxPiece);
            assertThat(receivedAs(c, sizes, false)).as("무작위 조각 시드 %d", seed).isEqualTo(whole);
            assertThat(receivedAs(c, sizes, true))
                    .as("조각마다 호출자 배열을 덮어써도, 시드 %d", seed)
                    .isEqualTo(whole);
        }
    }

    @Test
    void everyCaseGivesSameResultWhereverItIsSplit() {
        for (final Map.Entry<String, Case> entry : cases().entrySet()) {
            try {
                assertSplitInvariant(entry.getValue());
            } catch (AssertionError e) {
                throw new AssertionError(entry.getKey() + ": " + e.getMessage(), e);
            }
        }
    }

    @Test
    void casesReachTheirBranches() {
        final Map<String, Case> cases = cases();
        assertThat(receivedWhole(cases.get("valid-server")))
                .contains("event REQUEST_RECEIVED 1 ")
                .contains("event REQUEST_RECEIVED 5 ");
        for (final String closing : new String[] {
            "bad-length-then-request",
            "bad-length-close",
            "oversized-length-request",
            "oversized-length-close",
            "bad-preface",
            "first-frame-not-hello",
            "first-frame-tiny-length"
        }) {
            assertThat(receivedWhole(cases.get(closing))).as(closing).contains("event CLOSED");
        }
        assertThat(receivedWhole(cases.get("client-role"))).contains("event REQUEST_RECEIVED 2 ");
        assertThat(receivedWhole(cases.get("big-frame-then-small")))
                .contains("event REQUEST_RECEIVED 1 ")
                .contains("event REQUEST_RECEIVED 3 ")
                .contains("event REQUEST_RECEIVED 5 ");
    }

    @Test
    void wholeStreamResultMatchesGoldenMaster() {
        final List<String> actual = new ArrayList<>();
        for (final Map.Entry<String, Case> entry : cases().entrySet()) {
            actual.add(entry.getKey() + " " + Golden.sha256(receivedWhole(entry.getValue())));
        }
        assertThat(actual).isEqualTo(Golden.lines(GOLDEN_RESOURCE, actual));
    }
}
