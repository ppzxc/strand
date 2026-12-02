package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class AppFixtureWork5 extends AppFixtureWork4 {
    AppFixtureWork5(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        super(limits, serverSecurity, clientSecurity);
    }

    static AppFixture plain(final long perConnection, final long owner, final long connections) {
        return new AppFixture(
                limits(perConnection, owner, connections, NettySecurity.externallySecured()),
                NettySecurity.externallySecured(),
                NettySecurity.externallySecured());
    }

    static AppFixture tls() {
        final NettySecurity client = NettySecurity.tls(TlsTestSupport.client());
        return new AppFixture(limits(8, 8, 4, client), NettySecurity.tls(TlsTestSupport.server()), client);
    }

    void requestWhenServed(final NettyStrandConnection connection, final Request request, boolean unanswered)
            throws InterruptedException {
        boolean served = false;
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestHandle handle = connection.request(request);
            Thread.sleep(50);
            if (!handle.result().isDone() || handle.result().resultNow().status() != Status.UNAVAILABLE) {
                served = true;
                break;
            }
        }
        requireServed(served);
    }

    RequestResult requestWhenServed(final NettyStrandConnection connection, final Request request)
            throws InterruptedException, ExecutionException, TimeoutException {
        final List<RequestResult> found = new ArrayList<>();
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestResult result = result(connection.request(request).result());
            if (result.status() != Status.UNAVAILABLE) {
                found.add(result);
                break;
            }
            Thread.sleep(20);
        }
        return requireResult(found);
    }
}
