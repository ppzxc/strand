package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.ppzxc.strand.core.internal.OwnRequestLedgerModel.Model;
import java.util.Random;
import org.junit.jupiter.api.Test;

class OwnRequestLedgerModelTest {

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
                OwnRequestLedgerModelEvents.cancelTicket(
                        ledger, model, random.nextInt((int) model.nextTicket + 2) - 1, context);
                break;
            case 7:
                OwnRequestLedgerModelEvents.cancelStream(
                        ledger, model, first + 2L * random.nextInt((int) model.nextTicket + 2), context);
                break;
            case 8:
                OwnRequestLedgerModelEvents.respondOrReset(
                        ledger,
                        model,
                        first + 2L * random.nextInt((int) model.nextTicket + 2),
                        random.nextBoolean(),
                        context);
                break;
            case 9:
                OwnRequestLedgerModelEvents.advance(ledger, model, 1 + random.nextInt(4), context);
                break;
            case 10:
                OwnRequestLedgerModelEvents.close(ledger, model, random, context);
                break;
            default:
                if (random.nextInt(6) == 0) {
                    OwnRequestLedgerModelEvents.transportClosed(ledger, model, context);
                    closed = true;
                }
                break;
        }
        return closed;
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
                OwnRequestLedgerModelEvents.submit(ledger, model, random, context);
                break;
            case 3:
                model.gate = true;
                OwnRequestLedgerModelEvents.openQueued(ledger, model, Long.MAX_VALUE, context);
                break;
            case 4:
                OwnRequestLedgerModelEvents.openQueued(
                        ledger, model, random.nextInt((int) model.nextTicket + 1), context);
                break;
            default:
                OwnRequestLedgerModelEvents.writeStarted(ledger, model, box, context);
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
                OwnRequestLedgerModel.assertInSync(ledger, model, context);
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
            OwnRequestLedgerModelEvents.transportClosed(ledger, model, "seed " + seed + " end");
        }
    }

    @Test
    void ledgerAgreesWithModelUnderRandomEventOrder() {
        for (long seed = 0; seed < 400; seed++) {
            final long scenarioSeed = seed;
            assertThatCode(() -> runScenario(scenarioSeed)).doesNotThrowAnyException();
        }
    }
}
