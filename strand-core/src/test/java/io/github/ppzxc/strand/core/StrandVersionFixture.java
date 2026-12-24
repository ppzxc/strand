package io.github.ppzxc.strand.core;

import java.net.URL;
import java.security.CodeSource;
import java.security.cert.Certificate;
import org.jspecify.annotations.Nullable;

final class StrandVersionFixture {

    static final String JAR_SUFFIX = ".jar";
    static final String FALLBACK_VERSION = "7.7.7";

    private StrandVersionFixture() {}

    static CodeSource codeSource(final @Nullable URL location) {
        return new CodeSource(location, (Certificate[]) null);
    }
}
