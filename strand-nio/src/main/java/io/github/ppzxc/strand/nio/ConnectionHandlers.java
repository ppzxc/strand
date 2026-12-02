package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectionHandlers {
    final @Nullable RequestHandler handler;
    final @Nullable ConnectionHandlerFactory factory;
    final @Nullable CredentialVerifier verifier;

    ConnectionHandlers(
            final @Nullable RequestHandler handler,
            final @Nullable ConnectionHandlerFactory factory,
            final @Nullable CredentialVerifier verifier) {
        this.handler = handler;
        this.factory = factory;
        this.verifier = verifier;
    }
}
