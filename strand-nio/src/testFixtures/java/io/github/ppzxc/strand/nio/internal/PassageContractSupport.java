package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;

final class PassageContractSupport {
    private PassageContractSupport() {}

    @FunctionalInterface
    interface WriteAction<T> {
        T run() throws IOException;
    }

    @FunctionalInterface
    interface VoidAction {
        void run() throws IOException;
    }

    static <T> CompletableFuture<T> start(final WriteAction<T> action) {
        final CompletableFuture<T> result = new CompletableFuture<>();
        startThread(() -> result.complete(action.run()), result);
        return result;
    }

    static CompletableFuture<@Nullable Void> startVoid(final VoidAction action) {
        final CompletableFuture<@Nullable Void> result = new CompletableFuture<>();
        startThread(
                () -> {
                    action.run();
                    result.complete(null);
                },
                result);
        return result;
    }

    private static void startThread(final VoidAction action, final CompletableFuture<?> result) {
        final Thread thread = new Thread(
                () -> {
                    try {
                        action.run();
                    } catch (IOException failure) {
                        result.completeExceptionally(failure);
                    }
                },
                "passage-contract-write");
        thread.setUncaughtExceptionHandler((ignored, failure) -> result.completeExceptionally(failure));
        thread.setDaemon(true);
        thread.start();
    }

    static void writeAll(final Passage passage, final List<OutboundMessage> messages) throws IOException {
        for (final OutboundMessage message : messages) {
            PassageContract.writeFully(passage, message);
        }
    }

    static boolean closedForReading(final Passage passage) {
        boolean closed;
        try {
            closed = passage.await(0).kind() == Inbound.Kind.END;
        } catch (IOException failure) {
            closed = true;
        }
        return closed;
    }
}
