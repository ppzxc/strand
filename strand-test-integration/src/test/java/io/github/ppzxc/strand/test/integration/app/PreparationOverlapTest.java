package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
@SuppressWarnings("PMD.CloseResource")
class PreparationOverlapTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.all();
    }

    private static Throwable rootCause(final Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static Optional<Throwable> captureFailure(final Runnable action) {
        Optional<Throwable> failure = Optional.empty();
        try {
            action.run();
        } catch (AssertionError error) {
            failure = Optional.of(error);
        }
        return failure;
    }

    private static boolean hasCause(final Optional<Throwable> failure, final Class<? extends Throwable> causeType) {
        return failure.isPresent() && causeType.isInstance(failure.get().getCause());
    }

    private static void cancelHeldAttempt(final AppTypes.Attempt held) {
        if (!held.cancel()) {
            throw new AssertionError("보류 중인 연결 시도를 취소하지 못했다");
        }
    }

    private static void observe(final List<String> failures, final boolean matches, final String description) {
        if (!matches) {
            failures.add(description);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void preparationLimitRejectsAndCancellationSkipsFactory(final RigKind kind) throws InterruptedException {
        final List<String> failures = new ArrayList<>();
        final AppRig serverRig =
                closeables.track(kind.open(new LimitSpec().connections(4).preparing(1)));
        final AppRig clientRig = closeables.track(kind.open(new LimitSpec()));
        final CountDownLatch authEntered = new CountDownLatch(1);
        final CountDownLatch releaseAuth = new CountDownLatch(1);
        final AtomicInteger authCalls = new AtomicInteger();
        final AtomicInteger factoryCalls = new AtomicInteger();
        final AppTypes.Server server = serverRig.server(new AppRig.ServerSetup()
                .auth(mechanism -> {
                    AppWait.pauseFirstCall(authCalls, authEntered, releaseAuth);
                    return "peer";
                })
                .factory(connection -> {
                    factoryCalls.incrementAndGet();
                    return new AppTypes.Prepared(request -> {}, () -> {});
                }));
        final AppTypes.Listener listener = AppWait.get(server.listen());
        final AppTypes.Client client = clientRig.client();

        final AppTypes.Attempt held = client.connectAttempt(listener.address());
        final CompletableFuture<AppTypes.Connection> heldResult = held.result();
        AppWait.awaitOrFail(authEntered, AppRig.WAIT_SECONDS, TimeUnit.SECONDS, "인증 단계가 제한 시간 안에 시작되지 않았다");
        final AppTypes.Attempt refused = client.connectAttempt(listener.address());
        final Optional<Throwable> refusalFailure = captureFailure(() -> AppWait.get(refused.result()));
        observe(failures, hasCause(refusalFailure, ExecutionException.class), "saturated attempt was rejected");
        observe(
                failures,
                server.usage(Resource.PREPARING_CONNECTIONS).rejections() == 1,
                "preparation rejection count was one");
        observe(failures, authCalls.get() == 1, "authentication ran once");

        cancelHeldAttempt(held);
        final Optional<Throwable> cancelError = captureFailure(() -> AppWait.get(heldResult));
        observe(
                failures,
                cancelError.isPresent()
                        && cancelError.get().getCause() instanceof ExecutionException
                        && Objects.equals(
                                rootCause(cancelError.get()).getClass().getSimpleName(),
                                "ConnectionAttemptCancelledException"),
                "cancelled attempt failed with its cancellation cause");
        AppWait.get(held.transportReleased());
        awaitTrue(() -> server.usage(Resource.PREPARING_CONNECTIONS).current() == 0);
        observe(
                failures,
                server.usage(Resource.AUTHENTICATION_TASKS).current() == 1,
                "authentication task remained active");

        releaseAuth.countDown();
        awaitTrue(() -> server.usage(Resource.AUTHENTICATION_TASKS).current() == 0);
        awaitTrue(() -> server.usage(Resource.TOTAL_CONNECTIONS).current() == 0);
        observe(failures, factoryCalls.get() == 0, "cancelled preparation skipped the factory");
        observe(failures, heldResult.isCompletedExceptionally(), "cancelled result stayed exceptional");
        assertThat(failures).as("failed preparation observations for " + kind).isEmpty();
    }
}
