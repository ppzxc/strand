package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/// Application response status codes used by the protocol core.
@NullMarked
public final class Status {

    @SuppressWarnings("PMD.ShortVariable")
    @PolicyException(
            rule = "PMD.ShortVariable",
            reason = "Keep the protocol status name exact to its specification identifier.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static final int OK = 0;

    public static final int CANCELLED = 1;

    public static final int UNKNOWN = 2;

    public static final int INVALID_ARGUMENT = 3;

    public static final int DEADLINE_EXCEEDED = 4;

    public static final int NOT_FOUND = 5;

    public static final int ALREADY_EXISTS = 6;

    public static final int PERMISSION_DENIED = 7;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the status identifier exact to the specification table.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static final int RESOURCE_EXHAUSTED = 8;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the status identifier exact to the specification table.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static final int FAILED_PRECONDITION = 9;

    public static final int ABORTED = 10;

    public static final int OUT_OF_RANGE = 11;

    public static final int UNIMPLEMENTED = 12;
    public static final int INTERNAL = 13;
    public static final int UNAVAILABLE = 14;

    public static final int DATA_LOSS = 15;

    public static final int UNAUTHENTICATED = 16;

    private Status() {}

    public static boolean isValid(final int status) {
        return status >= OK && status <= UNAUTHENTICATED;
    }

    static int forReset(final long errorCode) {
        final int status;
        if (errorCode == ErrorCode.CANCEL) {
            status = CANCELLED;
        } else if (errorCode == ErrorCode.REFUSED) {
            status = UNAVAILABLE;
        } else {
            status = INTERNAL;
        }
        return status;
    }

    static int normalize(final int status) {
        return status > UNAUTHENTICATED ? UNKNOWN : status;
    }
}
