package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;

@NullMarked
class AppFixtureWork {
    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;
    static final int MAX_CALLER_LENGTH = 160;
    final EventLoopGroup group = new NioEventLoopGroup(2);
    final ExecutorService pool;
    final AppFixture.ToggleExecutor executor;
    final NettySecurity serverSecurity;
    final NettySecurity clientSecurity;
    long maxFrameSize = EndpointConfig.DEFAULT_FRAME_SIZE;
    final ResourceLimits resourceLimits;

    AppFixtureWork(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        this.resourceLimits = limits;
        this.serverSecurity = serverSecurity;
        this.clientSecurity = clientSecurity;
        final AtomicInteger count = new AtomicInteger();
        final ThreadFactory factory = task -> {
            final Thread thread = new Thread(task, "app-executor-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.pool = Executors.newCachedThreadPool(factory);
        this.executor = new AppFixture.ToggleExecutor(pool);
    }
}
