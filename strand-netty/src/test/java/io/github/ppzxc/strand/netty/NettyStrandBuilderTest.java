package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyStrandBuilderTest {

    private static final String ACK_TIMEOUT_KEY = "ackTimeout";
    private static final Resource[] PROGRESS = {
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES
    };

    private ExecutorService executor;
    private AppFixture fixture;

    @BeforeEach
    void setUp() {
        executor = Executors.newCachedThreadPool();
        fixture = AppFixture.plain();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
        fixture.close();
    }

    private NettyStrandClient.Builder complete() {
        return NettyStrandClient.builder()
                .eventLoopGroup(fixture.group)
                .executor(executor)
                .resourceLimits(fixture.resourceLimits)
                .preparationDeadline(Duration.ofSeconds(1))
                .shutdownGrace(Duration.ofMillis(500))
                .shutdownDeadline(Duration.ofSeconds(2))
                .security(NettySecurity.externallySecured());
    }

    @Test
    void aClientWithEveryRequiredSettingBuildsAndWritesTheDocumentedDefaults() {
        final SoftAssertions softly = new SoftAssertions();

        final NettyStrandClient client = complete().build();

        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).limit())
                .isEqualTo(4);
        softly.assertThat(CommonSettings.QUEUE_DEFAULT).isEqualTo(64L * 1024 * 1024);
        softly.assertThat(CommonSettings.FINISH_DEFAULT).isEqualTo(Duration.ofSeconds(5));
        softly.assertAll();
    }

    @Test
    void everyMissingRequiredSettingIsListedTogether() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(() -> NettyStrandClient.builder().build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("eventLoopGroup")
                .hasMessageContaining("executor")
                .hasMessageContaining("resourceLimits")
                .hasMessageContaining("preparationDeadline")
                .hasMessageContaining("shutdownGrace")
                .hasMessageContaining("shutdownDeadline")
                .hasMessageContaining("security");
        softly.assertThatThrownBy(() -> NettyStrandServer.builder().build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("authenticate")
                .hasMessageContaining("handler 또는 handlerFactory");
        softly.assertAll();
    }

    @Test
    void preparationDeadlineMustBePositiveAndFinite() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(
                        () -> complete().preparationDeadline(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("preparationDeadline");
        softly.assertThatThrownBy(() ->
                        complete().preparationDeadline(Duration.ofMillis(-1)).build())
                .isInstanceOf(IllegalArgumentException.class);
        softly.assertThatThrownBy(() -> complete()
                        .preparationDeadline(Duration.ofSeconds(Long.MAX_VALUE / 2))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("너무 크다");
        softly.assertAll();
    }

    @Test
    void shutdownGraceIsNonNegativeAndTheShutdownDeadlineIsPositiveAndLargerThanGrace() {
        final SoftAssertions softly = new SoftAssertions();

        complete().shutdownGrace(Duration.ZERO).build();
        softly.assertThatThrownBy(
                        () -> complete().shutdownGrace(Duration.ofMillis(-1)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdownGrace");
        softly.assertThatThrownBy(
                        () -> complete().shutdownDeadline(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdownDeadline");
        softly.assertThatThrownBy(() -> complete()
                        .shutdownGrace(Duration.ofSeconds(2))
                        .shutdownDeadline(Duration.ofSeconds(2))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("보다 커야");
        softly.assertAll();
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

    @Test
    void idlePingIsOnEvery30SecondsAndAckTimeoutIs5SecondsByDefault() {
        final SoftAssertions softly = new SoftAssertions();

        final CommonSettings.Common common = complete().validate();

        softly.assertThat(common.idleIntervalMs).isEqualTo(30_000L);
        softly.assertThat(common.ackTimeoutMs).isEqualTo(5_000L);
        softly.assertAll();
    }

    @Test
    void subMillisecondDurationsAreRejectedInsteadOfTruncated() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(() ->
                        complete().idlePingInterval(Duration.ofNanos(500_000)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idlePingInterval");
        softly.assertThatThrownBy(
                        () -> complete().ackTimeout(Duration.ofNanos(1)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ACK_TIMEOUT_KEY);
        softly.assertAll();
    }

    @Test
    void idlePingIntervalAndAckTimeoutAreCarriedToTheCoreConfig() {
        final SoftAssertions softly = new SoftAssertions();

        final CommonSettings.Common common = complete()
                .idlePingInterval(Duration.ofSeconds(7))
                .ackTimeout(Duration.ofMillis(1500))
                .validate();

        softly.assertThat(common.idleIntervalMs).isEqualTo(7_000L);
        softly.assertThat(common.ackTimeoutMs).isEqualTo(1_500L);
        softly.assertAll();
    }

    @Test
    void anIdlePingIntervalOfZeroTurnsIdlePingOff() {
        final CommonSettings.Common common =
                complete().idlePingInterval(Duration.ZERO).validate();

        assertThat(common.idleIntervalMs).isZero();
    }

    @Test
    void outOfRangeIdlePingIntervalAndAckTimeoutAreRejectedAtBuild() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThatThrownBy(() ->
                        complete().idlePingInterval(Duration.ofSeconds(-1)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idlePingInterval");
        softly.assertThatThrownBy(() -> complete()
                        .idlePingInterval(Duration.ofSeconds(Long.MAX_VALUE))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("idlePingInterval");
        softly.assertThatThrownBy(() -> complete().ackTimeout(Duration.ZERO).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ACK_TIMEOUT_KEY);
        softly.assertThatThrownBy(
                        () -> complete().ackTimeout(Duration.ofSeconds(-1)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ACK_TIMEOUT_KEY);
        softly.assertThatThrownBy(() -> complete()
                        .ackTimeout(Duration.ofSeconds(Long.MAX_VALUE))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ACK_TIMEOUT_KEY);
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

    private NettyStrandServer.Builder serverBase() {
        return NettyStrandServer.builder()
                .eventLoopGroup(fixture.group)
                .executor(executor)
                .resourceLimits(fixture.resourceLimits)
                .preparationDeadline(Duration.ofSeconds(1))
                .shutdownGrace(Duration.ZERO)
                .shutdownDeadline(Duration.ofSeconds(1))
                .security(NettySecurity.externallySecured())
                .authenticate(c -> AuthenticationResult.accepted("p"));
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

    private static ResourceLimits limitsWith(
            final long[] min, long unused, final long resultDelta, final long ownerControlDelta) {
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(8, 1 << 20)
                        .incomingRequests(8, 1 << 20)
                        .responseBytes(1 << 20)
                        .handlerTasks(8)
                        .observations(8)
                        .preparationBytes(1 << 16)
                        .progressBytes(min[0], min[1], min[2] + resultDelta, min[3], min[4], min[5])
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

    private static ResourceLimits limitsFrom(
            final MinimumProgressSpace space, final @Nullable Resource shortKind, final boolean shortOwner) {
        final long[] perConnection = new long[6];
        final long[] perOwner = new long[6];
        for (int i = 0; i < 6; i++) {
            final long value = space.get(PROGRESS[i]);
            perConnection[i] = value;
            perOwner[i] = value;
            if (PROGRESS[i] == shortKind) {
                if (shortOwner) {
                    perOwner[i]--;
                } else {
                    perConnection[i]--;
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
                                perConnection[0],
                                perConnection[1],
                                perConnection[2],
                                perConnection[3],
                                perConnection[4],
                                perConnection[5])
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
                        .progressBytes(perOwner[0], perOwner[1], perOwner[2], perOwner[3], perOwner[4], perOwner[5])
                        .build())
                .build();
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
                for (final boolean owner : new boolean[] {false, true}) {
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
}
