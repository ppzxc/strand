package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.util.Version;
import org.junit.jupiter.api.Test;

class NettyRuntimeVersionTest {

    @Test
    void everyNettyModuleHasTheRequestedVersion() {
        assertThat(Version.identify().values())
                .extracting(Version::artifactVersion)
                .containsOnly(System.getProperty("strand.nettyVersion"));
    }
}
