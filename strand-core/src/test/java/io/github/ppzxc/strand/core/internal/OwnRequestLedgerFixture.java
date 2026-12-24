package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LawOfDemeter")
final class OwnRequestLedgerFixture {

    static final int TYPE = 0x0100;
    static final int SUCCESS_STATUS = 0;
    static final long MAX_FRAME = HelloParams.DEFAULT_MAX_FRAME_SIZE;

    private OwnRequestLedgerFixture() {}

    static List<OwnRequestLedger.Outcome> expire(final OwnRequestLedger target, final long now) {
        final List<OwnRequestLedger.Outcome> ended = new ArrayList<>();
        target.expire(now, ended::add);
        return ended;
    }

    static void accept(final OwnRequestLedger ledger, final long streamId, final long ticket) {
        accept(ledger, streamId, ticket, null);
    }

    static void accept(
            final OwnRequestLedger ledger, final long streamId, final long ticket, final @Nullable Long deadlineAt) {
        assertThat(ledger.nextTicket()).isEqualTo(ticket);
        assertThat(ledger.open(TYPE, new byte[0], deadlineAt, MAX_FRAME))
                .isEqualTo(OwnRequestLedger.Admission.ADMITTED);
        assertThat(ledger.streamIdOf(ticket)).isEqualTo(streamId);
    }

    static boolean matchesEnded(
            final OwnRequestLedger.@Nullable Outcome outcome,
            final long streamId,
            final int status,
            final Certainty certainty,
            final boolean reset) {
        return outcome != null
                && outcome.streamId == streamId
                && outcome.status == status
                && outcome.certainty == certainty
                && outcome.resetToSend == reset;
    }

    static void verifyEnded(
            final OwnRequestLedger.Outcome outcome,
            final long streamId,
            final int status,
            final Certainty certainty,
            final boolean reset) {
        assertThat(matchesEnded(outcome, streamId, status, certainty, reset)).isTrue();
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

    static void startWrite(final Outbox outbox, final OwnRequestLedger ledger) {
        writeAll(outbox, ledger);
    }

    static List<OutboundMessage> drain(final Outbox outbox, final OwnRequestLedger ledger) {
        return writeAll(outbox, ledger);
    }
}
