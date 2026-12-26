package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NettyAuthenticationRequestTest {
    private static final String MECHANISM = "TOKEN";
    private static final String SECRET = "s3cret";

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @MethodSource("io.github.ppzxc.strand.netty.NettyStrandUsageSupport#transports")
    void theVerifierSeesTheCredentialsAndTheAddressOfTheClientWithoutExposingTheSecret(final String transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyStrandUsageSupport.fixture(transport));
        final CompletableFuture<AuthenticationRequest> seen = new CompletableFuture<>();
        final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
        final Listener listener = AppSupport.listen(
                closeables,
                fixture.serverBuilder()
                        .authenticate(request -> {
                            seen.complete(request);
                            return AuthenticationResult.accepted("p");
                        })
                        .handlerFactory(connection -> {
                            accepted.complete(connection);
                            return PreparedHandler.of(request -> {});
                        })
                        .build());
        AppSupport.connect(
                closeables,
                fixture.clientBuilder()
                        .credentials(Credentials.of(MECHANISM, AppSupport.bytes(SECRET)))
                        .build(),
                listener);

        final AuthenticationRequest request = AppFixture.get(seen);
        final InetSocketAddress remote = (InetSocketAddress) request.remoteAddress();
        softly.assertThat(request.mechanism()).isEqualTo(MECHANISM);
        softly.assertThat(request.secret()).isEqualTo(AppSupport.bytes(SECRET));
        Arrays.fill(request.secret(), (byte) 0);
        softly.assertThat(request.secret()).isEqualTo(AppSupport.bytes(SECRET));
        softly.assertThat(remote).isEqualTo(AppFixture.get(accepted).remoteAddress());
        softly.assertThat(remote.getAddress().isLoopbackAddress()).isTrue();
        softly.assertThat(request.peerCertificates()).isEmpty();
        softly.assertThat(request)
                .hasToString("AuthenticationRequest[mechanism=" + MECHANISM + ", secret=<redacted>, remoteAddress="
                        + remote + "]");
        softly.assertAll();
    }
}
