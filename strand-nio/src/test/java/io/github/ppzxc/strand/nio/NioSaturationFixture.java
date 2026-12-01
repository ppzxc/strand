package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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

    static final class CapturingHandler extends Handler {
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
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test handler has no buffered output to flush; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void flush() {}

        @Override
        @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
        @PolicyException(
                rule = "PMD.UncommentedEmptyMethodBody",
                reason =
                        "This test handler owns no external resources; comments on package-private test code are forbidden.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public void close() {}
    }
}
