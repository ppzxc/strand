package io.github.ppzxc.strand.integration.app;

import static io.github.ppzxc.strand.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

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
        final AppRig rig;
        final AppTypes.Connection connection;
        final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();

        Stalled(final TrackedResources closeables, final RigKind kind) {
            rig = kind.open();
            closeables.track(rig);
            final AppTypes.Server server = rig.server(new AppRig.ServerSetup().handler(served::add));
            final AppTypes.Listener listener = AppWait.get(server.listen());
            closeables.track(listener::close);
            connection = AppWait.get(rig.client().connect(listener.address()));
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
        final AppTypes.Connection connection = stalled.connection;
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

        final int cancelledStatus = cancelled.status();
        awaitTrue(observedElsewhere::get);
        final boolean observerBlocked = !observed.get();
        final boolean stuckIncomplete = !stuck.isDone();
        final boolean secondPending = !second.result().isDone();

        connection.abort();
        awaitTrue(() -> connection.closed().isDone());

        final boolean secondDone = second.result().isDone();
        final RequestResult disconnected = second.result().resultNow();
        final Certainty certainty = disconnected.certainty();
        final RequestResult firstAtAbort = first.result().resultNow();
        final boolean hasClosedResult = connection.closed().resultNow() != null;

        stalled.releaseAppExecutor();
        awaitTrue(observed::get);
        awaitTrue(stuck::isDone);
        final boolean observerSucceeded = !stuck.failureNow().isPresent();
        awaitTrue(() -> connection.usage(Resource.OBSERVATIONS).current() == 0);
        final long observationCount = connection.usage(Resource.OBSERVATIONS).current();
        final RequestResult firstAtEnd = first.result().resultNow();
        final RequestResult secondAtEnd = second.result().resultNow();
        assertSoftly(softly -> {
            softly.assertThat(cancelledStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(observerBlocked).isTrue();
            softly.assertThat(stuckIncomplete).isTrue();
            softly.assertThat(secondPending).isTrue();
            softly.assertThat(secondDone).isTrue();
            softly.assertThat(certainty).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(firstAtAbort).isSameAs(cancelled);
            softly.assertThat(hasClosedResult).isTrue();
            softly.assertThat(observerSucceeded).isTrue();
            softly.assertThat(observationCount).isZero();
            softly.assertThat(firstAtEnd).isSameAs(cancelled);
            softly.assertThat(secondAtEnd).isSameAs(disconnected);
        });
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
        final AppTypes.Connection connection = stalled.connection;
        final RequestHandle first = connection.request(request("first"), RequestOptions.noDeadline());
        final RequestHandle second = connection.request(request("second"), RequestOptions.noDeadline());
        final Future<RequestResult> cancelled = NettyResults.toFuture(first.result());
        final Future<RequestResult> firstConversion = NettyResults.toFuture(first.result());
        final Future<RequestResult> secondConversion = NettyResults.toFuture(second.result());

        final boolean cancelAccepted = cancelled.cancel(false);
        final boolean cancelledFlag = cancelled.isCancelled();
        final boolean firstPending = !firstConversion.isDone();
        final boolean requestPending = !first.result().isDone();
        final boolean secondPending = !secondConversion.isDone();

        first.cancel();
        final RequestResult converted = AppWait.get(firstConversion, AppRig.WAIT_SECONDS, TimeUnit.SECONDS);
        final int convertedStatus = converted.status();
        final RequestResult convertedResult = first.result().resultNow();
        final boolean stillCancelled = cancelled.isCancelled();
        final boolean stillPending = !secondConversion.isDone();
        final boolean secondPendingReq = !second.result().isDone();

        connection.abort();
        final RequestResult disconnected = AppWait.get(secondConversion, AppRig.WAIT_SECONDS, TimeUnit.SECONDS);
        final Certainty certaintyAfter = disconnected.certainty();
        awaitTrue(() -> connection.closed().isDone());
        final RequestResult secondResult = second.result().resultNow();
        final boolean remainsCancelled = cancelled.isCancelled();
        assertSoftly(softly -> {
            softly.assertThat(cancelAccepted).isTrue();
            softly.assertThat(cancelledFlag).isTrue();
            softly.assertThat(firstPending).isTrue();
            softly.assertThat(requestPending).isTrue();
            softly.assertThat(secondPending).isTrue();
            softly.assertThat(convertedStatus).isEqualTo(Status.CANCELLED);
            softly.assertThat(convertedResult).isSameAs(converted);
            softly.assertThat(stillCancelled).isTrue();
            softly.assertThat(stillPending).isTrue();
            softly.assertThat(secondPendingReq).isTrue();
            softly.assertThat(certaintyAfter).isEqualTo(Certainty.UNKNOWN);
            softly.assertThat(secondResult).isSameAs(disconnected);
            softly.assertThat(remainsCancelled).isTrue();
        });
    }
}
