package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.AppRig.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class PublicConnectionLifecycleTest {
    private static final Resource[] OWNER_RESOURCES = {
        Resource.OUTGOING_REQUESTS,
        Resource.OUTGOING_BYTES,
        Resource.INCOMING_REQUESTS,
        Resource.INCOMING_BYTES,
        Resource.RESPONSE_BYTES,
        Resource.HANDLER_TASKS,
        Resource.OBSERVATIONS,
        Resource.PREPARATION_BYTES,
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES,
        Resource.PREPARING_CONNECTIONS,
        Resource.TOTAL_CONNECTIONS,
        Resource.RESOLVE_TASKS,
        Resource.AUTHENTICATION_TASKS,
        Resource.FACTORY_TASKS
    };

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all().filter(kind -> !kind.isTls());
    }

    @Test
    void testJvmMatchesRequestedRuntime() {
        final String actual = System.getProperty("java.specification.version");
        final String normalizedActual = actual.replaceFirst("^1\\.", "");
        final String expected = System.getProperty("strand.expectedJavaVersion", normalizedActual);

        assertThat(normalizedActual).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void requestDeadlineCloseNoticeAndResourceReleaseWorkOverPublicConnections(final RigKind kind)
            throws InterruptedException {
        final AppRig rig = closeables.track(kind.open());
        final CountDownLatch received = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger requests = new AtomicInteger();
        final CompletableFuture<AppTypes.Connection> accepted = new CompletableFuture<>();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(inbound -> {
            accepted.complete(inbound.connection());
            if (requests.getAndIncrement() == 0) {
                received.countDown();
                release.await();
                return;
            }
            inbound.respond(Status.OK, inbound.payload());
        }));
        final AppTypes.Client client = rig.client();
        closeables.track(() -> {
            AppWait.get(client.shutdown());
            AppWait.get(client.resourcesTerminated());
        });
        closeables.track(() -> {
            AppWait.get(server.shutdown());
            AppWait.get(server.resourcesTerminated());
        });
        final AppTypes.Listener listener = AppWait.get(server.listen());
        closeables.track(() -> {
            listener.close();
            AppWait.get(listener.closed());
        });

        final AppTypes.Connection connection = AppWait.get(client.connect(listener.address()));
        final RequestResult deadlineResult = awaitDeadlineResult(rig, connection, received, release);

        final RequestResult response = rig.result(connection
                .request(Request.of(TYPE, bytes("after-deadline")), RequestOptions.noDeadline())
                .result());

        connection.close();
        final CloseNotice clientNotice = rig.result(connection.closed());
        final CloseNotice serverNotice = rig.result(AppWait.get(accepted).closed());

        listener.close();
        AppWait.get(listener.closed());
        AppWait.get(client.shutdown());
        AppWait.get(server.shutdown());
        AppWait.get(client.resourcesTerminated());
        AppWait.get(server.resourcesTerminated());

        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(deadlineResult.status()).isEqualTo(Status.DEADLINE_EXCEEDED);
            softly.assertThat(deadlineResult.certainty()).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(response.status()).isEqualTo(Status.OK);
            softly.assertThat(clientNotice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(clientNotice.sender()).contains(CloseNotice.Sender.LOCAL);
            softly.assertThat(serverNotice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
            softly.assertThat(serverNotice.sender()).contains(CloseNotice.Sender.PEER);
            softly.assertThat(resourcesStillInUse(client, server)).isEmpty();
        });
    }

    private static RequestResult awaitDeadlineResult(
            final AppRig rig,
            final AppTypes.Connection connection,
            final CountDownLatch received,
            final CountDownLatch release)
            throws InterruptedException {
        final RequestHandle timedOut = connection.request(
                Request.of(TYPE, bytes("deadline")), RequestOptions.deadlineAfter(Duration.ofSeconds(2)));
        try {
            AppWait.awaitOrFail(received, AppRig.WAIT_SECONDS, TimeUnit.SECONDS, "server did not receive the request");
            return rig.result(timedOut.result());
        } finally {
            release.countDown();
        }
    }

    private static List<Resource> resourcesStillInUse(final AppTypes.Client client, final AppTypes.Server server) {
        final List<Resource> inUse = new ArrayList<>();
        Arrays.stream(OWNER_RESOURCES)
                .filter(resource -> client.usage(resource).current() != 0
                        || server.usage(resource).current() != 0)
                .forEach(inUse::add);
        return inUse;
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
