package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.Nullable;

class ConnectionParamsPeers extends ConnectionParamsPrep {
    ConnectionParamsPeers(
            final ConnectionRuntime runtime,
            final ConnectionTiming timing,
            final ConnectionHandlers handlers,
            final ConnectionParams.PreparationObserver observer) {
        super(runtime, timing, handlers, observer);
    }

    @Nullable
    RequestHandler handler() {
        return handlers.handler;
    }

    @Nullable
    ConnectionHandlerFactory factory() {
        return handlers.factory;
    }

    @Nullable
    CredentialVerifier verifier() {
        return handlers.verifier;
    }

    void notifyHandlerFailure(final IncomingRequest request, final Throwable failure) {
        handlers.failed(request, failure);
    }

    void useAttempt(final ConnectAttemptState attempt) {
        attempts.replaceAttempt(attempt);
    }
}
