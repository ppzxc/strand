package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings({"PMD.AtLeastOneConstructor"})
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit creates this package-private test class with its implicit constructor; an explicit constructor conflicts with UnnecessaryConstructor.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class ResponseAcceptanceTest {
    @Test
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "PMD block-start declarations conflict with Error Prone InitializeInline in this method.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void identifiesExhaustedResource() {
        final ResponseAcceptance shortage = ResponseAcceptance.resourceExhausted(Resource.RESPONSE_BYTES);
        assertThat(new Object[] {
                    shortage.kind(),
                    shortage.resource().get(),
                    ResponseAcceptance.accepted().resource().isPresent()
                })
                .containsExactly(AcceptanceKind.RESOURCE_EXHAUSTED, Resource.RESPONSE_BYTES, false);
    }
}
