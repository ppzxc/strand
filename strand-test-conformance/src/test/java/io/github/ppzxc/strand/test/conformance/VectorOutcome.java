package io.github.ppzxc.strand.test.conformance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorOutcome {

    enum Status {
        PASS,
        FAIL,
        UNSUPPORTED
    }

    private final String outcomeVectorId;
    private final Status outcomeStatus;
    private final List<String> outcomeDetails;

    private VectorOutcome(final String vectorId, final Status status, final List<String> details) {
        this.outcomeVectorId = vectorId;
        this.outcomeStatus = status;
        this.outcomeDetails = Collections.unmodifiableList(new ArrayList<>(details));
    }

    static VectorOutcome pass(final String vectorId) {
        return new VectorOutcome(vectorId, Status.PASS, Collections.emptyList());
    }

    static VectorOutcome failed(final String vectorId, final String reason) {
        return new VectorOutcome(vectorId, Status.FAIL, Collections.singletonList(String.valueOf(reason)));
    }

    static VectorOutcome unsupported(final String vectorId, final List<String> features) {
        return new VectorOutcome(vectorId, Status.UNSUPPORTED, features);
    }

    String vectorId() {
        return outcomeVectorId;
    }

    Status status() {
        return outcomeStatus;
    }

    List<String> details() {
        return outcomeDetails;
    }
}
