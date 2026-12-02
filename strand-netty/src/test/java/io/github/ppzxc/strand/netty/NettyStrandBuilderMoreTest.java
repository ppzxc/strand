package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyStrandBuilderMoreTest extends NettyStrandBuilderWork2 {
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
        assertThatThrownBy(() -> complete().maxFrameSize(10).build()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDirectExecutorIsNotSupported() {
        assertThatThrownBy(() -> complete().executor(Runnable::run).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("바로 실행");
    }

    @Test
    void anExecutorThatRejectsEvenTheProbeTaskIsRejected() {
        final Executor rejecting = task -> {
            throw new RejectedExecutionException();
        };

        assertThatThrownBy(() -> complete().executor(rejecting).build()).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aServerNeedsExactlyOneOfAHandlerOrAFactory() {
        assertThatThrownBy(() -> serverBase()
                        .handler(r -> {})
                        .handlerFactory(c -> PreparedHandler.of(r -> {}))
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
        serverBase().handlerFactory(c -> PreparedHandler.of(r -> {})).build();
        serverBase().handler(r -> {}).build();
    }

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

    @Test
    void tlsRaisesTheMinimumToTheEngineBufferSizesSoPlainLimitsAreRefused()
            throws InterruptedException, ExecutionException, TimeoutException {
        assertThatThrownBy(() -> complete()
                        .security(NettySecurity.tls(TlsTestSupport.client()))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TLS_");
        complete()
                .security(NettySecurity.tls(TlsTestSupport.client()))
                .resourceLimits(AppFixture.limits(8, 8, 4, NettySecurity.tls(TlsTestSupport.client())))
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
            complete()
                    .security(security)
                    .resourceLimits(limitsFrom(space, null, false))
                    .build();
            for (final Resource kind : PROGRESS) {
                final long required = space.get(kind);
                if (required == 0) {
                    continue;
                }
                for (final boolean owner : ownerSides()) {
                    assertThatThrownBy(() -> complete()
                                    .security(security)
                                    .resourceLimits(limitsFrom(space, kind, owner))
                                    .build())
                            .isInstanceOf(IllegalArgumentException.class)
                            .hasMessageContaining(kind.name())
                            .hasMessageContaining(owner ? "per-owner" : "per-connection")
                            .hasMessageContaining("required=" + required)
                            .hasMessageContaining("configured=" + (required - 1));
                }
            }
        }
    }

    private static boolean[] ownerSides() {
        return new boolean[] {false, true};
    }
}
