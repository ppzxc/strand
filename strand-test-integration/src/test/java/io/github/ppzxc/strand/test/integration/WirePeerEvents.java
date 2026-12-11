package io.github.ppzxc.strand.test.integration;

import io.github.ppzxc.strand.api.CloseNotice;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class WirePeerEvents {
    private final WirePeer.Inbox inbox;
    private final WirePeer peer;
    private final CompletableFuture<CloseNotice> closed = new CompletableFuture<>();
    private final List<CloseNotice> closeHistory = new CopyOnWriteArrayList<>();
    private final List<CompletableFuture<@Nullable Void>> resultsLogged = new CopyOnWriteArrayList<>();

    WirePeerEvents(final WirePeer peer, final WirePeer.Inbox inbox) {
        this.peer = peer;
        this.inbox = inbox;
    }

    static WirePeerEvents observe(final WirePeer peer) {
        return peer.events;
    }

    void onClosed(final CloseNotice notice) {
        inbox.record(WirePeer.CLOSED);
        closeHistory.add(notice);
        closed.complete(notice);
    }

    TransportWire.Incoming awaitRequest() throws InterruptedException {
        return inbox.awaitRequest(Fixtures.TIMEOUT_MS);
    }

    List<TransportWire.Incoming> drainRequests() {
        return inbox.drainRequests();
    }

    CloseNotice awaitClosed() throws InterruptedException {
        try {
            return closed.get(Fixtures.TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError("연결 종료 알림을 " + Fixtures.TIMEOUT_MS + "ms 안에 받지 못했다", e);
        }
    }

    List<String> log() {
        return inbox.logSnapshot();
    }

    void logResult(final WirePeer.SentRequest sent) {
        final CompletableFuture<@Nullable Void> logged = new CompletableFuture<>();
        sent.observe(() -> {
            inbox.record(WirePeer.RESULT);
            logged.complete(null);
        });
        resultsLogged.add(logged);
    }

    void awaitResultsLogged() {
        for (final CompletableFuture<@Nullable Void> logged : resultsLogged) {
            Fixtures.await(logged);
        }
    }

    List<CloseNotice> closedNotices() {
        return new ArrayList<>(closeHistory);
    }

    void awaitReceivedBytes(final long atLeast) {
        Fixtures.awaitUntil(
                () -> peer.passage().readBytes() >= atLeast,
                "받은 바이트가 " + atLeast + "에 이르지 못했다: " + peer.passage().readBytes());
    }
}
