package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CloseAbortRace {

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each contender needs its own thread to race against shared connection state.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void run(final List<NioStrandConnection> connections) throws InterruptedException {
        final CountDownLatch start = new CountDownLatch(1);
        final List<Thread> threads = new ArrayList<>();
        for (final NioStrandConnection connection : connections) {
            for (int i = 0; i < 4; i++) {
                final int variant = i;
                final Thread thread = new Thread(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (variant % 2 == 0) {
                        connection.close();
                    } else {
                        connection.abort();
                    }
                    connection.close();
                    connection.abort();
                });
                thread.start();
                threads.add(thread);
            }
        }
        start.countDown();
        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        }
    }
}
