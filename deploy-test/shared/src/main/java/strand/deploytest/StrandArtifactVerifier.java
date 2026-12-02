package strand.deploytest;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.StrandVersion;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import org.jspecify.annotations.NullMarked;

/// Checks that published Strand artifacts match requested versions.
///
/// A mismatch fails with the expected and actual versions of all three artifacts.
@NullMarked
public final class StrandArtifactVerifier {

    private static final int ARG_COUNT = 3;

    private static final String NIO_PROBE_CLASS = "io.github.ppzxc.strand.nio.internal.TcpPassage";

    private static final String NETTY_PROBE_CLASS = "io.github.ppzxc.strand.netty.NettyStrandClient";

    private static final String NETTY_TYPE = "io.netty.channel.EventLoopGroup";

    private static final String VERSION_KEY = "Implementation-Version";

    private StrandArtifactVerifier() {}

    /// Verifies that core, NIO, and Netty versions match the supplied values.
    public static void main(final String[] arguments) {
        if (arguments.length != ARG_COUNT) {
            throw new IllegalArgumentException("Expected core, NIO, and Netty versions.");
        }
        verifyVersions(arguments[0], StrandVersion.get(), arguments[1], jarVersion(NIO_PROBE_CLASS), arguments[2], nettyVersion());
    }

    private static void verifyVersions(
            final String coreExpected,
            final String coreActual,
            final String nioExpected,
            final String nioActual,
            final String nettyExpected,
            final String nettyActual) {
        if (!versionMatches(coreExpected, coreActual)
                || !versionMatches(nioExpected, nioActual)
                || !versionMatches(nettyExpected, nettyActual)) {
            throw new IllegalStateException("버전 불일치\n"
                    + describe("", coreExpected, coreActual)
                    + describe("strand-nio ", nioExpected, nioActual)
                    + describe("strand-netty ", nettyExpected, nettyActual));
        }
    }

    private static String describe(final String label, final String expected, final String actual) {
        return label + "expected=" + expected + "\n" + label + "actual=" + actual + "\n";
    }

    private static boolean versionMatches(final String expected, final String actual) {
        return expected.equals(actual);
    }

    private static String nettyVersion() {
        String version;
        try {
            Class.forName(NETTY_TYPE, false, contextClassLoader());
            version = jarVersion(NETTY_PROBE_CLASS);
        } catch (ClassNotFoundException e) {
            version = "(Netty type not found: " + NETTY_TYPE + ")";
        }
        return version;
    }

    private static String jarVersion(final String probeClassName) {
        String version;
        try {
            version = readJarVersion(probeClassName);
        } catch (ClassNotFoundException e) {
            version = "(Probe class not found: " + probeClassName + ")";
        } catch (IOException | URISyntaxException | SecurityException e) {
            version = "(Could not read jar manifest for " + probeClassName + ")";
        }
        return version;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "Reading a dependency jar manifest requires following JDK ProtectionDomain, CodeSource, URL, and JarFile accessors; the method only inspects artifact metadata.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String readJarVersion(final String probeClassName)
            throws ClassNotFoundException, IOException, URISyntaxException {
        final Class<?> probeClass = Class.forName(probeClassName, false, contextClassLoader());
        final ProtectionDomain protectionDomain = probeClass.getProtectionDomain();
        final CodeSource codeSource = protectionDomain.getCodeSource();
        return codeSource == null
                ? "(No code source for " + probeClassName + ")"
                : jarManifestVersion(codeSource.getLocation().toURI(), probeClassName);
    }

    private static String jarManifestVersion(final URI location, final String probeClassName)
            throws IOException {
        final File jar = new File(location);
        try (JarFile jarFile = new JarFile(jar)) {
            final Manifest manifest = jarFile.getManifest();
            return manifest == null
                    ? "(No manifest for " + probeClassName + ")"
                    : manifestVersion(manifest, probeClassName);
        }
    }

    private static String manifestVersion(final Manifest manifest, final String probeClassName) {
        final Map<Object, Object> attributes = manifest.getMainAttributes();
        final Object manifestEntry = attributes.get(new Attributes.Name(VERSION_KEY));
        return manifestEntry == null
                ? "(No Implementation-Version for " + probeClassName + ")"
                : manifestEntry.toString();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "The thread context class loader is the container-aware Java API needed to load dependencies in both consumer modes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static ClassLoader contextClassLoader() {
        ClassLoader classLoader;
        classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = ClassLoader.getSystemClassLoader();
        }
        return classLoader;
    }
}
