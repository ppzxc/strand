package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NioAuthenticationRequestTest extends NioUsageFixture {
    private static final String MECHANISM = "TOKEN";

    @ParameterizedTest
    @MethodSource("transports")
    void theVerifierSeesTheCredentialsAndTheAddressOfTheClientWithoutExposingTheSecret(final String transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = fixture(transport)) {
            final CompletableFuture<AuthenticationRequest> seen = new CompletableFuture<>();
            final CompletableFuture<NioStrandConnection> accepted = new CompletableFuture<>();
            final Listener listener = listen(fixture.serverBuilder()
                    .authenticate(request -> {
                        seen.complete(request);
                        return AuthenticationResult.accepted("p");
                    })
                    .handlerFactory(connection -> {
                        accepted.complete(connection);
                        return PreparedHandler.of(request -> {});
                    })
                    .build());
            connect(
                    fixture.clientBuilder()
                            .credentials(Credentials.of(MECHANISM, bytes(SECRET)))
                            .build(),
                    listener);

            final AuthenticationRequest request = AppFixtureSupport.get(seen);
            final InetSocketAddress remote = (InetSocketAddress) request.remoteAddress();
            softly.assertThat(request.mechanism()).isEqualTo(MECHANISM);
            softly.assertThat(request.secret()).isEqualTo(bytes(SECRET));
            Arrays.fill(request.secret(), (byte) 0);
            softly.assertThat(request.secret()).isEqualTo(bytes(SECRET));
            softly.assertThat(remote).isEqualTo(AppFixtureSupport.get(accepted).remoteAddress());
            softly.assertThat(remote.getAddress().isLoopbackAddress()).isTrue();
            softly.assertThat(request.peerCertificates()).isEmpty();
            softly.assertThat(request)
                    .hasToString("AuthenticationRequest[mechanism=" + MECHANISM + ", secret=<redacted>, remoteAddress="
                            + remote + "]");
        }
        softly.assertAll();
    }
}
