package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Inbound frame dispatch. */
@NullMarked
class EndpointDispatch extends EndpointRequests {

    protected EndpointDispatch(final boolean server, final EndpointConfig config) {
        super(server, config);
    }

    protected void dispatchControl(
            final byte[] bytes,
            final int off,
            final int size,
            final int type,
            final int extensionsLength,
            final long streamId) {
        final boolean ack = (Frames.flagsOf(bytes, off) & Flags.ACK) != 0;
        final ConnectionPhase.Admission admission = phase.admit(type, ack);
        if (admission == ConnectionPhase.Admission.RESERVED) {
            if (extensionsLength != 0) {
                connectionError();
            }
        } else if (extensionsLength == 0 && (type == FrameType.RESET || streamId == 0)) {
            dispatchAdmitted(bytes, off, size, type, streamId, ack, admission);
        } else {
            connectionError();
        }
    }

    protected void dispatch(final byte[] bytes, final int off, final int size) {
        timers.frameReceived(now);
        final int type = Frames.typeOf(bytes, off);
        final int extensionsLength = Frames.extensionsLengthOf(bytes, off);
        final long streamId = Frames.streamIdOf(bytes, off);
        if (type == FrameType.CLOSE) {
            handleClose(bytes, off, size, extensionsLength, streamId);
        } else if (extensionsLength > size - Frames.HEADER_SIZE) {
            connectionError();
        } else if (type >= FrameType.FIRST_APPLICATION) {
            handleApplication(bytes, off, size, type, extensionsLength, streamId);
        } else {
            dispatchControl(bytes, off, size, type, extensionsLength, streamId);
        }
    }

    protected void handle(final byte[] bytes, final int off, final int size) {
        dispatch(bytes, off, size);

        conclude();
    }
}
