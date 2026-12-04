package io.github.ppzxc.strand.nio.internal;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@NullMarked
class ControlledObservation extends ControlledCapacity {
    ControlledObservation(final Passage delegate) {
        super(delegate);
    }

    public List<ControlledPassage.Frame> writtenFrames() {
        lock.lock();
        try {
            return new ArrayList<>(written.frames);

        } finally {
            lock.unlock();
        }
    }

    public List<ControlledPassage.Frame> readFrames() {
        lock.lock();
        try {
            return new ArrayList<>(read.frames);

        } finally {
            lock.unlock();
        }
    }

    public List<Integer> writtenFrameTypes() {
        final List<Integer> types = new ArrayList<>();
        for (final ControlledPassage.Frame frame : writtenFrames()) {
            types.add(frame.type());
        }
        return types;
    }

    public long writtenBytes() {
        lock.lock();
        try {
            return written.totalBytes;

        } finally {
            lock.unlock();
        }
    }

    public long readBytes() {
        lock.lock();
        try {
            return read.totalBytes;

        } finally {
            lock.unlock();
        }
    }
}
