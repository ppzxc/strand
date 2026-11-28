package io.github.ppzxc.strand.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.cert.Certificate;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StrandVersionTest {

    private static final String CLASS_ENTRY = "io/github/ppzxc/strand/core/StrandVersion.class";

    @TempDir
    Path tempDir;

    @Test
    void returnsImplementationVersionFromJarManifest() throws Exception {
        final Path jar = jarWithManifest("1.2.3");

        assertThat(versionLoadedFrom(jar)).isEqualTo("1.2.3");
    }

    @Test
    void returnsNullWhenManifestHasNoImplementationVersion() throws Exception {
        final Path jar = jarWithManifest(null);

        assertThat(versionLoadedFrom(jar)).isNull();
    }

    @Test
    void returnsNullWhenClassesAreNotPackagedInJar() {

        assertThat(StrandVersion.get()).isNull();
    }

    @Test
    void readsManifestOfTheJarGivenAsCodeSource() throws Exception {
        final Path jar = jarWithManifest("4.5.6");

        assertThat(StrandVersion.versionOf(codeSource(jar.toUri().toURL()))).isEqualTo("4.5.6");
    }

    @Test
    void returnsNullWhenJarHasNoManifest() throws Exception {
        final Path jar = Files.createTempFile(tempDir, "no-manifest", ".jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar))) {
            jos.putNextEntry(new ZipEntry("x.txt"));
            jos.closeEntry();
        }

        assertThat(StrandVersion.versionOf(codeSource(jar.toUri().toURL()))).isNull();
    }

    @Test
    void returnsNullForUnreadableOrUnusableCodeSource() throws Exception {
        final Path notAJar = Files.write(Files.createTempFile(tempDir, "not-a-jar", ".jar"), new byte[] {1, 2, 3});

        assertThat(StrandVersion.versionOf(null)).isNull();
        assertThat(StrandVersion.versionOf(codeSource(tempDir.toUri().toURL()))).isNull();
        assertThat(StrandVersion.versionOf(codeSource(notAJar.toUri().toURL()))).isNull();
        assertThat(StrandVersion.versionOf(codeSource(new URL("https://example.invalid/strand-core.jar"))))
                .isNull();
    }

    @Test
    void fallsBackToPackageVersionWhenManifestCannotBeRead() throws Exception {
        final Path notAJar = Files.write(Files.createTempFile(tempDir, "not-a-jar", ".jar"), new byte[] {1, 2, 3});

        assertThat(StrandVersion.resolve(null, "7.7.7")).isEqualTo("7.7.7");
        assertThat(StrandVersion.resolve(codeSource(null), "7.7.7")).isEqualTo("7.7.7");
        assertThat(StrandVersion.resolve(codeSource(notAJar.toUri().toURL()), "7.7.7"))
                .isEqualTo("7.7.7");
        assertThat(StrandVersion.resolve(codeSource(tempDir.toUri().toURL()), null))
                .isNull();
    }

    @Test
    void treatsBlockedCodeSourceLookupAsAbsent() {
        assertThat(StrandVersion.codeSourceOf(() -> {
                    throw new SecurityException("blocked");
                }))
                .isNull();
        final CodeSource source = codeSource(null);
        assertThat(StrandVersion.codeSourceOf(() -> source)).isSameAs(source);
    }

    @Test
    void manifestVersionWinsOverPackageVersion() throws Exception {
        final Path jar = jarWithManifest("4.5.6");

        assertThat(StrandVersion.resolve(codeSource(jar.toUri().toURL()), "7.7.7"))
                .isEqualTo("4.5.6");
    }

    private static CodeSource codeSource(final @Nullable URL location) {
        return new CodeSource(location, (Certificate[]) null);
    }

    private Path jarWithManifest(final String implementationVersion) throws IOException {
        final Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (implementationVersion != null) {
            manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, implementationVersion);
        }
        final Path jar = Files.createTempFile(tempDir, "strand-version", ".jar");
        try (OutputStream out = Files.newOutputStream(jar);
                JarOutputStream jos = new JarOutputStream(out, manifest);
                InputStream classBytes = openClassBytes()) {
            jos.putNextEntry(new ZipEntry(CLASS_ENTRY));
            final byte[] buffer = new byte[4096];
            int read;
            while ((read = classBytes.read(buffer)) != -1) {
                jos.write(buffer, 0, read);
            }
            jos.closeEntry();
        }
        return jar;
    }

    private static InputStream openClassBytes() {
        final InputStream stream = StrandVersion.class.getClassLoader().getResourceAsStream(CLASS_ENTRY);
        if (stream == null) {
            throw new IllegalStateException("테스트 클래스패스에서 " + CLASS_ENTRY + "를 찾을 수 없다");
        }
        return stream;
    }

    private static String versionLoadedFrom(final Path jar) throws Exception {
        final URL[] urls = {jar.toUri().toURL()};
        try (URLClassLoader loader = new URLClassLoader(urls, null)) {
            final Class<?> type = loader.loadClass("io.github.ppzxc.strand.core.StrandVersion");
            return (String) type.getMethod("get").invoke(null);
        }
    }
}
