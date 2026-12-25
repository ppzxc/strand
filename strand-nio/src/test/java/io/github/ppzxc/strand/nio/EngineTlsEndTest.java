package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import io.github.ppzxc.strand.nio.internal.TlsEngines;
import io.github.ppzxc.strand.nio.internal.TlsPassage;
import io.github.ppzxc.strand.nio.internal.TlsRecords;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.io.EOFException;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@ParameterizedClass
@ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
class EngineTlsEndTest extends RequestOutcomeFixture {
    private static final int CLOSE_TYPE = 0x0003;
    private static final int CLOSE_PAYLOAD = 12;

    private final TrackedResources closeables = new TrackedResources();
    private final InMemoryPassage transport;
    private final SSLEngine peerEngine;
    private final TlsPassage client;
    private final TlsPassage server;

    EngineTlsEndTest(final String protocol) throws IOException {
        super();
        final TlsSizes sizes = TlsSizes.of(TlsTestSupport.client());
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        transport = closeables.track(pair.first());
        peerEngine = TlsRecords.server(protocol);
        client = closeables.track(
                new TlsPassage(transport, TlsEngines.client(TlsTestSupport.client(), "localhost", 1), sizes));
        server = closeables.track(new TlsPassage(closeables.track(pair.second()), peerEngine, sizes));
    }

    @BeforeEach
    void startTheEngine() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        TlsRecords.handshake(client, server);
        useRig(new EngineRig(
                ConnectionParams.Role.CLIENT,
                null,
                transport,
                server,
                null,
                new EngineRigTuning().passage(raw -> client)));
        rig.controls().driver().start();
    }

    @AfterEach
    void closePassages() throws IOException {
        closeables.close();
    }

    private RequestHandle sendOne() {
        final RequestHandle handle = send();
        rig.controls().driver().settle();
        return handle;
    }

    private byte[] pingsThenTheResponse(final int pings) {
        final byte[][] frames = new byte[pings + 1][];
        for (int i = 0; i < pings; i++) {
            frames[i] = EngineReadPauseFixture.ping(i);
        }
        final long stream = rig.controls().peerWire().requestStreams().get(0);
        frames[pings] = EngineReadPauseFixture.frame(EngineRig.TYPE, 0, 0, stream, BODY);
        return TlsRecords.joined(frames);
    }

    private CloseNotice noticeAfterReceiving(final byte[]... records)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        transport.inject(TlsRecords.joined(records));
        rig.controls().driver().settle();
        assertThat(rig.controls().connectionControl().isClosed()).isTrue();
        return rig.controls().connectionControl().closeNotice();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 200})
    void aResponseAheadOfThePeersCloseNotifyIsDeliveredAndTheConnectionEnds(final int pings)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle answered = sendOne();

        final CloseNotice notice = noticeAfterReceiving(
                TlsRecords.wrap(peerEngine, pingsThenTheResponse(pings)), TlsRecords.closeNotify(peerEngine));

        assertOutcome(answered, Status.OK, Certainty.RESPONSE);
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 200})
    void aResponseAheadOfACorruptRecordIsDeliveredAndTheNoticeReportsTheTlsFailure(final int pings)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle answered = sendOne();

        final CloseNotice notice = noticeAfterReceiving(
                TlsRecords.wrap(peerEngine, pingsThenTheResponse(pings)), TlsRecords.corrupted(peerEngine));

        assertOutcome(answered, Status.OK, Certainty.RESPONSE);
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(SSLException.class);
        assertThat(rig.controls().peerWire().sawEnd()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 200})
    void aStrandCloseAheadOfTheCloseNotifyIsStillReportedAsThePeersClose(final int pings)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final RequestHandle answered = sendOne();
        final byte[] close = EngineReadPauseFixture.frame(CLOSE_TYPE, 0, 0, 0, new byte[CLOSE_PAYLOAD]);

        final CloseNotice notice = noticeAfterReceiving(
                TlsRecords.wrap(peerEngine, TlsRecords.joined(pingsThenTheResponse(pings), close)),
                TlsRecords.closeNotify(peerEngine));

        assertOutcome(answered, Status.OK, Certainty.RESPONSE);
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
    }
}
