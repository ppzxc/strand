package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NettyRig extends NettyRigWork5 {
    static final class LimitedChannel extends StrandChannel {
        private final AtomicLong capacity = new AtomicLong(Long.MAX_VALUE);
        private final AtomicLong written = new AtomicLong();
        private final AtomicLong stalls = new AtomicLong();
        private final AtomicBoolean failing = new AtomicBoolean();

        void setCapacity(final long bytes) {
            capacity.set(bytes);
        }

        void failWrites() {
            failing.set(true);
        }

        long writtenBytes() {
            return written.get();
        }

        long stallCount() {
            return stalls.get();
        }

        LimitedChannel(final SocketChannel accepted) {
            super(null, accepted);
        }

        LimitedChannel() {
            super();
        }

        @Override
        public int writeAttempt(final ByteBuffer bytes) throws IOException {
            if (failing.get()) {
                throw new IOException("시험이 쓰기를 실패시킨다");
            }
            final int wanted = bytes.remaining();
            final int allowed = (int) Math.min(capacity.get(), wanted);
            int count = 0;
            if (allowed > 0) {
                final ByteBuffer limited = bytes.duplicate();
                limited.limit(bytes.position() + allowed);
                count = super.writeAttempt(limited);
                bytes.position(bytes.position() + count);
                capacity.addAndGet(-count);
                written.addAndGet(count);
            }
            if (wanted > 0 && count < wanted) {
                stalls.incrementAndGet();
            }
            return count;
        }
    }
}
