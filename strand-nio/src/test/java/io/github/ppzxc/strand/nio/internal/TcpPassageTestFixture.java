package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class TcpPassageTestFixture {
    static final int SMALL_BUFFER = 4096;
    private static final int SILENCE_MS = 300;

    <T> T within(final CompletableFuture<T> future)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return future.get(5, TimeUnit.SECONDS);
    }

    static void expectBlocked(final SoftAssertions softly, final CompletableFuture<@Nullable Void> writing) {
        softly.assertThatThrownBy(() -> writing.get(SILENCE_MS, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);
    }

    @FunctionalInterface
    interface IoAction {
        void run() throws IOException;
    }

    static CompletableFuture<@Nullable Void> inBackground(final IoAction action) {
        final CompletableFuture<@Nullable Void> result = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        action.run();
                        result.complete(null);
                    } catch (IOException e) {
                        result.completeExceptionally(e);
                    }
                },
                "tcp-passage-test");
        thread.setUncaughtExceptionHandler((uncaught, failure) -> result.completeExceptionally(failure));
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    static byte[] writeWhileReading(final Passage passage, final List<OutboundMessage> messages) throws IOException {
        final ByteArrayOutputStream received = new ByteArrayOutputStream();
        final int expected = NioTestMessages.totalBytes(messages);
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        int index = 0;
        int offset = 0;
        while ((index < messages.size() || received.size() < expected) && System.nanoTime() < limit) {
            while (index < messages.size()) {
                final OutboundMessage message = messages.get(index);
                final int accepted = NioTestMessages.write(passage, message, offset);
                offset += accepted;
                if (offset == message.length()) {
                    index++;
                    offset = 0;
                }
                if (accepted == 0) {
                    break;
                }
            }
            final Inbound inbound = passage.await(100, true, index < messages.size());
            received.write(inbound.data(), 0, inbound.data().length);
        }
        return received.toByteArray();
    }

    static byte[] readExactly(final Passage passage, final int count) throws IOException {
        final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (collected.size() < count) {
            if (System.nanoTime() > limit) {
                throw new AssertionError(count + "바이트 중 " + collected.size() + "바이트만 읽었다");
            }
            final Inbound inbound = passage.await(100);
            collected.write(inbound.data(), 0, inbound.data().length);
        }
        return collected.toByteArray();
    }

    static void collectBytes(final Inbound inbound, final List<Integer> sizes, final ByteArrayOutputStream collected) {
        if (inbound.kind() == Inbound.Kind.BYTES) {
            sizes.add(inbound.data().length);
            collected.write(inbound.data(), 0, inbound.data().length);
        }
    }

    static @Nullable IOException pollReadFailure(final Passage reader) {
        IOException failure = null;
        try {
            reader.await(100);
        } catch (IOException error) {
            failure = error;
        }
        return failure;
    }

    static void requireReadProgress(final int count) {
        if (count <= 0) {
            throw new AssertionError("peer read made no progress");
        }
    }

    static Thread startAwait(final Passage passage, final CompletableFuture<Inbound> awaiting) {
        final Thread thread = new Thread(
                () -> {
                    try {
                        awaiting.complete(passage.await(-1));
                    } catch (IOException failure) {
                        awaiting.completeExceptionally(failure);
                    }
                },
                "tcp-passage-await");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }
}
