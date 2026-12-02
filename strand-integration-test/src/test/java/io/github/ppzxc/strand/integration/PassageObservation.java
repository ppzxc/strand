package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason =
                "Passage observation wraps test passages with ControlledPassage and PassageWrapping from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class PassageObservation implements BeforeEachCallback, AfterEachCallback {

    private static final Queue<ControlledPassage> CLIENT = new ConcurrentLinkedQueue<>();
    private static final Queue<ControlledPassage> SERVER = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger READ_CHUNK_BYTES = new AtomicInteger(Integer.MAX_VALUE);

    @Override
    public void beforeEach(ExtensionContext context) {
        reset();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        reset();
    }

    static PassageWrapping.Wrapper wrapper() {
        return (side, passage) -> {
            final ControlledPassage controlled = new ControlledPassage(passage);
            final int chunkBytes = READ_CHUNK_BYTES.get();
            if (chunkBytes != Integer.MAX_VALUE) {
                controlled.readChunkBytes(chunkBytes);
            }
            queue(side).add(controlled);
            return controlled;
        };
    }

    private static void reset() {
        CLIENT.clear();
        SERVER.clear();
        READ_CHUNK_BYTES.set(Integer.MAX_VALUE);
    }

    private static Queue<ControlledPassage> queue(final PassageWrapping.Side side) {
        return side == PassageWrapping.Side.CLIENT ? CLIENT : SERVER;
    }

    static void splitReads(final int bytes) {
        READ_CHUNK_BYTES.set(bytes);
    }

    static @Nullable ControlledPassage claim(final PassageWrapping.Side side) {
        return queue(side).poll();
    }
}
