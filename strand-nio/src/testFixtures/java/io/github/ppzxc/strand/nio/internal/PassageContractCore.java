package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

/** Shared passage construction and worker threads for the passage contract. */
@NullMarked
abstract class PassageContractCore {

    protected abstract Passage create();

    protected abstract Passage peer();

    protected abstract Passage createBlockable();

    protected abstract byte[] unblockWrites(Passage blocked) throws IOException;

    static void writeFully(final Passage passage, final OutboundMessage message) throws IOException {
        if (message.length() == 0) {
            NioTestMessages.write(passage, message, 0);
            return;
        }
        int offset = 0;
        while (offset < message.length()) {
            final int accepted = NioTestMessages.write(passage, message, offset);
            offset += accepted;
            if (accepted == 0) {
                passage.await(-1, false, true);
            }
        }
    }

    static <T> T within(final CompletableFuture<T> future)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return future.get(5, TimeUnit.SECONDS);
    }

    static CompletableFuture<Inbound> awaitOnAnotherThread(final Passage passage, final long timeoutMs) {
        return awaitOnAnotherThread(passage, timeoutMs, true, false);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A contract worker thread must publish every await failure on its future so the test observes it.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static CompletableFuture<Inbound> awaitOnAnotherThread(
            final Passage passage, final long timeoutMs, final boolean read, final boolean write) {
        final CompletableFuture<Inbound> result = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        result.complete(passage.await(timeoutMs, read, write));
                    } catch (IOException | RuntimeException e) {
                        result.completeExceptionally(e);
                    }
                },
                "passage-contract-await");
        thread.setDaemon(true);
        thread.start();
        return result;
    }

    static OutboundMessage someMessage() {
        return NioTestMessages.firstMessage();
    }

    static byte[] pollBytes(final Passage passage, final int count) throws IOException {
        final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (collected.size() < count) {
            if (System.nanoTime() > limit) {
                throw new AssertionError(count + "바이트 중 " + collected.size() + "바이트만 읽었다");
            }
            final Inbound inbound = passage.await(0);
            if (inbound.kind() == Inbound.Kind.END) {
                throw new AssertionError("읽는 도중 끝남");
            }
            collected.write(inbound.data(), 0, inbound.data().length);
        }
        return collected.toByteArray();
    }
}
