package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointOutboxOrderTest {

    private static final String GOLDEN_RESOURCE = "outbox-order-golden.txt";
    private static final int SCENARIOS = 400;
    private static final int OPERATIONS = 45;
    private static final int REQUEST_TYPE = 0x0100;
    private static final int REQUEST_COUNT = 4;
    private static final int PING_OPERATION = 4;

    private enum Variant {
        STREAM,

        SHORT_TIMERS,

        UNIT;

        EndpointConfig config() {
            if (this == SHORT_TIMERS) {
                return EndpointConfig.defaults().ackTimeoutMs(100).idleIntervalMs(40);
            }
            return EndpointConfig.defaults();
        }
    }

    private static void feed(final Variant variant, final Endpoint endpoint, final byte[] bytes) {
        if (variant == Variant.UNIT) {
            endpoint.receiveUnit(bytes, 0, bytes.length, EndpointDriver.ROOMY);
            Drive.settle(endpoint);
        } else {
            Drive.receive(endpoint, bytes);
        }
    }

    private static Endpoint established(final Variant variant) {
        final Endpoint server = Drive.server(variant.config());
        feed(variant, server, Frames.preface());
        feed(variant, server, Frames.hello(EndpointConfig.defaults()));
        feed(variant, server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        feed(variant, server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static void append(final StringBuilder trace, final Endpoint endpoint) {
        for (final Event event : Drive.drainEvents(endpoint)) {
            trace.append("event ")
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
            trace.append("message ").append(Arrays.toString(message.bytes())).append('\n');
        }
    }

    private static byte[] payload(final Random random) {
        final byte[] bytes = new byte[random.nextInt(40)];
        random.nextBytes(bytes);
        return bytes;
    }

    private static Variant variantFor(final long seed) {
        final int index = (int) (seed % Variant.values().length);
        Variant variant = Variant.STREAM;
        switch (index) {
            case 1:
                variant = Variant.SHORT_TIMERS;
                break;
            case 2:
                variant = Variant.UNIT;
                break;
            default:
                break;
        }
        return variant;
    }

    private static String scenario(final long seed) {
        return new Scenario(seed).run();
    }

    private static final class Scenario {

        private final Random random;
        private final Variant variant;
        private final Endpoint endpoint;
        private final int closeAtStep;
        private final List<Long> tickets = new ArrayList<>();
        private long peerStream = 1;

        @SuppressFBWarnings(
                value = "DMI_RANDOM_USED_ONLY_ONCE",
                justification = "SpotBugs flags the seeded generator despite repeated draws in this golden model.")
        @PolicyException(
                rule = "DMI_RANDOM_USED_ONLY_ONCE",
                reason =
                        "The seeded generator feeds a committed golden trace; changing its draw sequence changes the model digests.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        Scenario(final long seed) {
            random = new Random(seed);
            variant = variantFor(seed);
            endpoint = established(variant);
            closeAtStep = random.nextInt(OPERATIONS * 2);
        }

        @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
        @PolicyException(
                rule = "PMD.AvoidInstantiatingObjectsInLoops",
                reason =
                        "Each seeded PING operation needs a fresh payload with one random draw to preserve the golden trace.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        String run() {
            final StringBuilder trace = new StringBuilder();
            final byte[] zeroPingPayload = new byte[8];
            for (int step = 0; step < OPERATIONS; step++) {
                if (step == closeAtStep) {
                    endpoint.close(ErrorCode.NO_ERROR);
                }
                final int choice = random.nextInt(12);
                if (choice == PING_OPERATION) {
                    endpoint.ping(new byte[] {1, 2, 3, 4, 5, 6, 7, (byte) random.nextInt(256)});
                } else {
                    operation(choice, trace, zeroPingPayload);
                }
            }
            finish();
            endpoint.ping(new byte[8]);
            endpoint.request(REQUEST_TYPE, payload(random));
            feed(variant, endpoint, Frames.control(FrameType.PING, 0, new byte[8]));
            append(trace, endpoint);
            return trace.toString();
        }

        private void operation(final int choice, final StringBuilder trace, final byte[] zeroPingPayload) {
            if (choice < REQUEST_COUNT) {
                requestOperation(choice);
            } else {
                peerOperation(choice, trace, zeroPingPayload);
            }
        }

        private void requestOperation(final int choice) {
            switch (choice) {
                case 0:
                case 1:
                    tickets.add(endpoint.request(REQUEST_TYPE, payload(random)));
                    break;
                case 2:
                    tickets.add(endpoint.request(REQUEST_TYPE, payload(random), 1 + random.nextInt(100)));
                    break;
                default:
                    if (!tickets.isEmpty()) {
                        endpoint.cancelRequest(tickets.get(random.nextInt(tickets.size())));
                    }
                    break;
            }
        }

        private void peerOperation(final int choice, final StringBuilder trace, final byte[] zeroPingPayload) {
            switch (choice) {
                case 5:
                    feed(variant, endpoint, Frames.request(REQUEST_TYPE, peerStream, payload(random)));
                    peerStream += 2;
                    break;
                case 6:
                    endpoint.respond(1 + 2L * random.nextInt(8), 0, payload(random));
                    break;
                case 7:
                    feed(variant, endpoint, Frames.reset(2L * (1 + random.nextInt(8)), ErrorCode.REFUSED));
                    break;
                case 8:
                    Drive.advance(endpoint, random.nextInt(80));
                    break;
                case 9:
                    feed(variant, endpoint, Frames.control(FrameType.PING, 0, zeroPingPayload));
                    break;
                case 10:
                    append(trace, endpoint);
                    break;
                default:
                    endpoint.cancel(2L * (1 + random.nextInt(8)));
                    break;
            }
        }

        private void finish() {
            switch (random.nextInt(5)) {
                case 0:
                    endpoint.close(ErrorCode.NO_ERROR);
                    break;
                case 1:
                    endpoint.close(ErrorCode.PROTOCOL_ERROR);
                    break;
                case 2:
                    feed(variant, endpoint, Frames.close(ErrorCode.NO_ERROR, 0));
                    break;
                case 3:
                    endpoint.disconnect();
                    break;
                default:
                    break;
            }
        }
    }

    private static List<String> digests() {
        final List<String> digests = new ArrayList<>();
        for (long seed = 1; seed <= SCENARIOS; seed++) {
            digests.add(Golden.sha256(scenario(seed)));
        }
        return digests;
    }

    @Test
    void sameScenarioGivesSameBytesTwice() {
        assertThat(scenario(7)).isEqualTo(scenario(7)).contains("message");
    }

    @Test
    void scenariosCoverTheOrderingRules() {
        final StringBuilder all = new StringBuilder();
        for (long seed = 1; seed <= SCENARIOS; seed++) {
            all.append(scenario(seed));
        }
        assertThat(all.toString())
                .contains("event REQUEST_RECEIVED")
                .contains("event RESULT")
                .contains("event CLOSED")
                .contains("message [");
    }

    @Test
    void sendOrderMatchesGoldenMaster() {
        final List<String> actual = digests();
        assertThat(actual).isEqualTo(Golden.lines(GOLDEN_RESOURCE, actual));
    }
}
