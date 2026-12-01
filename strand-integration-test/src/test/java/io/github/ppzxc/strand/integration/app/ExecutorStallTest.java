package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.Rig.TYPE;
import static io.github.ppzxc.strand.integration.app.Rig.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.github.ppzxc.strand.netty.NettyResults;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
class ExecutorStallTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    static Stream<RigKind> nettyKinds() {
        return RigKind.netty();
    }

    private static Request request(final String text) {
        return Request.of(TYPE, text.getBytes(StandardCharsets.UTF_8));
    }

    private static final class Stalled {
        final Rig rig;
        final App.Conn connection;
        final List<App.In> served = new CopyOnWriteArrayList<>();

        Stalled(final TrackedResources closeables, final RigKind kind) {
            rig = kind.open();
            closeables.track(rig);
            final App.Server server = rig.server(new Rig.ServerSetup().handler(served::add));
            final App.Lsn listener = Rig.get(server.listen());
            closeables.track(listener::close);
            connection = Rig.get(rig.client().connect(listener.address()));
            closeables.track(connection::abort);

            final RequestHandle probe = connection.request(request("probe"), RequestOptions.noDeadline());
            awaitTrue(() -> served.size() == 1);
            probe.cancel();
            rig.result(probe.result());
            rig.stallAppExecutor();
        }

        void observeOnAppPool(final RequestHandle handle, final Consumer<RequestResult> observer) {
            handle.result().observe(observer, rig.pool);
        }

        void releaseAppExecutor() {
            rig.releaseStalledAppExecutor();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test checks intended public result and connection accessors; wrapper methods would hide the API behavior without protecting an internal boundary.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void resultsStayReadableAndCancelAndAbortProgressWhileTheAppExecutorNeverRunsAnything(final RigKind kind) {
        final Stalled stalled = new Stalled(closeables, kind);
        final App.Conn connection = stalled.connection;
        final RequestHandle first = connection.request(request("first"), RequestOptions.noDeadline());
        final RequestHandle second = connection.request(request("second"), RequestOptions.noDeadline());

        final AtomicBoolean observed = new AtomicBoolean();
        final Observation stuck = first.result().observe(result -> observed.set(true));

        final AtomicBoolean observedElsewhere = new AtomicBoolean();
        stalled.observeOnAppPool(first, result -> observedElsewhere.set(true));
        awaitTrue(() -> connection.usage(Resource.OBSERVATIONS).current() >= 1);

        first.cancel();
        awaitTrue(() -> first.result().isDone());
        final RequestResult cancelled = first.result().resultNow();

        assertThat(cancelled.status()).isEqualTo(Status.CANCELLED);
        awaitTrue(observedElsewhere::get);
        assertThat(observed).isFalse();
        assertThat(stuck.isDone()).isFalse();

        assertThat(second.result().isDone()).isFalse();

        connection.abort();
        awaitTrue(() -> connection.closed().isDone());

        assertThat(second.result().isDone()).isTrue();
        final RequestResult disconnected = second.result().resultNow();
        assertThat(disconnected.certainty()).isEqualTo(Certainty.UNKNOWN);
        assertThat(first.result().resultNow()).isSameAs(cancelled);
        assertThat(connection.closed().resultNow()).isNotNull();

        stalled.releaseAppExecutor();
        awaitTrue(observed::get);
        awaitTrue(stuck::isDone);
        assertThat(stuck.failureNow()).isEmpty();
        awaitTrue(() -> connection.usage(Resource.OBSERVATIONS).current() == 0);
        assertThat(first.result().resultNow()).isSameAs(cancelled);
        assertThat(second.result().resultNow()).isSameAs(disconnected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nettyKinds")
    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test checks public result accessors and Netty Future conversion; wrapper methods would hide the API behavior without protecting an internal boundary.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void nettyConversionsCompleteWithoutTheAppExecutorAndCancellingOneChangesNeitherTheOthersNorTheRequest(
            final RigKind kind) {
        final Stalled stalled = new Stalled(closeables, kind);
        final App.Conn connection = stalled.connection;
        final RequestHandle first = connection.request(request("first"), RequestOptions.noDeadline());
        final RequestHandle second = connection.request(request("second"), RequestOptions.noDeadline());
        final Future<RequestResult> cancelled = NettyResults.toFuture(first.result());
        final Future<RequestResult> firstConversion = NettyResults.toFuture(first.result());
        final Future<RequestResult> secondConversion = NettyResults.toFuture(second.result());

        assertThat(cancelled.cancel(false)).isTrue();
        assertThat(cancelled.isCancelled()).isTrue();
        assertThat(firstConversion.isDone()).isFalse();
        assertThat(first.result().isDone()).isFalse();
        assertThat(secondConversion.isDone()).isFalse();

        first.cancel();
        final RequestResult converted = Rig.get(firstConversion, Rig.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(converted.status()).isEqualTo(Status.CANCELLED);
        assertThat(converted).isSameAs(first.result().resultNow());
        assertThat(cancelled.isCancelled()).isTrue();

        assertThat(secondConversion.isDone()).isFalse();
        assertThat(second.result().isDone()).isFalse();

        connection.abort();
        final RequestResult disconnected = Rig.get(secondConversion, Rig.WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(disconnected.certainty()).isEqualTo(Certainty.UNKNOWN);
        awaitTrue(() -> connection.closed().isDone());
        assertThat(second.result().resultNow()).isSameAs(disconnected);
        assertThat(cancelled.isCancelled()).isTrue();
    }
}
