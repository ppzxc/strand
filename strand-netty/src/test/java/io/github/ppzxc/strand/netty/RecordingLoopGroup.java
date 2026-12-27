package io.github.ppzxc.strand.netty;

import io.netty.channel.EventLoop;
import io.netty.channel.nio.NioEventLoopGroup;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;

final class RecordingLoopGroup extends NioEventLoopGroup {
    private final Queue<ScheduledFuture<?>> scheduled = new ConcurrentLinkedQueue<>();

    RecordingLoopGroup() {
        super(1);
    }

    @Override
    public EventLoop next() {
        return recording(super.next());
    }

    int scheduledCount() {
        return scheduled.size();
    }

    boolean nothingLeftScheduled() {
        return scheduled.stream().allMatch(Future::isDone);
    }

    private EventLoop recording(final EventLoop loop) {
        return (EventLoop) Proxy.newProxyInstance(
                Thread.currentThread().getContextClassLoader(),
                new Class<?>[] {EventLoop.class},
                (proxy, method, arguments) -> {
                    try {
                        final Object result = method.invoke(loop, arguments);
                        if (result instanceof ScheduledFuture) {
                            scheduled.add((ScheduledFuture<?>) result);
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
