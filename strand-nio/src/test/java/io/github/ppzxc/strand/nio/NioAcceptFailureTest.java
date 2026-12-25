package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.channels.ServerSocketChannel;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class NioAcceptFailureTest extends NioUsageFixture {
    private final List<Throwable> notified = new CopyOnWriteArrayList<>();
    private final List<String> threads = new CopyOnWriteArrayList<>();

    private static boolean runNow(final Runnable task) {
        task.run();
        return true;
    }

    private void record(final Throwable cause) {
        threads.add(Thread.currentThread().getName());
        notified.add(cause);
    }

    @Test
    void theServerNotifiesTheFirstFailedAcceptOnTheAppExecutorAndKeepsAccepting()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final IOException first = new IOException("Too many open files");
        final IOException second = new IOException("Too many open files");
        final IOException third = new IOException("Too many open files");
        try (AppFixture fixture = AppFixtureFactory.plain();
                ServerSocketChannel real = ServerSocketChannel.open();
                ScriptedServerChannel channel = new ScriptedServerChannel(real)) {
            channel.bind(AppFixtureSupport.anyLoopback());
            final Listener listener = acceptingServer(fixture)
                    .handler(request -> {})
                    .onAcceptFailure(this::record)
                    .build()
                    .acceptFrom(channel);
            closeables.add(listener::close);

            channel.failNextAccept(first);
            channel.failNextAccept(second);
            awaitTrue(() -> notified.size() == 1);
            connect(fixture.clientBuilder().build(), listener);
            awaitTrue(() -> {
                channel.failNextAccept(third);
                return notified.size() == 2;
            });

            softly.assertThat(notified).containsExactly(first, third);
            softly.assertThat(threads).allMatch(name -> name.startsWith("app-executor-"));
            softly.assertAll();
        }
    }

    @Test
    void aFailureCausedByClosingTheListenerIsNotNotified()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ServerSocketChannel real = ServerSocketChannel.open();
                ScriptedServerChannel channel = new ScriptedServerChannel(real)) {
            channel.bind(AppFixtureSupport.anyLoopback());
            final Listener listener = new Listener(
                    channel,
                    channel.getLocalAddress(),
                    PassageFactory::closeQuietly,
                    new AcceptFailureNotice(NioAcceptFailureTest::runNow, this::record),
                    Runnable::run,
                    TimeUnit.SECONDS.toNanos(5));

            channel.awaitAccepting();
            listener.close();
            AppFixtureSupport.get(listener.closed());

            assertThat(notified).isEmpty();
        }
    }
}
