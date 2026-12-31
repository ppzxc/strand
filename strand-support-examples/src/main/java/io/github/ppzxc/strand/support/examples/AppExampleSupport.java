package io.github.ppzxc.strand.support.examples;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

final class AppExampleSupport {

    static final int ECHO_TYPE = 256;

    static final int HOLD_TYPE = 257;

    static final int REVERSE_TYPE = 258;

    static final int GATED_TYPE = 259;

    static final String AUTH_MECHANISM = "BEARER";
    static final String PRINCIPAL = "demo-client";
    static final byte[] AUTH_SECRET = "demo-token".getBytes(StandardCharsets.UTF_8);

    static final long MAX_FRAME_SIZE = 65_536;

    static final long CONNECTIONS = 4;
    static final long MAX_CONN_REQUESTS = 8;

    static final long BODY_BYTES = 1 << 20;
    static final long PREPARATION_BYTES = 1 << 16;
    static final long OBSERVATION_LIMIT = 64;

    static final Duration PREP_DEADLINE = Duration.ofSeconds(10);
    static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(1);
    static final Duration SHUTDOWN_DEADLINE = Duration.ofSeconds(5);
    static final long WRITE_QUEUE_BYTES = 64L << 20;
    static final Duration CLOSE_FINISH_BY = Duration.ofSeconds(5);

    static final Duration REQUEST_DEADLINE = Duration.ofMillis(300);

    static final long WAIT_SECONDS = 15;

    static final int APP_THREADS = 8;

    private AppExampleSupport() {}

    static ResourceLimits limits(final MinimumProgressSpace space) {
        final ConnectionLimits perConnection = ConnectionLimits.builder()
                .outgoingRequests(MAX_CONN_REQUESTS, BODY_BYTES)
                .incomingRequests(MAX_CONN_REQUESTS, BODY_BYTES)
                .responseBytes(BODY_BYTES)
                .handlerTasks(MAX_CONN_REQUESTS)
                .observations(OBSERVATION_LIMIT)
                .preparationBytes(PREPARATION_BYTES)
                .progressBytes(space)
                .build();
        return ResourceLimits.forConnections(perConnection, CONNECTIONS);
    }

    static ExecutorService newAppExecutor(final String name) {
        return Executors.newFixedThreadPool(APP_THREADS, runnable -> {
            final Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    static final class Outcome {
        int echoResultStatus = -1;
        String echoBody = "";
        String reverseBody = "";
        int reverseCode = -1;
        int cancelResult = -1;
        int deadlineResult = -1;
        boolean conversionKept;
        String closeKind = "";
        String serverStopKind = "";
        String clientStopKind = "";

        @SuppressWarnings("PMD.AvoidUsingVolatile")
        volatile String peerPrincipal = "";

        boolean released;

        String authenticatedPrincipal() {
            return peerPrincipal;
        }

        int cancelledStatus() {
            return cancelResult;
        }

        String clientShutdown() {
            return clientStopKind;
        }

        boolean conversionCancelKeptRequest() {
            return conversionKept;
        }

        int deadlineStatus() {
            return deadlineResult;
        }

        int echoStatus() {
            return echoResultStatus;
        }

        int reverseStatus() {
            return reverseCode;
        }

        String serverShutdown() {
            return serverStopKind;
        }

        boolean stateReleased() {
            return released;
        }
    }

    static RequestResult requestAfterRefusal(final RequestAttempt attempt)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + Duration.ofSeconds(WAIT_SECONDS).toNanos();
        long pauseMillis = 5;
        RequestResult result = attempt.call();
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            Thread.sleep(pauseMillis);
            pauseMillis = Math.min(pauseMillis * 2, 100);
            result = attempt.call();
        }
        return result;
    }

    @FunctionalInterface
    interface RequestAttempt {
        RequestResult call() throws InterruptedException, ExecutionException, TimeoutException;
    }
}
