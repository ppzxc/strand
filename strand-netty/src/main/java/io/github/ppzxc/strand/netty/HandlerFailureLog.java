package io.github.ppzxc.strand.netty;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.logging.Level;

final class HandlerFailureLog {
    private HandlerFailureLog() {}

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    static void diagnoseHandlerFailure(final IncomingRequest request, final Throwable failure) {
        if (ConnectionEngine.LOGGER.isLoggable(Level.WARNING)) {
            try {
                ConnectionEngine.LOGGER.log(
                        Level.WARNING, "받은 요청 핸들러가 예외를 던졌다(type=" + request.type() + ")", sanitized(failure));
            } catch (RuntimeException ignored) {
                IgnoredFailure.acknowledge();
            }
        }
    }

    private static Throwable sanitized(final Throwable failure) {
        final Throwable copy = copy(failure);
        final Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(failure);
        Throwable tail = copy;
        for (Throwable cause = failure.getCause(); cause != null && !seen.contains(cause); cause = cause.getCause()) {
            seen.add(cause);
            final Throwable causeCopy = copy(cause);
            tail.initCause(causeCopy);
            tail = causeCopy;
        }
        return copy;
    }

    private static Throwable copy(final Throwable failure) {
        final Throwable copy = new Throwable(failure.getClass().getName());
        copy.setStackTrace(failure.getStackTrace());
        return copy;
    }
}
