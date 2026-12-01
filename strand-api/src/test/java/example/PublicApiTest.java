package example;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import java.util.Arrays;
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
class PublicApiTest {
    @Test
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "PMD block-start declarations conflict with Error Prone InitializeInline in this method.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void applicationCanConfigureBothScopes() {
        final ConnectionLimits connection = ConnectionLimits.builder()
                .outgoingRequests(1, 100)
                .incomingRequests(1, 100)
                .responseBytes(100)
                .handlerTasks(1)
                .observations(1)
                .preparationBytes(100)
                .progressBytes(100, 100, 100, 100, 100, 100)
                .build();
        final OwnerLimits owner = OwnerLimits.builder()
                .preparingConnections(1)
                .totalConnections(1)
                .preparationTasks(1, 1, 1)
                .outgoingRequests(1, 100)
                .incomingRequests(1, 100)
                .responseBytes(100)
                .handlerTasks(1)
                .observations(1)
                .preparationBytes(100)
                .progressBytes(100, 100, 100, 100, 100, 100)
                .build();
        final ResourceLimits limits = ResourceLimits.builder()
                .perConnection(connection)
                .perOwner(owner)
                .build();
        assertThat(new long[] {
                    limits.perOwner().get(Resource.TOTAL_CONNECTIONS),
                    limits.perConnection().get(Resource.FRAME_ASSEMBLY_BYTES)
                })
                .containsExactly(1, 100);
    }
}
