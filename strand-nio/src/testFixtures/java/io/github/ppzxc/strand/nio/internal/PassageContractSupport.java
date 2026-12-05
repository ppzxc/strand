package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class PassageContractSupport {
    private PassageContractSupport() {}

    @FunctionalInterface
    interface WriteAction<T> {
        T run() throws IOException;
    }

    static <T> CompletableFuture<T> start(final WriteAction<T> action) {
        final CompletableFuture<T> result = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        result.complete(action.run());
                    } catch (IOException failure) {
                        result.completeExceptionally(failure);
                    }
                },
                "passage-contract-write");
        thread.setUncaughtExceptionHandler((ignored, failure) -> result.completeExceptionally(failure));
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    static @Nullable Void writeAll(final Passage passage, final List<OutboundMessage> messages) throws IOException {
        for (final OutboundMessage message : messages) {
            PassageContract.writeFully(passage, message);
        }
        return null;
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
