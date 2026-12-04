package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Status;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NioSaturationFixture extends NioTestFixture {
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.nio");
    static final byte HOLDING_REQUEST = 'x';
    static final byte ACCEPTING_REQUEST = 'b';
    static final byte IGNORED_REQUEST = 'g';

    static final class CapturingHandler extends Handler implements AutoCloseable {
        final List<LogRecord> records = new CopyOnWriteArrayList<>();

        int recordCount() {
            return records.size();
        }

        @Override
        public void publish(final LogRecord record) {
            records.add(record);
        }

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        public void flush() {}

        @Override
        public void close() {
            LOGGER.removeHandler(this);
        }
    }

    static void respondOrHold(final IncomingRequest request, final CountDownLatch hold) throws InterruptedException {
        if (request.payload()[0] == HOLDING_REQUEST) {
            hold.await();
        } else {
            request.respond(Status.OK, bytes("successResult"));
        }
    }
}
