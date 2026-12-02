package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This unit test inspects its package-private endpoint and stream fixture to verify frame splitting.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class EndpointStreamSplitPart0 {

    static final String GOLDEN_RESOURCE = "stream-split-golden.txt";
    static final int REQUEST_TYPE = 0x0100;
    static final int RESERVED_TYPE = 0x0006;
    static final int MAX_FRAME_SIZE = 1_048_576;

    static final int EXHAUSTIVE_LIMIT = 2000;

    static final class SplitCase {
        final Supplier<Endpoint> endpoint;

        final byte[] stream;

        @SuppressWarnings("PMD.ArrayIsStoredDirectly")
        @PolicyException(
                rule = "PMD.ArrayIsStoredDirectly",
                reason = "Each fixture case owns its assembled stream, which the test only reads.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        SplitCase(final Supplier<Endpoint> endpoint, final byte[] stream) {
            this.endpoint = endpoint;
            this.stream = stream;
        }
    }

    static Supplier<Endpoint> server(final EndpointConfig config) {
        return () -> Drive.server(config);
    }

    static byte[] filled(final int size, final int value) {
        final byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }

    static byte[] join(final byte[]... parts) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    static byte[] establishing(final EndpointConfig peer) {
        return join(
                Frames.preface(),
                Frames.hello(peer),
                Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]),
                Frames.auth("ANONYMOUS", new byte[0]));
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered cases map preserves stable split-test names in one test fixture.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, SplitCase> cases() {
        final EndpointConfig defaults = EndpointConfig.defaults();
        final EndpointConfig big = EndpointConfig.defaults().maxFrameSize(MAX_FRAME_SIZE);
        final byte[] established = establishing(defaults);
        final Map<String, SplitCase> cases = new LinkedHashMap<>();
        cases.put(
                "valid-server",
                new SplitCase(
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
                new SplitCase(
                        server(defaults), join(established, Frames.request(REQUEST_TYPE, 1, filled(40, 3)), new byte[] {
                            0, 0, 0, 5, 0x01, 0x00, 0, 0, 0, 0
                        })));

        cases.put(
                "bad-length-close",
                new SplitCase(
                        server(defaults), join(established, Frames.request(REQUEST_TYPE, 1, filled(10, 2)), new byte[] {
                            0, 0, 0, 5, 0x00, 0x03, 0, 0, 0, 0
                        })));
        cases.put("oversized-length-request", new SplitCase(server(defaults), join(established, new byte[] {
            0, 0x20, 0, 0, 0x01, 0x00, 0, 0, 0, 0
        })));
        cases.put("oversized-length-close", new SplitCase(server(defaults), join(established, new byte[] {
            0, 0x20, 0, 0, 0x00, 0x03, 0, 0, 0, 0
        })));
        final byte[] badPreface = Frames.preface();
        badPreface[3] = 0x00;
        cases.put("bad-preface", new SplitCase(server(defaults), join(badPreface, Frames.hello(defaults))));
        cases.put(
                "first-frame-not-hello",
                new SplitCase(
                        server(defaults),
                        join(
                                Frames.preface(),
                                Frames.control(FrameType.PING, 0, new byte[8]),
                                Frames.hello(defaults))));
        cases.put("first-frame-tiny-length", new SplitCase(server(defaults), join(Frames.preface(), new byte[] {
            0, 0, 0, 3, 0x00, 0x01, 0, 0
        })));
        cases.put(
                "client-role",
                new SplitCase(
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
                new SplitCase(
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

    static String observe(final Endpoint endpoint) {
        final StringBuilder out = new StringBuilder(19);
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

    static String receivedAs(final SplitCase testCase, final List<Integer> sizes, final boolean overwriteEach) {
        final Endpoint endpoint = testCase.endpoint.get();
        int offset = 0;
        for (final int size : sizes) {
            final byte[] chunk = Arrays.copyOfRange(testCase.stream, offset, offset + size);
            Drive.receive(endpoint, chunk);
            if (overwriteEach) {
                Arrays.fill(chunk, (byte) 0xFF);
            }
            offset += size;
        }
        return observe(endpoint);
    }

    static String receivedWhole(final SplitCase testCase) {
        return receivedAs(testCase, Collections.singletonList(testCase.stream.length), false);
    }

    abstract boolean isEndpointStreamSplitPart0();
}
