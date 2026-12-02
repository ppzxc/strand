package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import java.util.concurrent.ExecutorService;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyStrandBuilderWork {
    static final String ACK_TIMEOUT_KEY = "ackTimeout";
    static final Resource[] PROGRESS = {
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES
    };
    ExecutorService executor;
    AppFixture fixture;
}
