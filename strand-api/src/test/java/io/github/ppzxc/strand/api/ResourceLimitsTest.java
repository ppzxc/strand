package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResourceLimitsTest {
    @Test
    void validatesRuntimeProgressRequirements() {
        final ConnectionLimits limits = ConnectionLimits.builder()
                .outgoingRequests(1, 100)
                .incomingRequests(1, 100)
                .responseBytes(100)
                .handlerTasks(1)
                .observations(1)
                .preparationBytes(100)
                .progressBytes(100, 100, 100, 100, 100, 100)
                .build();
        assertThat(new boolean[] {
                    catchThrowable(() -> limits.requireProgress(101, 100, 100, 100, 100, 100))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> limits.requireProgress(100, 100, 100, 100, 101, 100))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> limits.requireProgress(100, 100, 100, 100, 100, 100)) == null
                })
                .containsExactly(true, true, true);
    }

    @Test
    void allowsOwnerCapSmallerThanConnectionCapWhenMinimumFits() {
        final ConnectionLimits connection = ConnectionLimits.builder()
                .outgoingRequests(1, 100)
                .incomingRequests(1, 100)
                .responseBytes(100)
                .handlerTasks(1)
                .observations(1)
                .preparationBytes(100)
                .progressBytes(200, 100, 100, 100, 100, 100)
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
        assertThat(new boolean[] {
                    catchThrowable(() -> connection.get(Resource.TOTAL_CONNECTIONS))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> owner.get(Resource.TRANSPORTS)) instanceof IllegalArgumentException,
                    catchThrowable(() -> limits.requireProgress(100, 100, 100, 100, 100, 100)) == null,
                    catchThrowable(() -> limits.requireProgress(101, 100, 100, 100, 100, 100))
                            instanceof IllegalArgumentException
                })
                .containsExactly(true, true, true, true);
    }

    @Test
    void rejectsInsufficientProgressSpace() {
        assertThat(new boolean[] {
                    catchThrowable(() -> ConnectionLimits.builder().progressBytes(100, 31, 100, 100, 100, 100))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> ConnectionLimits.builder()
                                    .outgoingRequests(1, 100)
                                    .incomingRequests(1, 100)
                                    .responseBytes(100)
                                    .handlerTasks(1)
                                    .observations(1)
                                    .preparationBytes(100)
                                    .progressBytes(1, 1, 1, 1, 1, 1)
                                    .build())
                            instanceof IllegalArgumentException
                })
                .containsExactly(true, true);
    }

    @Test
    void requiresAllPositiveLimitsAndBothScopes() {
        final ConnectionLimits connection = ConnectionLimits.builder()
                .outgoingRequests(1, 100)
                .incomingRequests(1, 100)
                .responseBytes(100)
                .handlerTasks(1)
                .observations(1)
                .preparationBytes(100)
                .progressBytes(100, 100, 100, 100, 100, 100)
                .build();
        assertThat(new boolean[] {
                    catchThrowable(() -> ConnectionLimits.builder().build()) instanceof IllegalStateException,
                    catchThrowable(() -> ConnectionLimits.builder().handlerTasks(0))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> ResourceLimits.builder()
                                    .perConnection(connection)
                                    .build())
                            instanceof IllegalStateException
                })
                .containsExactly(true, true, true);
    }

    @Test
    void minimumProgressSpaceReportsEachResourceAndRejectsOthers() {
        final MinimumProgressSpace space = MinimumProgressSpace.of(11, 22, 33, 0, 0, 0);
        assertThat(new Object[] {
                    space.get(Resource.FRAME_ASSEMBLY_BYTES),
                    space.get(Resource.CONTROL_OUTPUT_BYTES),
                    space.get(Resource.RESULT_EVENT_BYTES),
                    space.get(Resource.TLS_PLAINTEXT_BYTES),
                    space.get(Resource.TLS_CIPHERTEXT_BYTES),
                    space.get(Resource.TLS_CONTROL_BYTES),
                    catchThrowable(() -> space.get(Resource.OUTGOING_REQUESTS)) instanceof IllegalArgumentException
                })
                .containsExactly(11L, 22L, 33L, 0L, 0L, 0L, true);
    }

    @Test
    void shortfallMessageNamesResourceScopeRequiredAndConfigured() {
        final ConnectionLimits connection = ConnectionLimits.builder()
                .outgoingRequests(1, 100)
                .incomingRequests(1, 100)
                .responseBytes(100)
                .handlerTasks(1)
                .observations(1)
                .preparationBytes(100)
                .progressBytes(100, 100, 100, 100, 100, 100)
                .build();
        assertThatThrownBy(() -> connection.requireProgress(100, 100, 101, 100, 100, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RESULT_EVENT_BYTES")
                .hasMessageContaining("per-connection")
                .hasMessageContaining("required=101")
                .hasMessageContaining("configured=100");
    }

    @Test
    void tlsProgressMayBeZeroForAPlainConnection() {
        assertThatCode(() -> ConnectionLimits.builder()
                        .outgoingRequests(1, 100)
                        .incomingRequests(1, 100)
                        .responseBytes(100)
                        .handlerTasks(1)
                        .observations(1)
                        .preparationBytes(100)
                        .progressBytes(100, 100, 100, 0, 0, 0)
                        .build()
                        .requireProgress(100, 100, 100, 0, 0, 0))
                .doesNotThrowAnyException();
    }
}
