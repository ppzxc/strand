package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class HandlerReadinessTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void requestBeforeHandlerIsPreparedIsHeldAndDeliveredOnceItIsActivated(final RigKind kind)
            throws InterruptedException {
        final AppRig rig = closeables.track(kind.open());
        final CountDownLatch factoryEntered = new CountDownLatch(1);
        final CountDownLatch releaseFactory = new CountDownLatch(1);
        closeables.track(releaseFactory::countDown);
        final AtomicInteger delivered = new AtomicInteger();
        final AppTypes.Server server = rig.server(new AppRig.ServerSetup().factory(connection -> {
            factoryEntered.countDown();
            releaseFactory.await();
            return new AppTypes.Prepared(
                    in -> {
                        delivered.incrementAndGet();
                        in.respond(Status.OK, in.payload());
                    },
                    () -> {});
        }));
        final AppTypes.Client client = rig.client();
        final AppTypes.Listener listener = AppWait.get(server.listen());
        final AppTypes.Connection conn = AppWait.get(client.connect(listener.address()));
        awaitTrue(() -> factoryEntered.getCount() == 0);
        final SoftAssertions softly = new SoftAssertions();

        final RequestHandle early = conn.request(request("early"), RequestOptions.noDeadline());
        Thread.sleep(200);

        softly.assertThat(early.result().isDone()).isFalse();
        softly.assertThat(delivered).hasValue(0);

        releaseFactory.countDown();
        final RequestResult result = rig.result(early.result());
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(delivered).hasValue(1);

        final RequestResult later = rig.result(
                conn.request(request("late"), RequestOptions.noDeadline()).result());
        softly.assertThat(later.status()).isEqualTo(Status.OK);
        softly.assertThat(delivered).hasValue(2);
        softly.assertAll();
    }

    private static Request request(final String text) {
        return Request.of(TYPE, text.getBytes(StandardCharsets.UTF_8));
    }
}
