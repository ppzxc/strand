package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test control reads owner budget state to assert NIO resource reservations.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigConnectionControl {
    private final AppFixture fixture;
    private final NioStrandConnection activeConnection;
    private final OwnerBudgets owner;

    EngineRigConnectionControl(
            final AppFixture fixture, final NioStrandConnection connection, final OwnerBudgets owner) {
        this.fixture = fixture;
        this.activeConnection = connection;
        this.owner = owner;
    }

    NioStrandConnection connection() {
        return activeConnection;
    }

    RequestHandle request(final Request request) {
        return activeConnection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return activeConnection.request(request, options);
    }

    boolean isClosed() {
        return activeConnection.closed().isDone();
    }

    void close() {
        activeConnection.close();
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(activeConnection.closed());
    }

    long used(final Resource resource) {
        return activeConnection.resourceUsage(resource).current();
    }

    long ownerUsed(final Resource resource) {
        return owner.usage(resource).current();
    }
}
