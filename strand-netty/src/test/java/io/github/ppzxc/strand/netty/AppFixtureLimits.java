package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;

final class AppFixtureLimits {
    private AppFixtureLimits() {}

    static AppFixture plain(final long perConnection, final long owner, final long connections) {
        return new AppFixture(
                limits(perConnection, owner, connections, NettySecurity.externallySecured()),
                NettySecurity.externallySecured(),
                NettySecurity.externallySecured());
    }

    static ResourceLimits limits(
            final long perConnection, final long owner, final long connections, final NettySecurity security) {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().perConnection(perConnection).connections(connections);
        spec.owner = owner;
        return spec.build(security);
    }

    static long resolveTaskLimit(final ResourceLimits resourceLimits) {
        final ResourceLimits configuredLimits = resourceLimits;
        final OwnerLimits ownerLimits = configuredLimits.perOwner();
        return ownerLimits.get(Resource.RESOLVE_TASKS);
    }
}
