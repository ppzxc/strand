package io.github.ppzxc.strand.test.integration.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.assertj.core.api.Assertions;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class OutputRace {
    private OutputRace() {}

    static void issueAndCancel(
            final int iteration,
            final Consumer<Runnable> command,
            final Consumer<Runnable> enqueue,
            final Runnable enqueuePump,
            final BooleanSupplier pending,
            final Endpoint endpoint,
            final byte[] payload)
            throws InterruptedException {
        final AtomicLong ticket = new AtomicLong();
        switch (iteration % 4) {
            case 0:
                command.accept(() -> ticket.set(endpoint.request(OpenEndpoint.REQUEST_TYPE, payload)));
                LockSupport.parkNanos(ThreadLocalRandom.current().nextLong(0, TimeUnit.MICROSECONDS.toNanos(300)));
                command.accept(() -> endpoint.cancelRequest(ticket.get()));
                break;
            case 1:
                enqueue.accept(() -> ticket.set(endpoint.request(OpenEndpoint.REQUEST_TYPE, payload)));
                enqueue.accept(() -> endpoint.cancelRequest(ticket.get()));
                enqueuePump.run();
                break;
            case 3:
                command.accept(() -> ticket.set(endpoint.request(OpenEndpoint.REQUEST_TYPE, payload)));
                awaitIdle(pending);
                command.accept(() -> endpoint.cancelRequest(ticket.get()));
                break;
            default:
                command.accept(() -> {
                    ticket.set(endpoint.request(OpenEndpoint.REQUEST_TYPE, payload));
                    endpoint.cancelRequest(ticket.get());
                });
                break;
        }
    }

    static void awaitIdle(final BooleanSupplier pending) throws InterruptedException {
        for (int i = 0; i < 5000 && pending.getAsBoolean(); i++) {
            Thread.sleep(2);
        }
        Assertions.assertThat(pending.getAsBoolean()).as("출력이 모두 처리됨").isFalse();
    }
}
