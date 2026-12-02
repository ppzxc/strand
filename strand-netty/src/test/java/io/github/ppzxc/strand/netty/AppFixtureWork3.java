package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.ResourceLimits;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class AppFixtureWork3 extends AppFixtureWork2 {
    AppFixtureWork3(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        super(limits, serverSecurity, clientSecurity);
    }

    boolean groupIsShuttingDown() {
        return group.isShuttingDown();
    }

    String eventLoopProbe() throws InterruptedException, ExecutionException, TimeoutException {
        return group.next().submit(() -> "alive").get(15, TimeUnit.SECONDS);
    }

    void blockEventLoops(final CountDownLatch release) {
        group.forEach(loop -> loop.execute(() -> {
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new AssertionError("이벤트 루프가 해제되지 않았다");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
    }

    void rejectExecutorTasks() {
        executor.rejectTasks();
    }

    void rejectExecutorTaskNumber(final int number) {
        executor.rejectTaskNumber(number);
    }

    void rejectNextExecutorTask() {
        executor.rejectNextTask();
    }

    void rejectNextReadyNotification() {
        executor.rejectNextReadyNotification();
    }

    String executorJournal() {
        return executor.journal();
    }

    void shutdownEventLoops() {
        group.shutdownGracefully(0, 0, TimeUnit.SECONDS).awaitUninterruptibly(15, TimeUnit.SECONDS);
    }

    boolean eventLoopsTerminated() {
        return group.isTerminated();
    }
}
