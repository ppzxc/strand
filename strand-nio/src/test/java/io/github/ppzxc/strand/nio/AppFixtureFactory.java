package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test factory intentionally uses NIO TLS test support across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class AppFixtureFactory {
    private AppFixtureFactory() {}

    static AppFixture plain() {
        return plain(8, 8, 4);
    }

    static AppFixture plain(final long perConnection, final long owner, final long connections) {
        return new AppFixture(
                limits(perConnection, owner, connections, NioSecurity.externallySecured()),
                NioSecurity.externallySecured(),
                NioSecurity.externallySecured());
    }

    static AppFixture tls() {
        final NioSecurity client = NioSecurity.tls(TlsTestSupport.client());
        return new AppFixture(limits(8, 8, 4, client), NioSecurity.tls(TlsTestSupport.server()), client);
    }

    static NioSecurity strangerSecurity() {
        return NioSecurity.tls(TlsTestSupport.stranger());
    }

    static ResourceLimits limits(
            final long perConnection, final long owner, final long connections, final NioSecurity security) {
        final AppFixture.Builder spec = new AppFixture.Builder()
                .connection(options -> options.limit(perConnection))
                .owner(options -> {
                    options.limit(owner);
                    options.connectionCount(connections);
                });
        return spec.build(security);
    }
}
