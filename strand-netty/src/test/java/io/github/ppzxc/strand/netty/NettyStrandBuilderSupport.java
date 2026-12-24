package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

final class NettyStrandBuilderSupport implements AutoCloseable {
    static final String ACK_TIMEOUT_KEY = "ackTimeout";
    static final Resource[] PROGRESS = {
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES
    };

    final ExecutorService executor = Executors.newCachedThreadPool();
    final AppFixture fixture = AppFixture.plain();

    @Override
    public void close() {
        executor.shutdownNow();
        fixture.close();
    }

    NettyStrandClient.Builder complete() {
        return NettyStrandClient.builder()
                .eventLoopGroup(fixture.group)
                .executor(executor)
                .resourceLimits(fixture.resourceLimits)
                .preparationDeadline(Duration.ofSeconds(1))
                .shutdownGrace(Duration.ofMillis(500))
                .shutdownDeadline(Duration.ofSeconds(2))
                .security(NettySecurity.externallySecured());
    }

    NettyStrandServer.Builder serverBase() {
        return NettyStrandServer.builder()
                .eventLoopGroup(fixture.group)
                .executor(executor)
                .resourceLimits(fixture.resourceLimits)
                .preparationDeadline(Duration.ofSeconds(1))
                .shutdownGrace(Duration.ZERO)
                .shutdownDeadline(Duration.ofSeconds(1))
                .security(NettySecurity.externallySecured())
                .authenticate(c -> AuthenticationResult.accepted("p"));
    }

    static ResourceLimits limitsWith(
            final long[] min, long unused, final long resultDelta, final long ownerControlDelta) {
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(8, 1 << 20)
                        .incomingRequests(8, 1 << 20)
                        .responseBytes(1 << 20)
                        .handlerTasks(8)
                        .observations(8)
                        .preparationBytes(1 << 16)
                        .progressBytes(min[0], min[1], min[2] + resultDelta, min[3], min[4], min[5])
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(4)
                        .totalConnections(4)
                        .preparationTasks(4, 4, 4)
                        .outgoingRequests(32, 1 << 24)
                        .incomingRequests(32, 1 << 24)
                        .responseBytes(1 << 24)
                        .handlerTasks(32)
                        .observations(32)
                        .preparationBytes(1 << 20)
                        .progressBytes(min[0], min[1] + ownerControlDelta, min[2], min[3], min[4], min[5])
                        .build())
                .build();
    }

    static ResourceLimits limitsFrom(
            final MinimumProgressSpace space, final @Nullable Resource shortKind, final boolean shortOwner) {
        final long[] perConnection = new long[6];
        final long[] perOwner = new long[6];
        for (int i = 0; i < 6; i++) {
            final long value = space.get(PROGRESS[i]);
            perConnection[i] = value;
            perOwner[i] = value;
            if (PROGRESS[i] == shortKind) {
                if (shortOwner) {
                    perOwner[i]--;
                } else {
                    perConnection[i]--;
                }
            }
        }
        return ResourceLimits.builder()
                .perConnection(ConnectionLimits.builder()
                        .outgoingRequests(8, 1 << 20)
                        .incomingRequests(8, 1 << 20)
                        .responseBytes(1 << 20)
                        .handlerTasks(8)
                        .observations(8)
                        .preparationBytes(1 << 16)
                        .progressBytes(
                                perConnection[0],
                                perConnection[1],
                                perConnection[2],
                                perConnection[3],
                                perConnection[4],
                                perConnection[5])
                        .build())
                .perOwner(OwnerLimits.builder()
                        .preparingConnections(4)
                        .totalConnections(4)
                        .preparationTasks(4, 4, 4)
                        .outgoingRequests(32, 1 << 24)
                        .incomingRequests(32, 1 << 24)
                        .responseBytes(1 << 24)
                        .handlerTasks(32)
                        .observations(32)
                        .preparationBytes(1 << 20)
                        .progressBytes(perOwner[0], perOwner[1], perOwner[2], perOwner[3], perOwner[4], perOwner[5])
                        .build())
                .build();
    }
}
