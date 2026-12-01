package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import org.jspecify.annotations.NullMarked;

/// Maps WebSocket close statuses to Strand outcomes.
@NullMarked
public final class WebSocketStatus {
    public static final int NONE = -1;

    private static final int NORMAL = 1000;
    private static final int PROTOCOL_ERROR = 1002;
    private static final int POLICY_VIOLATION = 1008;
    private static final int INTERNAL_ERROR = 1011;

    private WebSocketStatus() {}

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static int of(final CloseReason reason) {
        return reason.kind() == CloseReason.Kind.CLOSE
                ? NORMAL
                : reason.kind() == CloseReason.Kind.ERROR_CLOSE ? ofError(reason.errorCode()) : NONE;
    }

    private static int ofError(final long errorCode) {
        return errorCode == ErrorCode.EXCESSIVE_USE || errorCode == ErrorCode.UNAUTHENTICATED
                ? POLICY_VIOLATION
                : errorCode == ErrorCode.INTERNAL_ERROR || errorCode == ErrorCode.UNRESPONSIVE
                        ? INTERNAL_ERROR
                        : PROTOCOL_ERROR;
    }
}
