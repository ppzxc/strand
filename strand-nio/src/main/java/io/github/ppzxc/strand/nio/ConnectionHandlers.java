package io.github.ppzxc.strand.nio;

import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;

final class ConnectionHandlers {
    final @Nullable RequestHandler handler;
    final @Nullable ConnectionHandlerFactory factory;
    final @Nullable CredentialVerifier verifier;
    private final @Nullable BiConsumer<IncomingRequest, Throwable> failureListener;

    ConnectionHandlers(
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable CredentialVerifier verifier,
            final @Nullable BiConsumer<IncomingRequest, Throwable> failureListener) {
        this.handler = handler;
        this.factory = factory;
        this.verifier = verifier;
        this.failureListener = failureListener;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void failed(final IncomingRequest request, final Throwable failure) {
        if (failureListener != null) {
            try {
                failureListener.accept(request, failure);
            } catch (Throwable ignored) {
                IgnoredFailure.acknowledge();
            }
        }
    }
}
