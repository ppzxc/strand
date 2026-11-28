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
/// A mismatch exits with expected and actual versions for all three artifacts.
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
            throw new IllegalStateException(
                    "Published versions do not match: core expected " + coreExpected + " but found " + coreActual
                            + ", NIO expected " + nioExpected + " but found " + nioActual + ", Netty expected "
                            + nettyExpected + " but found " + nettyActual + ".");
        }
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

    @SuppressWarnings({"InitializeInline", "PMD.LawOfDemeter"})
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD LocalVariableDeclarationShouldBeAtStartOfBlock requires declarations before their assignments in this resource flow; Error Prone recommends inlining those assignments.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "Reading a dependency jar manifest requires following JDK ProtectionDomain, CodeSource, URL, and JarFile accessors; the method only inspects artifact metadata.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String readJarVersion(final String probeClassName)
            throws ClassNotFoundException, IOException, URISyntaxException {
        final Class<?> probeClass;
        final ProtectionDomain protectionDomain;
        final CodeSource codeSource;
        final String version;
        probeClass = Class.forName(probeClassName, false, contextClassLoader());
        protectionDomain = probeClass.getProtectionDomain();
        codeSource = protectionDomain.getCodeSource();
        if (codeSource == null) {
            version = "(No code source for " + probeClassName + ")";
        } else {
            final URI location;
            final File jar;
            location = codeSource.getLocation().toURI();
            jar = new File(location);
            try (JarFile jarFile = new JarFile(jar)) {
                final Manifest manifest;
                manifest = jarFile.getManifest();
                if (manifest == null) {
                    version = "(No manifest for " + probeClassName + ")";
                } else {
                    version = manifestVersion(manifest, probeClassName);
                }
            }
        }
        return version;
    }

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD LocalVariableDeclarationShouldBeAtStartOfBlock requires manifest lookup locals to be declared before assignment, while Error Prone recommends inline initialization.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String manifestVersion(final Manifest manifest, final String probeClassName) {
        final Map<Object, Object> attributes;
        final Object manifestEntry;
        final String version;
        attributes = manifest.getMainAttributes();
        manifestEntry = attributes.get(new Attributes.Name(VERSION_KEY));
        if (manifestEntry == null) {
            version = "(No Implementation-Version for " + probeClassName + ")";
        } else {
            version = manifestEntry.toString();
        }
        return version;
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
