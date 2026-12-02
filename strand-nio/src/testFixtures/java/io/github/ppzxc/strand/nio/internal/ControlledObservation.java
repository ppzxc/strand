package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/** Frame queries for a controlled passage. */
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Controlled passage frame queries stay public on the passage through this package-private base.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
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
