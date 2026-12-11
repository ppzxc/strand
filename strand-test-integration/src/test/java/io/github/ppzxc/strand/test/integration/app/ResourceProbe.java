package io.github.ppzxc.strand.test.integration.app;

import io.netty.channel.EventLoopGroup;
import io.netty.util.concurrent.AbstractScheduledEventExecutor;
import io.netty.util.concurrent.EventExecutor;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ResourceProbe {
    private static final Path FILE_DESC_DIR = Paths.get("/proc/self/fd");

    private ResourceProbe() {}

    static boolean socketsVisible() {
        return Files.isDirectory(FILE_DESC_DIR);
    }

    static Optional<Set<String>> visibleSockets() throws IOException {
        return socketsVisible() ? Optional.of(sockets()) : Optional.empty();
    }

    static Set<String> sockets() throws IOException {
        final Set<String> found = new HashSet<>();
        try (DirectoryStream<Path> fds = Files.newDirectoryStream(FILE_DESC_DIR)) {
            for (final Path fd : fds) {
                String target;
                try {
                    target = Files.readSymbolicLink(fd).toString();
                } catch (IOException closedMeanwhile) {
                    continue;
                }
                if (target.startsWith("socket:")) {
                    found.add(target);
                }
            }
        }
        return found;
    }

    static Set<String> socketsSince(final Set<String> baseline) throws IOException {
        final Set<String> now = sockets();
        now.removeAll(baseline);
        return now;
    }

    static Set<Thread> strandThreads() {
        final Set<Thread> found = new HashSet<>();
        for (final Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.isAlive()
                    && thread.getName().startsWith("strand-")
                    && !Objects.equals(thread.getName(), "strand-nio-stage-supervisor")
                    && !Objects.equals(thread.getName(), "strand-nio-stage-completion")) {
                found.add(thread);
            }
        }
        return found;
    }

    static void awaitNettyScheduledTasks(final RigKind kind, final AppRig rig) {
        if (kind.isNetty()) {
            AppWait.awaitTrue(() -> {
                try {
                    return !hasScheduledTasks(((NettyRig) rig).group);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("scheduled task check was interrupted", interrupted);
                } catch (ReflectiveOperationException | ExecutionException | TimeoutException failure) {
                    throw new AssertionError("scheduled task check failed", failure);
                }
            });
        }
    }

    @SuppressWarnings("ForEachIterable")
    static boolean hasScheduledTasks(final EventLoopGroup group)
            throws ReflectiveOperationException, InterruptedException, ExecutionException, TimeoutException {
        final Method method = AbstractScheduledEventExecutor.class.getDeclaredMethod("hasScheduledTasks");
        AccessController.doPrivileged((PrivilegedAction<@Nullable Void>) () -> {
            method.setAccessible(true);
            return null;
        });
        final Iterator<EventExecutor> executors = group.iterator();
        boolean found = false;
        while (executors.hasNext()) {
            if (hasScheduledTasks(executors.next(), method)) {
                found = true;
                break;
            }
        }
        return found;
    }

    private static boolean hasScheduledTasks(final EventExecutor executor, final Method method)
            throws InterruptedException, ExecutionException, TimeoutException {
        return executor.submit(() -> (Boolean) method.invoke(executor)).get(AppRig.WAIT_SECONDS, TimeUnit.SECONDS);
    }
}
