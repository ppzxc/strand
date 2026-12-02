package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointTicketOrderTest {

    private static final String GOLDEN_RESOURCE = "ticket-order-golden.txt";
    private static final int SCENARIOS = 400;
    private static final int OPERATIONS = 50;
    private static final int REQUEST_TYPE = 0x0100;

    private static void states(final StringBuilder trace, final Endpoint endpoint, final List<Long> tickets) {
        for (final long ticket : tickets) {
            trace.append("state ")
                    .append(ticket)
                    .append(' ')
                    .append(endpoint.requestState(ticket))
                    .append('\n');
        }
        trace.append("open ").append(endpoint.openStreamCount()).append('\n');
    }

    private static void append(
            final StringBuilder trace,
            final Endpoint endpoint,
            final List<Long> tickets,
            final List<Long> sentStreams) {
        states(trace, endpoint, tickets);
        for (final Event event : Drive.drainEvents(endpoint)) {
            trace.append("event ")
                    .append(event.kind())
                    .append(' ')
                    .append(event.streamId())
                    .append(' ')
                    .append(event.status())
                    .append(' ')
                    .append(event.certainty())
                    .append('\n');
        }
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            trace.append("message ").append(Arrays.toString(message.bytes())).append('\n');
            final byte[] bytes = message.bytes();
            if (bytes.length >= 16 && Frames.readUnsignedShort(bytes, 4) == REQUEST_TYPE) {
                sentStreams.add(ByteBuffer.wrap(bytes, 8, 8).getLong());
            }
        }
        states(trace, endpoint, tickets);
    }

    private static long streamOf(final Random random, final List<Long> sentStreams) {
        return sentStreams.isEmpty() ? 0 : sentStreams.get(random.nextInt(sentStreams.size()));
    }

    private static String scenario(final long seed) {
        return new Scenario(seed).run();
    }

    private static final class Scenario {

        private final Random random;
        private final Endpoint endpoint;
        private final int authAtStep;
        private final int expireCloseStep;
        private final List<Long> tickets = new ArrayList<>();
        private final List<Long> sentStreams = new ArrayList<>();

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
            endpoint = Endpoint.client(EndpointConfig.defaults());
            Drive.receive(endpoint, Frames.hello(EndpointConfig.defaults()));
            Drive.receive(endpoint, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
            Drive.drainMessages(endpoint);
            authAtStep = random.nextInt(OPERATIONS);
            expireCloseStep = random.nextInt(OPERATIONS * 3);
        }

        String run() {
            final StringBuilder trace = new StringBuilder();
            final byte[] auth = Frames.control(FrameType.AUTH, Flags.ACK, new byte[0]);
            for (int step = 0; step < OPERATIONS; step++) {
                if (step == authAtStep) {
                    Drive.receive(endpoint, auth);
                }
                if (step == expireCloseStep) {
                    Drive.advance(endpoint, 70);
                    endpoint.close(random.nextBoolean() ? ErrorCode.NO_ERROR : ErrorCode.PROTOCOL_ERROR);
                }
                operation(trace);
            }
            finish();
            Drive.advance(endpoint, 1000);
            append(trace, endpoint, tickets, sentStreams);
            return trace.toString();
        }

        private void operation(final StringBuilder trace) {
            final int choice = random.nextInt(13);
            switch (choice) {
                case 0:
                case 1:
                case 2:
                case 3:
                case 4:
                case 5:
                    requestOperation(choice);
                    break;
                default:
                    peerOperation(choice, trace);
                    break;
            }
        }

        private void requestOperation(final int choice) {
            switch (choice) {
                case 0:
                case 1:
                    tickets.add(endpoint.request(REQUEST_TYPE, new byte[random.nextInt(8)]));
                    break;
                case 2:
                case 3:
                    tickets.add(endpoint.request(REQUEST_TYPE, new byte[random.nextInt(8)], 1 + random.nextInt(60)));
                    break;
                case 4:
                    if (!tickets.isEmpty()) {
                        endpoint.cancelRequest(tickets.get(random.nextInt(tickets.size())));
                    }
                    break;
                default:
                    endpoint.cancel(streamOf(random, sentStreams));
                    break;
            }
        }

        private void peerOperation(final int choice, final StringBuilder trace) {
            switch (choice) {
                case 6:
                    receiveResponse();
                    break;
                case 7:
                    Drive.advance(endpoint, random.nextInt(random.nextBoolean() ? 20 : 150));
                    break;
                case 8:
                case 11:
                    append(trace, endpoint, tickets, sentStreams);
                    break;
                case 9:
                    Drive.receive(endpoint, Frames.close(ErrorCode.NO_ERROR, streamOf(random, sentStreams)));
                    break;
                case 10:
                    rejectOversize(trace);
                    break;
                default:
                    if (!sentStreams.isEmpty()) {
                        Drive.receive(endpoint, Frames.reset(streamOf(random, sentStreams), ErrorCode.REFUSED));
                    }
                    break;
            }
        }

        private void receiveResponse() {
            if (!sentStreams.isEmpty()) {
                Drive.receive(endpoint, Frames.response(REQUEST_TYPE, streamOf(random, sentStreams), 0, new byte[0]));
            }
        }

        private void rejectOversize(final StringBuilder trace) {
            try {
                tickets.add(endpoint.request(REQUEST_TYPE, new byte[70_000], 1 + random.nextInt(60)));
            } catch (IllegalArgumentException expected) {
                trace.append("oversize\n");
            }
        }

        private void finish() {
            switch (random.nextInt(4)) {
                case 0:
                    endpoint.close(ErrorCode.NO_ERROR);
                    break;
                case 1:
                    endpoint.close(ErrorCode.PROTOCOL_ERROR);
                    break;
                case 2:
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
    void sameScenarioGivesSameTraceTwice() {
        assertThat(scenario(7)).isEqualTo(scenario(7)).contains("event");
    }

    @Test
    void scenariosCoverCancelAndExpiryOfEveryKind() {
        final StringBuilder all = new StringBuilder();
        for (long seed = 1; seed <= SCENARIOS; seed++) {
            all.append(scenario(seed));
        }
        assertThat(all.toString())
                .contains("RESULT 0 " + Status.DEADLINE_EXCEEDED + " Optional[NOT_PROCESSED]")
                .contains("RESULT 1 " + Status.DEADLINE_EXCEEDED + " Optional[UNKNOWN]")
                .contains("RESULT 0 " + Status.CANCELLED + " Optional[NOT_PROCESSED]")
                .contains("RESULT 3 " + Status.CANCELLED)
                .contains("oversize")
                .containsPattern("RESULT [1-9][0-9]* " + Status.UNAVAILABLE + " Optional\\[NOT_PROCESSED\\]")
                .contains("state 0 QUEUED_WITHOUT_NUMBER")
                .contains("NUMBERED_UNWRITTEN")
                .contains("WRITING_STARTED");
    }

    @Test
    void cancelAndExpiryMatchGoldenMaster() {
        final List<String> actual = digests();
        assertThat(actual).isEqualTo(Golden.lines(GOLDEN_RESOURCE, actual));
    }
}
