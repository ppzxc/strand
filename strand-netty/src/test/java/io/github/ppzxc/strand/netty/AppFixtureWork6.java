package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.ResourceLimits;
import org.jspecify.annotations.NullMarked;

@NullMarked
class AppFixtureWork6 extends AppFixtureWork5 {
    AppFixtureWork6(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        super(limits, serverSecurity, clientSecurity);
    }

    static AppFixture plain() {
        return plain(8, 8, 4);
    }
}
