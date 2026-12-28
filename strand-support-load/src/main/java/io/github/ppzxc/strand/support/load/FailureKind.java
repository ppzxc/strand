package io.github.ppzxc.strand.support.load;

import io.github.ppzxc.strand.api.RequestResult;

enum FailureKind {
    LOCAL_LIMIT("localLimit"),
    NOT_PROCESSED("notProcessed"),
    UNKNOWN("unknown"),
    OTHER("other");

    private final String text;

    FailureKind(final String text) {
        this.text = text;
    }

    static FailureKind classify(final RequestResult result) {
        return switch (result.certainty()) {
            case NOT_PROCESSED -> result.resource().isPresent() ? LOCAL_LIMIT : NOT_PROCESSED;
            case UNKNOWN -> UNKNOWN;
            case RESPONSE -> OTHER;
        };
    }

    String label() {
        return text;
    }
}
