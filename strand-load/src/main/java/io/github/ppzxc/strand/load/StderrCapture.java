package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason = "The standalone load runner drains child process stderr on a reader thread.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class StderrCapture {
    private static final System.Logger LOGGER = System.getLogger(StderrCapture.class.getName());
    private static final char LINE_FEED = '\n';
    private static final String LEAK_MARKER = "LEAK:";
    private static final int MAX_LOG_LINES = 20;
    private static final int MAX_LINE_CHARS = 2_048;
    private static final int MAX_LOG_CHARS = 16_384;
    private final ReentrantLock lock = new ReentrantLock();
    private final Deque<String> lines = new ArrayDeque<>();
    private final Deque<String> leakBuffer = new ArrayDeque<>();
    private long leakTotal;

    private final Thread reader;

    StderrCapture(final InputStream stream) {
        this.reader = new Thread(() -> read(stream));
        reader.setDaemon(true);
        reader.start();
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "The reader buffers are initialized when the stderr reader starts.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void read(final InputStream stream) {
        final StringBuilder line = new StringBuilder();
        final StringBuilder marker = new StringBuilder();
        boolean leak = false;
        try {
            final Reader input = new InputStreamReader(stream, StandardCharsets.UTF_8);
            for (int character = input.read(); character >= 0; character = input.read()) {
                leak = consume(character, line, marker, leak);
            }
            if (!line.isEmpty() || leak) {
                record(line, leak);
            }
        } catch (IOException failure) {
            LOGGER.log(System.Logger.Level.DEBUG, "부하 자식 프로세스 표준 오류 읽기 실패", failure);
        }
    }

    private boolean consume(
            final int character, final StringBuilder line, final StringBuilder marker, final boolean leak) {
        final boolean nextLeak;
        if (character == LINE_FEED) {
            record(line, leak);
            line.setLength(0);
            marker.setLength(0);
            nextLeak = false;
        } else {
            if (line.length() < MAX_LINE_CHARS) {
                line.append((char) character);
            }
            if (marker.length() == LEAK_MARKER.length()) {
                marker.deleteCharAt(0);
            }
            marker.append((char) character);
            nextLeak = leak || marker.indexOf(LEAK_MARKER) >= 0;
            if (!leak && nextLeak && line.length() == MAX_LINE_CHARS) {
                line.setLength(MAX_LINE_CHARS - LEAK_MARKER.length());
                line.append(LEAK_MARKER);
            }
        }
        return nextLeak;
    }

    void drain() throws InterruptedException {
        reader.join(2_000);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private void record(final StringBuilder line, final boolean leak) {
        final String text = line.toString();
        lock.lock();
        try {
            if (lines.size() == MAX_LOG_LINES) {
                lines.removeFirst();
            }
            lines.addLast(text);
            if (leak) {
                leakTotal++;
                if (leakBuffer.size() == MAX_LOG_LINES) {
                    leakBuffer.removeFirst();
                }
                leakBuffer.addLast(text);
            }
        } finally {
            lock.unlock();
        }
    }

    long leakCount() {
        lock.lock();
        try {
            return leakTotal;
        } finally {
            lock.unlock();
        }
    }

    List<String> leakLines() {
        lock.lock();
        try {
            return List.copyOf(leakBuffer);
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "The PMD block-start declaration conflicts with Error Prone InitializeInline; this method keeps each value initialized beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    String text() {
        lock.lock();
        try {
            String text = String.join("\n", lines);
            if (text.length() > MAX_LOG_CHARS) {
                text = text.substring(text.length() - MAX_LOG_CHARS);
            }
            return text.isEmpty() ? "(표준 오류 없음)" : text;
        } finally {
            lock.unlock();
        }
    }
}
