package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class HandlerFailureNoticeTest {
    private static final Request FAILING = Request.of(TYPE, new byte[0]);
    private static final Request SERVED = Request.of(TYPE, new byte[] {1});

    private final TrackedResources closeables = new TrackedResources();
    private final IllegalStateException failure = new IllegalStateException("업무 오류");
    private final List<Object> thrown = new CopyOnWriteArrayList<>();
    private final List<Object> notified = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void theCallbackReceivesTheSameRequestAndExceptionAndThePeerReceivesOnlyTheStatus(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final AppTypes.Connection connection = connect(rig, this::record);

        final RequestResult failed = send(rig, connection, FAILING);
        final RequestResult next = send(rig, connection, SERVED);

        assertSoftly(softly -> {
            softly.assertThat(failed.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(failed.payload()).isEmpty();
            softly.assertThat(next.status()).isEqualTo(Status.OK);
            softly.assertThat(thrown).hasSize(1);
            softly.assertThat(notified).containsExactly(thrown.get(0), failure);
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void aCallbackThatThrowsLeavesTheConnectionServingRequests(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());
        final AppTypes.Connection connection = connect(rig, this::recordAndThrow);

        final RequestResult first = send(rig, connection, FAILING);
        final RequestResult second = send(rig, connection, FAILING);
        final RequestResult next = send(rig, connection, SERVED);

        assertSoftly(softly -> {
            softly.assertThat(first.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(second.status()).isEqualTo(Status.INTERNAL);
            softly.assertThat(next.status()).isEqualTo(Status.OK);
            softly.assertThat(notified).hasSize(4);
            softly.assertThat(connection.closed().isDone()).isFalse();
        });
    }

    private void record(final AppTypes.Inbound request, final Throwable cause) {
        notified.add(request.libraryRequest());
        notified.add(cause);
    }

    private void recordAndThrow(final AppTypes.Inbound request, final Throwable cause) {
        record(request, cause);
        throw new IllegalArgumentException("알림 실패");
    }

    private AppTypes.Connection connect(final AppRig rig, final BiConsumer<AppTypes.Inbound, Throwable> callback) {
        final AppTypes.Listener listener = AppWait.get(rig.server(new AppRig.ServerSetup()
                        .onHandlerFailure(callback)
                        .handler(request -> {
                            if (request.payload().length == 0) {
                                thrown.add(request.libraryRequest());
                                throw failure;
                            }
                            request.respond(Status.OK, request.payload());
                        }))
                .listen());
        closeables.track(listener::close);
        final AppTypes.Connection connection = AppWait.get(rig.client().connect(listener.address()));
        closeables.track(connection::abort);
        return connection;
    }

    private static RequestResult send(final AppRig rig, final AppTypes.Connection connection, final Request request) {
        return rig.result(
                connection.request(request, RequestOptions.noDeadline()).result());
    }
}
