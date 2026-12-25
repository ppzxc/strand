package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class NioStrandBuilderTest extends NioStrandBuilderFixture {
    private static final Resource[] PROGRESS = {
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES
    };

    @Nested
    class ExecutorValidation {

        @Test
        void maxFrameSizeIsCheckedByTheCore() {
            assertThatThrownBy(() -> complete().maxFrameSize(10).build()).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void aDirectExecutorIsNotSupported() {
            assertThatThrownBy(() -> complete().executor(Runnable::run).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("바로 실행");
        }

        @Test
        @SuppressWarnings("PMD.CloseResource")
        void anExecutorThatRejectsEvenTheProbeTaskIsRejected() {
            final ExecutorService shut = Executors.newSingleThreadExecutor();
            shut.shutdown();

            assertThatThrownBy(() -> complete().executor(shut).build()).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void writeQueueBytesAndCloseFinishDeadlineAreValidated() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThatThrownBy(() -> complete().writeQueueBytes(1).build())
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(
                        () -> complete().closeFinishDeadline(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class);
        complete()
                .writeQueueBytes(EndpointConfig.MIN_FRAME_SIZE)
                .closeFinishDeadline(Duration.ofMillis(1))
                .build();
        softly.assertAll();
    }

    @Nested
    class ServerValidation {

        private NioStrandServer.Builder serverBase() {
            return NioStrandServer.builder()
                    .executor(executor)
                    .resourceLimits(fixture.resourceLimits)
                    .preparationDeadline(Duration.ofSeconds(1))
                    .shutdownGrace(Duration.ZERO)
                    .shutdownDeadline(Duration.ofSeconds(1))
                    .security(NioSecurity.externallySecured())
                    .authenticate(connectionValues -> AuthenticationResult.accepted("p"));
        }

        @Test
        void aServerNeedsExactlyOneOfAHandlerOrAFactory() {
            assertThatThrownBy(() -> serverBase()
                            .handler(r -> {})
                            .handlerFactory(connectionValues -> PreparedHandler.of(r -> {}))
                            .build())
                    .isInstanceOf(IllegalArgumentException.class);
            serverBase()
                    .handlerFactory(connectionValues -> PreparedHandler.of(r -> {}))
                    .build();
            serverBase().handler(r -> {}).build();
        }
    }

    @Nested
    class ProgressSpaceValidation {

        @Test
        void minimumProgressSpaceIsDerivedAndRefusedPerScopeAtBuildTime() {
            final SoftAssertions softly = new SoftAssertions();
            final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
            final long[] min = space.minimums();

            softly.assertThatThrownBy(() ->
                            complete().resourceLimits(limitsWith(min, 0, -1, 0)).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("RESULT_EVENT_BYTES");
            softly.assertThatThrownBy(() ->
                            complete().resourceLimits(limitsWith(min, 1, 0, -1)).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("CONTROL_OUTPUT_BYTES");
            softly.assertAll();
        }

        private ResourceLimits limitsWith(
                final long[] min, long unused, final long connResultDelta, final long ownerControlDelta) {
            return ResourceLimits.builder()
                    .perConnection(ConnectionLimits.builder()
                            .outgoingRequests(8, 1 << 20)
                            .incomingRequests(8, 1 << 20)
                            .responseBytes(1 << 20)
                            .handlerTasks(8)
                            .observations(8)
                            .preparationBytes(1 << 16)
                            .progressBytes(min[0], min[1], min[2] + connResultDelta, min[3], min[4], min[5])
                            .build())
                    .perOwner(OwnerLimits.builder()
                            .preparingConnections(4)
                            .totalConnections(4)
                            .preparationTasks(4, 4, 4)
                            .outgoingRequests(32, 1 << 24)
                            .incomingRequests(32, 1 << 24)
                            .responseBytes(1 << 24)
                            .handlerTasks(32)
                            .observations(32)
                            .preparationBytes(1 << 20)
                            .progressBytes(min[0], min[1] + ownerControlDelta, min[2], min[3], min[4], min[5])
                            .build())
                    .build();
        }

        @Test
        void incomingRequestsBeyondTheProtocolRangeAreRefusedAtBuildTime() {
            final long most = 0xFFFF_FFFFL;
            complete().resourceLimits(limitsOf(most)).build();

            assertThatThrownBy(
                            () -> complete().resourceLimits(limitsOf(most + 1)).build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("INCOMING_REQUESTS")
                    .hasMessageContaining(Long.toString(most + 1));
        }

        private ResourceLimits limitsOf(final long perConnection) {
            return AppFixtureFactory.limits(perConnection, perConnection, 1, NioSecurity.externallySecured());
        }

        @Test
        void tlsRaisesTheMinimumToTheEngineBufferSizesSoPlainLimitsAreRefused()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            assertThatThrownBy(() -> complete()
                            .security(NioSecurity.tls(TlsTestSupport.client()))
                            .build())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("TLS_");
            complete()
                    .security(NioSecurity.tls(TlsTestSupport.client()))
                    .resourceLimits(AppFixtureFactory.limits(8, 8, 4, NioSecurity.tls(TlsTestSupport.client())))
                    .build();
        }
    }

    @Nested
    class CredentialValidation {

        @Test
        void connectionCredentialsMustFollowTheMechanismGrammar() {
            final SoftAssertions softly = new SoftAssertions();
            softly.assertThatThrownBy(() -> Credentials.of("lower", new byte[0]))
                    .isInstanceOf(IllegalArgumentException.class);
            softly.assertThatThrownBy(() -> Credentials.of("", new byte[0]))
                    .isInstanceOf(IllegalArgumentException.class);
            final Credentials credentials = Credentials.of("BEARER", new byte[] {1});
            final byte[] copy = credentials.secret();
            copy[0] = 9;
            softly.assertThat(credentials.secret()).containsExactly(1);
            softly.assertThat(credentials.mechanism()).isEqualTo("BEARER");
            softly.assertAll();
        }
    }

    @Nested
    class MinimumProgressQuery {

        private ResourceLimits limitsFrom(
                final MinimumProgressSpace space, final @Nullable Resource shortKind, final boolean shortOwner) {
            final long[] connectionValues = new long[6];
            final long[] ownerValues = new long[6];
            for (int i = 0; i < 6; i++) {
                final long value = space.get(PROGRESS[i]);
                connectionValues[i] = value;
                ownerValues[i] = value;
                if (PROGRESS[i] == shortKind) {
                    if (shortOwner) {
                        ownerValues[i]--;
                    } else {
                        connectionValues[i]--;
                    }
                }
            }
            return ResourceLimits.builder()
                    .perConnection(ConnectionLimits.builder()
                            .outgoingRequests(8, 1 << 20)
                            .incomingRequests(8, 1 << 20)
                            .responseBytes(1 << 20)
                            .handlerTasks(8)
                            .observations(8)
                            .preparationBytes(1 << 16)
                            .progressBytes(
                                    connectionValues[0],
                                    connectionValues[1],
                                    connectionValues[2],
                                    connectionValues[3],
                                    connectionValues[4],
                                    connectionValues[5])
                            .build())
                    .perOwner(OwnerLimits.builder()
                            .preparingConnections(4)
                            .totalConnections(4)
                            .preparationTasks(4, 4, 4)
                            .outgoingRequests(32, 1 << 24)
                            .incomingRequests(32, 1 << 24)
                            .responseBytes(1 << 24)
                            .handlerTasks(32)
                            .observations(32)
                            .preparationBytes(1 << 20)
                            .progressBytes(
                                    ownerValues[0],
                                    ownerValues[1],
                                    ownerValues[2],
                                    ownerValues[3],
                                    ownerValues[4],
                                    ownerValues[5])
                            .build())
                    .build();
        }

        @Test
        void queriedMinimumProgressSpaceBuildsForPlainAndTlsAndOneByteLessIsNamed()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            for (final NioSecurity security :
                    new NioSecurity[] {NioSecurity.externallySecured(), NioSecurity.tls(TlsTestSupport.client())}) {
                final MinimumProgressSpace space =
                        NioMinimumProgress.of(security, EndpointConfig.DEFAULT_FRAME_SIZE, 8, 8);
                complete()
                        .security(security)
                        .resourceLimits(limitsFrom(space, null, false))
                        .build();
                for (final Resource kind : Arrays.stream(PROGRESS)
                        .filter(resource -> space.get(resource) != 0)
                        .toArray(Resource[]::new)) {
                    final long required = space.get(kind);
                    final boolean[] owners = {false, true};
                    final String[] scopes = {"per-connection", "per-owner"};
                    for (int ownerIndex = 0; ownerIndex < owners.length; ownerIndex++) {
                        final boolean owner = owners[ownerIndex];
                        final String scope = scopes[ownerIndex];
                        assertThatThrownBy(() -> complete()
                                        .security(security)
                                        .resourceLimits(limitsFrom(space, kind, owner))
                                        .build())
                                .isInstanceOf(IllegalArgumentException.class)
                                .hasMessageContaining(kind.name())
                                .hasMessageContaining(scope)
                                .hasMessageContaining("required=" + required)
                                .hasMessageContaining("configured=" + (required - 1));
                    }
                }
            }
        }

        @Test
        void tlsMinimumProgressSpaceIsPositiveAndPlainIsZero()
                throws IOException, InterruptedException, ExecutionException, TimeoutException {
            final SoftAssertions softly = new SoftAssertions();
            final MinimumProgressSpace plain =
                    NioMinimumProgress.of(NioSecurity.externallySecured(), EndpointConfig.DEFAULT_FRAME_SIZE, 8, 8);
            final MinimumProgressSpace tls = NioMinimumProgress.of(
                    NioSecurity.tls(TlsTestSupport.client()), EndpointConfig.DEFAULT_FRAME_SIZE, 8, 8);
            softly.assertThat(plain.get(Resource.TLS_CIPHERTEXT_BYTES)).isZero();
            softly.assertThat(tls.get(Resource.TLS_CIPHERTEXT_BYTES)).isPositive();
            softly.assertThat(tls.get(Resource.TLS_PLAINTEXT_BYTES)).isPositive();
            softly.assertThat(tls.get(Resource.TLS_CONTROL_BYTES)).isPositive();
            softly.assertAll();
        }
    }
}
