package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Resource categories that Strand can limit or report. */
@NullMarked
@SuppressWarnings("PMD.LongVariable")
@PolicyException(
        rule = "PMD.LongVariable",
        reason = "Public resource enum names describe stable API and diagnostic identifiers.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public enum Resource {
    OUTGOING_REQUESTS(0),
    OUTGOING_BYTES(1),
    INCOMING_REQUESTS(2),
    INCOMING_BYTES(3),
    RESPONSE_BYTES(4),
    HANDLER_TASKS(5),
    OBSERVATIONS(6),
    PREPARATION_BYTES(7),
    FRAME_ASSEMBLY_BYTES(8),
    CONTROL_OUTPUT_BYTES(9),
    RESULT_EVENT_BYTES(10),
    TLS_PLAINTEXT_BYTES(11),
    TLS_CIPHERTEXT_BYTES(12),
    TLS_CONTROL_BYTES(13),
    PREPARING_CONNECTIONS(14),
    TOTAL_CONNECTIONS(15),
    RESOLVE_TASKS(16),
    AUTHENTICATION_TASKS(17),
    FACTORY_TASKS(18),
    PEER_FRAME_SIZE(19),
    TRANSPORTS(20),
    LISTENERS(21),
    TIMERS(22),
    UNRELEASED_HANDLERS(23);

    private final int slotIndex;

    Resource(final int slot) {
        this.slotIndex = slot;
    }

    int slot() {
        return slotIndex;
    }

    boolean isTlsProgress() {
        return this == TLS_PLAINTEXT_BYTES || this == TLS_CIPHERTEXT_BYTES || this == TLS_CONTROL_BYTES;
    }
}
