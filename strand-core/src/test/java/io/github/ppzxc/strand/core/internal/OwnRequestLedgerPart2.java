package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This model-based test manipulates its private reference-model records to compare generated event sequences; no production object boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class OwnRequestLedgerPart2 extends OwnRequestLedgerPart1 {

    static boolean applyHigh(
            final int choice,
            final OwnRequestLedger ledger,
            final Model model,
            final Random random,
            final long first,
            final String context) {
        boolean closed = false;
        switch (choice) {
            case 6:
                cancelTicket(ledger, model, random.nextInt((int) model.nextTicket + 2) - 1, context);
                break;
            case 7:
                cancelStream(ledger, model, first + 2L * random.nextInt((int) model.nextTicket + 2), context);
                break;
            case 8:
                respondOrReset(
                        ledger,
                        model,
                        first + 2L * random.nextInt((int) model.nextTicket + 2),
                        random.nextBoolean(),
                        context);
                break;
            case 9:
                advance(ledger, model, 1 + random.nextInt(4), context);
                break;
            case 10:
                close(ledger, model, random, context);
                break;
            default:
                if (random.nextInt(6) == 0) {
                    transportClosed(ledger, model, context);
                    closed = true;
                }
                break;
        }
        return closed;
    }

    static List<OutboundMessage> writeAll(final Outbox box, final OwnRequestLedger ledger) {
        final List<OutboundMessage> written = new ArrayList<>();
        for (Outbox.QueueNode node = box.first(); node != null; node = box.first()) {
            written.add(node.message);
            ledger.onWriteStarted(node);
            box.removeForWriting(node);
            ledger.onWriteCompleted(node);
        }
        return written;
    }

    static void writeStarted(final OwnRequestLedger ledger, final Model model, final Outbox box, final String context) {
        long unwritten = 0;
        for (final RequestModel request : model.byTicket) {
            if (request != Model.ABSENT_REQUEST && request.phase == Phase.UNWRITTEN) {
                unwritten++;
            }
        }
        assertThat(writeAll(box, ledger))
                .as("쓰기 전 요청의 프레임만 쓰기 대기열에 있다 " + context)
                .hasSize((int) unwritten);
        for (final RequestModel request : model.byTicket) {
            if (request != Model.ABSENT_REQUEST && request.phase == Phase.UNWRITTEN) {
                request.phase = Phase.WRITTEN;
            }
        }
    }

    static void applyLow(
            final int choice,
            final OwnRequestLedger ledger,
            final Model model,
            final Outbox box,
            final Random random,
            final String context) {
        switch (choice) {
            case 0:
            case 1:
            case 2:
                submit(ledger, model, random, context);
                break;
            case 3:
                model.gate = true;
                openQueued(ledger, model, Long.MAX_VALUE, context);
                break;
            case 4:
                openQueued(ledger, model, random.nextInt((int) model.nextTicket + 1), context);
                break;
            default:
                writeStarted(ledger, model, box, context);
                break;
        }
    }

    static boolean applyStep(
            final OwnRequestLedger ledger,
            final Model model,
            final Outbox box,
            final Random random,
            final long first,
            final String context) {
        final int choice = random.nextInt(12);
        final int firstHighChoice = 6;
        final boolean stopped;
        if (choice < firstHighChoice) {
            applyLow(choice, ledger, model, box, random, context);
            stopped = false;
        } else {
            stopped = applyHigh(choice, ledger, model, random, first, context);
        }
        return stopped;
    }

    static boolean runSteps(
            final OwnRequestLedger ledger,
            final Model model,
            final Outbox box,
            final Random random,
            final long first,
            final long seed) {
        boolean stopped = false;
        for (int step = 0; step < 80 && !stopped; step++) {
            final String context = "seed " + seed + " step " + step;
            stopped = applyStep(ledger, model, box, random, first, context);
            if (!stopped) {
                assertInSync(ledger, model, context);
            }
        }
        return stopped;
    }

    static void runScenario(final long seed) {
        final Random random = new Random(seed);
        final boolean server = seed % 2 == 1;
        final long first = server ? 2 : 1;
        final Outbox box = new Outbox();
        final OwnRequestLedger ledger = new OwnRequestLedger(box, first, server ? 0 : 1);
        final long limit = seed % 3 == 0 ? 3 : HelloParams.DEFAULT_MAX_CONCURRENT_STREAMS;
        ledger.setPeerMaxConcurrentStreams(limit);
        final Model model = new Model(first, limit);
        if (!runSteps(ledger, model, box, random, first, seed)) {
            transportClosed(ledger, model, "seed " + seed + " end");
        }
    }

    void startWrite() {
        writeAll(outbox, ledger);
    }

    @Override
    boolean isOwnRequestLedgerPart1() {
        return true;
    }

    abstract boolean isOwnRequestLedgerPart2();
}
