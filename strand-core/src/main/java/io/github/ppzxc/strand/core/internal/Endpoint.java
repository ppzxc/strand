package io.github.ppzxc.strand.core.internal;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Stateful protocol endpoint that validates frames and produces events and output. */
@NullMarked
public final class Endpoint extends EndpointDispatch {

    private final UnitSink unitSink = new UnitSink();

    private Endpoint(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    public static Endpoint server(final EndpointConfig config) {
        return new Endpoint(true, config);
    }

    public static Endpoint client(final EndpointConfig config) {
        final Endpoint endpoint = new Endpoint(false, config);
        endpoint.send(Frames.preface());
        endpoint.sendHello();
        return endpoint;
    }

    public TransportClose transportClose() {
        final TransportClose close;
        if (phase.isEnded()) {
            final boolean outputPending = output.isPending();
            close = outputPending ? TransportClose.PENDING_OUTPUT : TransportClose.IMMEDIATE;
        } else {
            close = TransportClose.NONE;
        }
        return close;
    }

    public ReceiveProgress receiveBounded(
            final byte[] bytes,
            final int offset,
            final int length,
            final int maximumUnits,
            final CollectionSpace space) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(space, "space");
        if (offset < 0 || length < 0 || offset > bytes.length - length || maximumUnits < 0) {
            throw new IllegalArgumentException("유효하지 않은 입력 범위 또는 처리 한도");
        }
        final ReceiveProgress progress;
        if (maximumUnits == 0 || !enterReceive()) {
            progress = new ReceiveProgress(0, false);
        } else {
            try {
                unitSink.prepare(space);
                progress = slicer.slice(bytes, offset, length, maximumUnits, unitSink);
            } finally {
                receiving = false;
            }
        }
        return progress;
    }

    private ReceiveProgress receiveWholeUnit(
            final byte[] bytes,
            final int offset,
            final int length,
            final boolean supported,
            final CollectionSpace space) {
        if (slicer.hasBuffered()) {
            throw new IllegalStateException("스트림 입력으로 받아 둔 바이트가 남아 있어 단위로 입력할 수 없다");
        }
        final ReceiveProgress progress;
        if (enterReceive()) {
            try {
                if (hasSpace(space)) {
                    slicer.sliceWhole(bytes, offset, length, supported, unitSink);
                    progress = new ReceiveProgress(supported ? length : 0, false);
                } else {
                    progress = new ReceiveProgress(0, true);
                }
            } finally {
                receiving = false;
            }
        } else {
            progress = new ReceiveProgress(0, false);
        }
        return progress;
    }

    public ReceiveProgress receiveUnit(
            final byte[] bytes, final int offset, final int length, final CollectionSpace space) {
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(space, "space");
        if (offset < 0 || length < 0 || offset > bytes.length - length) {
            throw new IllegalArgumentException("유효하지 않은 입력 범위");
        }
        return receiveWholeUnit(bytes, offset, length, true, space);
    }

    public ReceiveProgress receiveUnsupportedInput(final CollectionSpace space) {
        Objects.requireNonNull(space, "space");
        return receiveWholeUnit(NO_BYTES, 0, 0, false, space);
    }

    /** Transport-level close classification reported to the protocol endpoint. */
    public enum TransportClose {
        NONE,

        PENDING_OUTPUT,

        IMMEDIATE
    }

    private final class UnitSink implements UnitSlicer.SliceSink {

        private @Nullable CollectionSpace space;

        void prepare(final CollectionSpace space) {
            this.space = space;
        }

        @Override
        public boolean isEnded() {
            return phase.isEnded();
        }

        @Override
        public UnitSlicer.Stage stage() {
            final UnitSlicer.Stage stage;
            if (phase.awaitingPreface()) {
                stage = UnitSlicer.Stage.PREFACE;
            } else if (phase.awaitingFirstFrame()) {
                stage = UnitSlicer.Stage.FIRST_FRAME;
            } else {
                stage = UnitSlicer.Stage.FRAME;
            }
            return stage;
        }

        @Override
        public boolean hasSpace() {
            return Endpoint.this.hasSpace(Objects.requireNonNull(space));
        }

        @Override
        public void prefaceReceived() {
            phase.prefaceVerified();
            sendHello();
        }

        @Override
        public void firstFrameVerified() {
            phase.firstFrameVerified();
        }

        @Override
        public void frame(final byte[] bytes, final int off, final int size) {
            handle(bytes, off, size);
        }

        @Override
        public void closeWithoutClose() {
            Endpoint.this.closeWithoutClose();
        }

        @Override
        public void badLength(final byte[] bytes, final int off) {
            rejectBadLength(bytes, off);
        }

        @Override
        public void connectionError() {
            Endpoint.this.connectionError();
        }
    }
}
