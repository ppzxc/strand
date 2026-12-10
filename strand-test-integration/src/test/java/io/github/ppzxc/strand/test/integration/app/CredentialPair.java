package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static io.github.ppzxc.strand.test.integration.app.AppWait.awaitTrue;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.core.TrackedResources;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CredentialPair {
    static final long EXCESSIVE_USE = 5;
    static final long UNAUTHENTICATED = 7;

    final AppRig rig;
    final AppTypes.Connection client;
    final AppTypes.Connection server;
    final List<AppTypes.Inbound> served = new CopyOnWriteArrayList<>();

    CredentialPair(final TrackedResources closeables, final RigKind kind) {
        rig = kind.open();
        closeables.track(rig);
        final AtomicReference<AppTypes.Connection> accepted = new AtomicReference<>();
        final AppTypes.Server serverEndpoint = rig.server(new AppRig.ServerSetup().factory(connection -> {
            accepted.set(connection);
            return new AppTypes.Prepared(served::add, () -> {});
        }));
        final AppTypes.Listener listener = AppWait.get(serverEndpoint.listen());
        closeables.track(listener::close);
        client = AppWait.get(rig.client().connect(listener.address()));
        closeables.track(client::abort);
        awaitTrue(() -> accepted.get() != null);
        server = accepted.get();
    }

    CloseNotice clientNotice() {
        return rig.result(client.closed());
    }

    CloseNotice serverNotice() {
        return rig.result(server.closed());
    }

    boolean clientClosed() {
        return client.closed().isDone();
    }

    boolean serverClosed() {
        return server.closed().isDone();
    }

    void onClient(final Consumer<AppTypes.Connection> action) {
        action.accept(client);
    }

    void onServer(final Consumer<AppTypes.Connection> action) {
        action.accept(server);
    }

    void respond(final int status, final byte[] body) {
        served.get(0).respond(status, body);
    }

    void sendPending() {
        while (served.isEmpty()) {
            final RequestHandle handle =
                    client.request(Request.of(TYPE, "p".getBytes(StandardCharsets.UTF_8)), RequestOptions.noDeadline());
            awaitTrue(() -> !served.isEmpty() || handle.result().isDone());
        }
        assertThat(served).hasSize(1);
    }
}
