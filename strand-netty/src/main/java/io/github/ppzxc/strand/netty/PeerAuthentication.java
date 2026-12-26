package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import io.github.ppzxc.strand.core.internal.AuthDecision;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class PeerAuthentication {
    private final EngineState state;
    private final NettyStrandConnection facade;
    private final ConnectionParams params;
    private final ConnectionCommands commands;
    private final ConnectionPreparation preparation;

    PeerAuthentication(
            final EngineState state,
            final NettyStrandConnection facade,
            final ConnectionParams params,
            final ConnectionCommands commands,
            final ConnectionPreparation preparation) {
        this.state = state;
        this.facade = facade;
        this.params = params;
        this.commands = commands;
        this.preparation = preparation;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void onAuthenticationRequired(final ConnectionLoop loop, final Event event) {
        final Endpoint endpoint = loop.endpoint();
        state.setStage(PreparationStage.AUTHENTICATION);
        final CredentialVerifier verifier = Objects.requireNonNull(params.verifier);
        final long authenticationId = event.authenticationId();
        final long retained = (long) event.authenticationMechanism().get().length() + event.body().length;
        if (params.budgets().tryReserve(Resource.PREPARATION_BYTES, retained)) {
            final AuthenticationRequest request = new AuthenticationRequest(
                    event.authenticationMechanism().get(),
                    event.body(),
                    params.peerAddress(),
                    loop.getPeerCertificates());
            if (params.budgets().tryReserveOwner(Resource.AUTHENTICATION_TASKS, 1)) {
                try {
                    params.executeConnection(() -> runAuthentication(authenticationId, request, verifier, retained));
                } catch (RuntimeException | Error e) {
                    params.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
                    params.budgets().release(Resource.PREPARATION_BYTES, retained);
                    reject(endpoint, authenticationId, e);
                }
            } else {
                params.budgets().release(Resource.PREPARATION_BYTES, retained);
                reject(endpoint, authenticationId, new ResourceExhaustedException(Resource.AUTHENTICATION_TASKS));
            }
        } else {
            reject(endpoint, authenticationId, new ResourceExhaustedException(Resource.PREPARATION_BYTES));
        }
    }

    private void reject(final Endpoint endpoint, final long authenticationId, final Throwable cause) {
        endpoint.completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
        preparation.failPreparation(PreparationStage.AUTHENTICATION, cause);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void runAuthentication(
            final long authenticationId,
            final AuthenticationRequest request,
            final CredentialVerifier verifier,
            final long retained) {
        AuthenticationResult result = null;
        Throwable failure = null;
        try {
            result = verifier.verify(request);
        } catch (Throwable t) {
            failure = t;
        } finally {
            params.budgets().releaseOwner(Resource.AUTHENTICATION_TASKS, 1);
            params.budgets().release(Resource.PREPARATION_BYTES, retained);
        }
        commands.submit(new AuthenticationCompleteCommand(authenticationId, result, failure));
    }

    private final class AuthenticationCompleteCommand implements LoopCommand {
        private final long authenticationId;
        private final AuthenticationResult result;
        private final @Nullable Throwable failure;

        AuthenticationCompleteCommand(
                final long authenticationId,
                final @Nullable AuthenticationResult result,
                final @Nullable Throwable failure) {
            this.authenticationId = authenticationId;
            this.result = result == null ? AuthenticationResult.unavailable() : result;
            this.failure = failure;
        }

        @Override
        public void execute(final ConnectionLoop loop) {
            if (failure != null) {
                loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                preparation.failPreparation(PreparationStage.AUTHENTICATION, failure);
                return;
            }
            switch (result.kind()) {
                case ACCEPTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.PASS, result.lifetime());
                    facade.authenticated(
                            new AuthenticatedPeer(Objects.requireNonNull(result.principal()), params.peerAddress()));
                    preparation.startFactory(loop);
                    break;
                case REJECTED:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.REJECT);
                    preparation.failPreparation(PreparationStage.AUTHENTICATION, new AuthenticationRejectedException());
                    break;
                default:
                    loop.endpoint().completeAuthentication(authenticationId, AuthDecision.TRANSIENT_FAILURE);
                    preparation.failPreparation(
                            PreparationStage.AUTHENTICATION, new IllegalStateException("인증 서비스를 쓸 수 없다"));
                    break;
            }
        }

        @Override
        public void abandon() {}
    }
}
