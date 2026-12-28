package io.github.ppzxc.strand.support.load;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;

final class LoadControl {
    static final String HELLO = "HELLO ";
    static final String READY = "READY ";
    static final String START = "START";
    private static final System.Logger LOGGER = System.getLogger(LoadControl.class.getName());
    private static final int LINE_FEED = '\n';

    private final InputStream input;
    private final PrintStream output;
    private final ExecutorService worker = LoadSupport.newExecutor("strand-load-generator");
    private final CountDownLatch started = new CountDownLatch(1);

    LoadControl(final InputStream input, final PrintStream output) {
        this.input = input;
        this.output = output;
    }

    void announce(final String line) {
        output.println(line);
        output.flush();
    }

    byte[] readKey() throws IOException {
        final String line = readLine();
        if (line == null) {
            throw new IOException("키를 받기 전에 표준 입력이 닫혔다");
        }
        return Base64.getDecoder().decode(line);
    }

    int runUntilClosed(final Callable<Integer> load) throws ExecutionException, InterruptedException {
        final Future<Integer> exit = worker.submit(load);
        final Thread watcher = new Thread(this::stopWhenClosed, "strand-load-control");
        watcher.setDaemon(true);
        watcher.start();
        return exit.get();
    }

    private void stopWhenClosed() {
        try {
            String line = readLine();
            while (line != null) {
                if (Objects.equals(line, START)) {
                    started.countDown();
                }
                line = readLine();
            }
        } catch (IOException failure) {
            LOGGER.log(System.Logger.Level.DEBUG, "표준 입력 읽기 실패", failure);
        }
        worker.shutdownNow();
    }

    void awaitStart() throws InterruptedException {
        started.await();
    }

    private @Nullable String readLine() throws IOException {
        final ByteArrayOutputStream line = new ByteArrayOutputStream();
        int next = input.read();
        while (next >= 0 && next != LINE_FEED) {
            line.write(next);
            next = input.read();
        }
        return next < 0 ? null : line.toString(StandardCharsets.UTF_8);
    }
}
