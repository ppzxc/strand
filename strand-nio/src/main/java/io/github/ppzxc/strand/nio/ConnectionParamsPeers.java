package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Handler and attempt bindings for {@link ConnectionParams}. */
@NullMarked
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

    void useAttempt(final ConnectAttemptState attempt) {
        attempts.replaceAttempt(attempt);
    }
}
