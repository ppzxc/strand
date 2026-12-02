package io.github.ppzxc.strand.core;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.security.CodeSource;
import java.util.function.Supplier;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Reads the Strand version recorded in the packaged artifact manifest. */
@NullMarked
public final class StrandVersion {

    private StrandVersion() {}

    /** Returns the packaged Strand version, or null when no manifest version is
     * available. */
    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "The JDK exposes a class code source through ProtectionDomain; version lookup needs that metadata.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static @Nullable String get() {
        final CodeSource source =
                codeSourceOf(() -> StrandVersion.class.getProtectionDomain().getCodeSource());
        return resolve(source, StrandVersion.class.getPackage().getImplementationVersion());
    }

    @SuppressWarnings("PMD.OnlyOneReturn")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "Security denial means code source is absent; the catch returns null without state or cleanup to defer.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static @Nullable CodeSource codeSourceOf(final Supplier<@Nullable CodeSource> supplier) {
        try {
            return supplier.get();
        } catch (SecurityException e) {
            return null;
        }
    }

    static @Nullable String resolve(final @Nullable CodeSource source, final @Nullable String packageVersion) {
        final String fromManifest = versionOf(source);
        return fromManifest != null ? fromManifest : packageVersion;
    }

    @SuppressWarnings({"PMD.LawOfDemeter", "PMD.OnlyOneReturn"})
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "Reading a packaged version requires the JDK JarFile and Manifest metadata accessors.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "Missing, inaccessible, non-JAR, or versionless metadata means no packaged version; early null exits keep those cases explicit.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static @Nullable String versionOf(final @Nullable CodeSource source) {
        if (source == null || source.getLocation() == null) {
            return null;
        }
        try {
            final File file = new File(source.getLocation().toURI());
            if (!file.isFile()) {
                return null;
            }
            try (JarFile jar = new JarFile(file)) {
                final Manifest manifest = jar.getManifest();
                return manifest == null
                        ? null
                        : manifest.getMainAttributes().getValue(Attributes.Name.IMPLEMENTATION_VERSION);
            }
        } catch (IOException | URISyntaxException | IllegalArgumentException | SecurityException e) {
            return null;
        }
    }
}
