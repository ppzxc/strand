package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class RequestResultAssertions {
    private RequestResultAssertions() {}

    static void statusWhenDone(
            final SoftAssertions softly, final Result<RequestResult> result, final boolean done, final int status) {
        if (done) {
            softly.assertThat(result.resultNow().status()).isEqualTo(status);
        }
    }

    static void certaintyWhenDone(
            final SoftAssertions softly,
            final Result<RequestResult> result,
            final boolean done,
            final Certainty certainty) {
        if (done) {
            softly.assertThat(result.resultNow().certainty()).isEqualTo(certainty);
        }
    }
}
