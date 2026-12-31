package io.github.ppzxc.strand.support.load;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class LoadSupport {

    static final int ECHO_TYPE = 256;

    static final String WS_PATH = "/strand";

    static final int STALL_TYPE = 257;

    static final String AUTH_MECHANISM = "BEARER";
    static final String PRINCIPAL = "load-client";
    static final byte[] AUTH_SECRET = "load-token".getBytes(StandardCharsets.UTF_8);

    static final Duration PREPARE_DEADLINE = Duration.ofSeconds(10);
    static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(1);
    static final Duration SHUTDOWN_DEADLINE = Duration.ofSeconds(5);
    static final long WRITE_QUEUE_BYTES = 64L << 20;
    static final Duration CLOSE_DEADLINE = Duration.ofSeconds(5);
    static final long WAIT_SECONDS = 30;
    static final int POOL_SIZE = 16;
    static final String POOL_SIZE_NAME = "executorThreads";
    static final int FRAME_SIZE_LIMIT = 1 << 20;
    private static final long SPARE_OBSERVERS = 1 << 16;

    private LoadSupport() {}

    static long maxFrameSize(final int bodyBytes) {
        return Math.min(FRAME_SIZE_LIMIT, Math.max(65_536L, 2L * bodyBytes));
    }

    static ResourceLimits limits(
            final MinimumProgressSpace space, final int peers, final int inflight, final int bodyBytes) {
        final long[] progress = {
            space.get(Resource.FRAME_ASSEMBLY_BYTES),
            space.get(Resource.CONTROL_OUTPUT_BYTES),
            space.get(Resource.RESULT_EVENT_BYTES),
            space.get(Resource.TLS_PLAINTEXT_BYTES),
            space.get(Resource.TLS_CIPHERTEXT_BYTES),
            space.get(Resource.TLS_CONTROL_BYTES)
        };
        final long requests = inflight;
        final long bodyBudget = requests * (bodyBytes + 1024L) * 2;
        final long preparationBytes = 1 << 16;
        final long observations = SPARE_OBSERVERS + 2L * inflight;

        final long owners = peers;
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(requests, bodyBudget)
                        .incomingRequests(requests, bodyBudget)
                        .responseBytes(bodyBudget)
                        .handlerTasks(requests)
                        .observations(observations)
                        .preparationBytes(preparationBytes)
                        .progressBytes(progress[0], progress[1], progress[2], progress[3], progress[4], progress[5])
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(owners)
                        .totalConnections(owners)
                        .preparationTasks(owners, owners, owners)
                        .outgoingRequests(requests * owners, bodyBudget * owners)
                        .incomingRequests(requests * owners, bodyBudget * owners)
                        .responseBytes(bodyBudget * owners)
                        .handlerTasks(requests * owners)
                        .observations(observations * owners)
                        .preparationBytes(preparationBytes * owners)
                        .progressBytes(
                                progress[0] * owners,
                                progress[1] * owners,
                                progress[2] * owners,
                                progress[3] * owners,
                                progress[4] * owners,
                                progress[5] * owners)
                        .build())
                .build();
    }

    static ExecutorService newExecutor(final String name) {
        return Executors.newFixedThreadPool(POOL_SIZE, runnable -> {
            final Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
    }
}
