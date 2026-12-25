package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyStrandBuilderMoreTest {
    @AutoClose
    final NettyStrandBuilderSupport builders = new NettyStrandBuilderSupport();

    @Test
    void tlsMinimumProgressSpaceIsPositiveAndPlainIsZero()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final MinimumProgressSpace plain =
                NettyMinimumProgress.of(NettySecurity.externallySecured(), EndpointConfig.DEFAULT_FRAME_SIZE, 8, 8);
        final MinimumProgressSpace tls = NettyMinimumProgress.of(
                NettySecurity.tls(TlsTestSupport.client()), EndpointConfig.DEFAULT_FRAME_SIZE, 8, 8);
        softly.assertThat(plain.get(Resource.TLS_CIPHERTEXT_BYTES)).isZero();
        softly.assertThat(tls.get(Resource.TLS_CIPHERTEXT_BYTES)).isPositive();
        softly.assertThat(tls.get(Resource.TLS_PLAINTEXT_BYTES)).isPositive();
        softly.assertThat(tls.get(Resource.TLS_CONTROL_BYTES)).isPositive();
        softly.assertAll();
    }

    @Test
    void maxFrameSizeIsCheckedByTheCore() {
        assertThatThrownBy(() -> builders.complete().maxFrameSize(10).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDirectExecutorIsNotSupported() {
        assertThatThrownBy(() -> builders.complete().executor(Runnable::run).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("바로 실행");
    }

    @Test
    void anExecutorThatRejectsEvenTheProbeTaskIsRejected() {
        final Executor rejecting = task -> FailingCallbacks.failWith(new RejectedExecutionException());

        assertThatThrownBy(() -> builders.complete().executor(rejecting).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aServerNeedsExactlyOneOfAHandlerOrAFactory() {
        assertThatThrownBy(() -> builders.serverBase()
                        .handler(r -> {})
                        .handlerFactory(c -> PreparedHandler.of(r -> {}))
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
        builders.serverBase().handlerFactory(c -> PreparedHandler.of(r -> {})).build();
        builders.serverBase().handler(r -> {}).build();
    }

    @Test
    void minimumProgressSpaceIsDerivedAndRefusedPerScopeAtBuildTime() {
        final SoftAssertions softly = new SoftAssertions();

        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        final long[] min = space.minimums();

        softly.assertThatThrownBy(() -> builders.complete()
                        .resourceLimits(NettyStrandBuilderSupport.limitsWith(min, 0, -1, 0))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RESULT_EVENT_BYTES");
        softly.assertThatThrownBy(() -> builders.complete()
                        .resourceLimits(NettyStrandBuilderSupport.limitsWith(min, 1, 0, -1))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CONTROL_OUTPUT_BYTES");
        softly.assertAll();
    }

    @Test
    void tlsRaisesTheMinimumToTheEngineBufferSizesSoPlainLimitsAreRefused()
            throws InterruptedException, ExecutionException, TimeoutException {
        assertThatThrownBy(() -> builders.complete()
                        .security(NettySecurity.tls(TlsTestSupport.client()))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TLS_");
        builders.complete()
                .security(NettySecurity.tls(TlsTestSupport.client()))
                .resourceLimits(AppFixtureLimits.limits(8, 8, 4, NettySecurity.tls(TlsTestSupport.client())))
                .build();
    }

    @Test
    void connectionCredentialsMustFollowTheMechanismGrammar() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(() -> Credentials.of("lower", new byte[0]))
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> Credentials.of("", new byte[0])).isInstanceOf(IllegalArgumentException.class);
        final Credentials credentials = Credentials.of("BEARER", new byte[] {1});
        final byte[] copy = credentials.secret();
        copy[0] = 9;
        softly.assertThat(credentials.secret()).containsExactly(1);
        softly.assertThat(credentials.mechanism()).isEqualTo("BEARER");
        softly.assertAll();
    }

    @Test
    void queriedMinimumProgressSpaceBuildsForPlainAndTlsAndOneByteLessIsNamed()
            throws InterruptedException, ExecutionException, TimeoutException {
        for (final NettySecurity security :
                new NettySecurity[] {NettySecurity.externallySecured(), NettySecurity.tls(TlsTestSupport.client())}) {
            final MinimumProgressSpace space =
                    NettyMinimumProgress.of(security, EndpointConfig.DEFAULT_FRAME_SIZE, 8, 8);
            builders.complete()
                    .security(security)
                    .resourceLimits(NettyStrandBuilderSupport.limitsFrom(space, null, false))
                    .build();
            for (final Resource kind : Arrays.stream(NettyStrandBuilderSupport.PROGRESS)
                    .filter(resource -> space.get(resource) != 0)
                    .toArray(Resource[]::new)) {
                final long required = space.get(kind);
                final boolean[] owners = {false, true};
                final String[] scopes = {"per-connection", "per-owner"};
                for (int ownerIndex = 0; ownerIndex < owners.length; ownerIndex++) {
                    final boolean owner = owners[ownerIndex];
                    final String scope = scopes[ownerIndex];
                    assertThatThrownBy(() -> builders.complete()
                                    .security(security)
                                    .resourceLimits(NettyStrandBuilderSupport.limitsFrom(space, kind, owner))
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
    void moreIncomingRequestsPerConnectionThanHelloCanAnnounceAreRefusedAtBuildTime() {
        final SoftAssertions softly = new SoftAssertions();
        final long largest = 4_294_967_295L;
        final ResourceLimits announceable =
                new AppFixture.LimitSpec().perConnection(largest).build(NettySecurity.externallySecured());
        final ResourceLimits excessive =
                new AppFixture.LimitSpec().perConnection(largest + 1).build(NettySecurity.externallySecured());

        softly.assertThatThrownBy(
                        () -> builders.complete().resourceLimits(excessive).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("INCOMING_REQUESTS");
        softly.assertThatThrownBy(() -> builders.serverBase()
                        .handler(r -> {})
                        .resourceLimits(excessive)
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("INCOMING_REQUESTS");
        softly.assertThatCode(
                        () -> builders.complete().resourceLimits(announceable).build())
                .doesNotThrowAnyException();
        softly.assertAll();
    }
}
