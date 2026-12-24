package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.util.List;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class LoopEvents {
    private final NettyStrandConnection facade;
    private final ConnectionParams params;
    private final OutgoingRequests outgoing;
    private final IncomingRequests incoming;
    private final PeerAuthentication authentication;
    private final ConnectionPreparation preparing;

    LoopEvents(
            final EngineState state,
            final NettyStrandConnection facade,
            final ConnectionParams params,
            final ConnectionCommands commands,
            final OutgoingRequests outgoing,
            final IncomingRequests incoming,
            final ConnectionPreparation preparing) {
        this.facade = facade;
        this.params = params;
        this.outgoing = outgoing;
        this.incoming = incoming;
        this.authentication = new PeerAuthentication(state, facade, params, commands, preparing);
        this.preparing = preparing;
    }

    void collect(final ConnectionLoop loop, final LoopClosing closing, final @Nullable TlsPipe tls) {
        for (; ; ) {
            final List<Event> batch = loop.endpoint().drainEvents(1024);
            if (batch.isEmpty()) {
                return;
            }
            for (final Event event : batch) {
                dispatch(loop, closing, tls, event);
            }
        }
    }

    private void dispatch(
            final ConnectionLoop loop, final LoopClosing closing, final @Nullable TlsPipe tls, final Event event) {
        if (loop.isAbandoned() && event.kind() != Event.Kind.CLOSED && event.kind() != Event.Kind.RESULT) {
            return;
        }
        if (event.kind() == Event.Kind.RESULT
                || event.kind() == Event.Kind.REQUEST_RECEIVED
                || event.kind() == Event.Kind.REQUEST_RESET) {
            dispatchRequest(loop, event);
        } else {
            dispatchSession(loop, closing, tls, event);
        }
    }

    private void dispatchRequest(final ConnectionLoop loop, final Event event) {
        switch (event.kind()) {
            case RESULT:
                outgoing.onResult(loop, event);
                break;
            case REQUEST_RECEIVED:
                incoming.onRequestReceived(loop, event);
                break;
            case REQUEST_RESET:
                incoming.onRequestReset(event);
                break;
            default:
                break;
        }
    }

    private void dispatchSession(
            final ConnectionLoop loop, final LoopClosing closing, final @Nullable TlsPipe tls, final Event event) {
        switch (event.kind()) {
            case AUTHENTICATED:
                onClientAuthenticated(loop, tls, event);
                break;
            case AUTHENTICATION_REQUIRED:
                authentication.onAuthenticationRequired(loop.endpoint(), event);
                break;
            case CLOSED:
                closing.onClosed(event);
                break;
            default:
                break;
        }
    }

    private void onClientAuthenticated(final ConnectionLoop loop, final @Nullable TlsPipe tls, final Event event) {
        facade.announcedCredentialLifetime(event.credentialLifetime());
        final Object principal = tls != null ? tls.peerPrincipalOr(params.peerAddress()) : params.peerAddress();
        facade.authenticated(new AuthenticatedPeer(principal, params.peerAddress()));
        preparing.activate(loop, params.handler);
    }
}
