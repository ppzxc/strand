package io.github.ppzxc.strand.core;

import static io.github.ppzxc.strand.core.StrandVersionFixture.FALLBACK_VERSION;
import static io.github.ppzxc.strand.core.StrandVersionFixture.JAR_SUFFIX;
import static io.github.ppzxc.strand.core.StrandVersionFixture.codeSource;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StrandVersionManifestTest {

    @TempDir
    Path tempDir;

    static final String CLASS_ENTRY = "io/github/ppzxc/strand/core/StrandVersion.class";
    static final String JAR_VERSION = "4.5.6";

    static InputStream openClassBytes() {
        final InputStream stream = StrandVersion.class.getResourceAsStream("/" + CLASS_ENTRY);
        if (stream == null) {
            throw new IllegalStateException("테스트 클래스패스에서 " + CLASS_ENTRY + "를 찾을 수 없다");
        }
        return stream;
    }

    Path jarWithManifest(final @Nullable String implVersion) throws IOException {
        final Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (implVersion != null) {
            manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, implVersion);
        }
        final Path jar = Files.createTempFile(tempDir, "strand-version", JAR_SUFFIX);
        try (OutputStream out = Files.newOutputStream(jar);
                JarOutputStream jos = new JarOutputStream(out, manifest);
                InputStream classBytes = openClassBytes()) {
            jos.putNextEntry(new ZipEntry(CLASS_ENTRY));
            final byte[] buffer = new byte[4096];
            for (int read = classBytes.read(buffer); read != -1; read = classBytes.read(buffer)) {
                jos.write(buffer, 0, read);
            }
            jos.closeEntry();
        }
        return jar;
    }

    static String versionLoadedFrom(final Path jar) throws IOException, ReflectiveOperationException {
        final URL[] urls = {jar.toUri().toURL()};
        try (URLClassLoader loader = AccessController.doPrivileged(
                (PrivilegedAction<URLClassLoader>) () -> new URLClassLoader(urls, null))) {
            final Class<?> type = loader.loadClass("io.github.ppzxc.strand.core.StrandVersion");
            return (String) type.getMethod("get").invoke(null);
        }
    }

    @Test
    void returnsImplementationVersionFromJarManifest() throws IOException, ReflectiveOperationException {
        final Path jar = jarWithManifest("1.2.3");

        assertThat(versionLoadedFrom(jar)).isEqualTo("1.2.3");
    }

    @Test
    void returnsNullWhenManifestHasNoImplementationVersion() throws IOException, ReflectiveOperationException {
        final Path jar = jarWithManifest(null);

        assertThat(versionLoadedFrom(jar)).isNull();
    }

    @Test
    void returnsNullWhenClassesAreNotPackagedInJar() {

        assertThat(StrandVersion.get()).isNull();
    }

    @Test
    void readsManifestOfTheJarGivenAsCodeSource() throws IOException {
        final Path jar = jarWithManifest(JAR_VERSION);

        assertThat(StrandVersion.versionOf(codeSource(jar.toUri().toURL()))).isEqualTo(JAR_VERSION);
    }

    @Test
    void returnsNullWhenJarHasNoManifest() throws IOException {
        final Path jar = Files.createTempFile(tempDir, "no-manifest", JAR_SUFFIX);
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar))) {
            jos.putNextEntry(new ZipEntry("x.txt"));
            jos.closeEntry();
        }

        assertThat(StrandVersion.versionOf(codeSource(jar.toUri().toURL()))).isNull();
    }

    @Test
    void manifestVersionWinsOverPackageVersion() throws IOException, ReflectiveOperationException {
        final Path jar = jarWithManifest(JAR_VERSION);

        assertThat(StrandVersion.resolve(codeSource(jar.toUri().toURL()), FALLBACK_VERSION))
                .isEqualTo(JAR_VERSION);
    }
}
