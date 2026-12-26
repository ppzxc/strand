package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.concurrent.Callable;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ResourceLimitsForConnectionsTest {
    private static final MinimumProgressSpace TLS = MinimumProgressSpace.of(200, 201, 202, 203, 204, 205);
    private static final MinimumProgressSpace PLAIN = MinimumProgressSpace.of(200, 201, 202, 0, 0, 0);

    private static ConnectionLimits connection(final long bodyBytes, final MinimumProgressSpace space) {
        return ConnectionLimits.builder()
                .outgoingRequests(2, bodyBytes)
                .incomingRequests(3, 101)
                .responseBytes(102)
                .handlerTasks(4)
                .observations(5)
                .preparationBytes(103)
                .progressBytes(space)
                .build();
    }

    @Test
    void everyOwnerLimitIsTheConnectionLimitTimesTheConnections() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionLimits connection = connection(100, TLS);

        final ResourceLimits limits = ResourceLimits.forConnections(connection, 7);

        softly.assertThat(limits.perConnection()).isSameAs(connection);
        softly.assertThat(EnumSet.range(Resource.OUTGOING_REQUESTS, Resource.TLS_CONTROL_BYTES))
                .allSatisfy(resource ->
                        assertThat(limits.perOwner().get(resource)).isEqualTo(7 * connection.get(resource)));
        softly.assertThat(EnumSet.range(Resource.PREPARING_CONNECTIONS, Resource.FACTORY_TASKS))
                .allSatisfy(
                        resource -> assertThat(limits.perOwner().get(resource)).isEqualTo(7));
        softly.assertAll();
    }

    @Test
    void progressSpaceFillsEachProgressLimit() {
        final ConnectionLimits connection = connection(100, TLS);

        assertThat(EnumSet.range(Resource.FRAME_ASSEMBLY_BYTES, Resource.TLS_CONTROL_BYTES))
                .allSatisfy(resource -> assertThat(connection.get(resource)).isEqualTo(TLS.get(resource)));
    }

    @Test
    void aPlainConnectionNeedsNoTlsSpace() {
        final ResourceLimits limits = ResourceLimits.forConnections(connection(100, PLAIN), 7);

        assertThat(limits.perOwner().get(Resource.TLS_CIPHERTEXT_BYTES)).isZero();
    }

    @Test
    void aTotalThatOverflowsIsRejected() {
        final Callable<ResourceLimits> overflowing =
                () -> ResourceLimits.forConnections(connection(Long.MAX_VALUE / 2, PLAIN), 3);

        assertThatThrownBy(overflowing::call).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void theNumberOfConnectionsMustBePositive() {
        final Callable<ResourceLimits> none = () -> ResourceLimits.forConnections(connection(100, PLAIN), 0);

        assertThatThrownBy(none::call)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("CONNECTIONS");
    }
}
