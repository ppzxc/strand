package io.github.ppzxc.strand.conformance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class VectorOutcome {

    enum Status {
        PASS,
        FAIL,
        UNSUPPORTED
    }

    private final String vectorId;
    private final Status status;
    private final List<String> details;

    private VectorOutcome(final String vectorId, final Status status, final List<String> details) {
        this.vectorId = vectorId;
        this.status = status;
        this.details = Collections.unmodifiableList(new ArrayList<>(details));
    }

    static VectorOutcome pass(final String vectorId) {
        return new VectorOutcome(vectorId, Status.PASS, Collections.emptyList());
    }

    static VectorOutcome fail(final String vectorId, final String reason) {
        return new VectorOutcome(vectorId, Status.FAIL, Collections.singletonList(String.valueOf(reason)));
    }

    static VectorOutcome unsupported(final String vectorId, final List<String> features) {
        return new VectorOutcome(vectorId, Status.UNSUPPORTED, features);
    }

    String vectorId() {
        return vectorId;
    }

    Status status() {
        return status;
    }

    List<String> details() {
        return details;
    }
}
