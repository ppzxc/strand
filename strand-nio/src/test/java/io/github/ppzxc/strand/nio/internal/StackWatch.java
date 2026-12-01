package io.github.ppzxc.strand.nio.internal;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class StackWatch {

    private static final long POLL_NANOS = TimeUnit.MICROSECONDS.toNanos(200);

    private StackWatch() {}

    static void awaitFrame(final Thread thread, final Predicate<StackTraceElement> frame) {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < limit) {
            for (final StackTraceElement element : thread.getStackTrace()) {
                if (frame.test(element)) {
                    return;
                }
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
        throw new AssertionError(thread.getName() + "의 스택에 기다리는 프레임이 5초 안에 나타나지 않았다");
    }

    static boolean inSelector(final StackTraceElement element) {
        return element.getClassName().endsWith("SelectorImpl")
                && element.getMethodName().contains("elect");
    }

    static boolean inWriteWait(final StackTraceElement element) {
        return element.getClassName().equals(TcpPassage.class.getName())
                && Objects.equals(element.getMethodName(), "await");
    }
}
