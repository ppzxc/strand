package io.github.ppzxc.strand.examples;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.Transport;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason =
                "The cross-transport TLS tests use shared NIO testFixtures to create deterministic server and client contexts.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class AppExamplesTest {

    private static void assertFullFlow(final AppExampleSupport.Outcome outcome) {
        assertThat(outcome.authenticatedPrincipal()).isEqualTo(AppExampleSupport.PRINCIPAL);
        assertThat(outcome.echoStatus()).isEqualTo(Status.OK);
        assertThat(outcome.echoBody).isEqualTo("echo:hello");

        assertThat(outcome.reverseStatus()).isEqualTo(Status.OK);
        assertThat(outcome.reverseBody).isEqualTo("ack");
        assertThat(outcome.cancelledStatus()).isEqualTo(Status.CANCELLED);
        assertThat(outcome.deadlineStatus()).isEqualTo(Status.DEADLINE_EXCEEDED);
        assertThat(outcome.closeKind).isEqualTo("CLOSE");
        assertThat(outcome.serverShutdown()).isEqualTo("COMPLETED");
        assertThat(outcome.clientShutdown()).isEqualTo("COMPLETED");
        assertThat(outcome.stateReleased()).isTrue();
    }

    private static void assertFullFlowAndConversion(final AppExampleSupport.Outcome outcome) {
        assertFullFlow(outcome);
        assertThat(outcome.conversionCancelKeptRequest()).isTrue();
    }

    @Test
    void nioExampleRunsOverPlainTcp() throws InterruptedException, ExecutionException, TimeoutException {
        assertFullFlow(NioAppExample.run(NioSecurity.externallySecured(), NioSecurity.externallySecured()));
    }

    @Test
    void nioExampleRunsOverTls() throws InterruptedException, ExecutionException, TimeoutException {
        assertFullFlow(
                NioAppExample.run(NioSecurity.tls(TlsTestSupport.server()), NioSecurity.tls(TlsTestSupport.client())));
    }

    @Test
    void nettyExampleRunsOverPlainTcp() throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome =
                NettyAppExample.run(NettySecurity.externallySecured(), NettySecurity.externallySecured());
        assertFullFlowAndConversion(outcome);
    }

    @Test
    void nettyExampleRunsOverTls() throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome = NettyAppExample.run(
                NettySecurity.tls(TlsTestSupport.server()), NettySecurity.tls(TlsTestSupport.client()));
        assertFullFlowAndConversion(outcome);
    }

    @Test
    void nettyExampleRunsTheFullFlowOverPlainWebSocket()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome = NettyAppExample.run(
                NettySecurity.externallySecured(), NettySecurity.externallySecured(), Transport.webSocket("/strand"));
        assertFullFlowAndConversion(outcome);
    }

    @Test
    void nettyExampleRunsTheFullFlowOverTlsWebSocket()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppExampleSupport.Outcome outcome = NettyAppExample.run(
                NettySecurity.tls(TlsTestSupport.server()),
                NettySecurity.tls(TlsTestSupport.client()),
                Transport.webSocket());
        assertFullFlowAndConversion(outcome);
    }

    @Test
    void theNettyWebSocketExampleRunsOverPlainAndTlsWebSocket()
            throws InterruptedException, ExecutionException, TimeoutException {
        assertThat(Arrays.asList(
                        NettyWebSocketExample.run(NettySecurity.externallySecured(), NettySecurity.externallySecured()),
                        NettyWebSocketExample.run(
                                NettySecurity.tls(TlsTestSupport.server()),
                                NettySecurity.tls(TlsTestSupport.client()))))
                .containsExactly("echo:hello", "echo:hello");
    }
}
