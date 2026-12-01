package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Minimum per-resource reservation needed for protocol progress. */
@NullMarked
public final class MinimumProgressSpace {
    private final long frame;
    private final long control;
    private final long result;
    private final long plaintext;
    private final long ciphertext;
    private final long tlsControl;

    private MinimumProgressSpace(
            final long frame,
            final long control,
            final long result,
            final long plaintext,
            final long ciphertext,
            final long tlsControl) {
        this.frame = frame;
        this.control = control;
        this.result = result;
        this.plaintext = plaintext;
        this.ciphertext = ciphertext;
        this.tlsControl = tlsControl;
    }

    /// Creates a non-negative per-resource progress reservation.
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static MinimumProgressSpace of(
            final long frame,
            final long control,
            final long result,
            final long plaintext,
            final long ciphertext,
            final long tlsControl) {
        if (frame < 0 || control < 0 || result < 0 || plaintext < 0 || ciphertext < 0 || tlsControl < 0) {
            throw new IllegalArgumentException("minimum progress space cannot be negative");
        }
        return new MinimumProgressSpace(frame, control, result, plaintext, ciphertext, tlsControl);
    }

    /// Returns the required progress reservation for a resource.
    public long get(final Resource resource) {
        final long minimum;
        switch (resource) {
            case FRAME_ASSEMBLY_BYTES:
                minimum = frame;
                break;
            case CONTROL_OUTPUT_BYTES:
                minimum = control;
                break;
            case RESULT_EVENT_BYTES:
                minimum = result;
                break;
            case TLS_PLAINTEXT_BYTES:
                minimum = plaintext;
                break;
            case TLS_CIPHERTEXT_BYTES:
                minimum = ciphertext;
                break;
            case TLS_CONTROL_BYTES:
                minimum = tlsControl;
                break;
            default:
                throw new IllegalArgumentException("not a progress resource: " + resource);
        }
        return minimum;
    }
}
