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
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@NullMarked
class StrandVersionTest {

    private static final String CLASS_ENTRY = "io/github/ppzxc/strand/core/StrandVersion.class";
    private static final String JAR_VERSION = "4.5.6";
    private static final String FALLBACK_VERSION = "7.7.7";
    private static final String JAR_SUFFIX = ".jar";

    @TempDir
    Path tempDir;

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
    void returnsNullForUnreadableOrUnusableCodeSource() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final Path notAJar = Files.write(Files.createTempFile(tempDir, "not-a-jar", JAR_SUFFIX), new byte[] {1, 2, 3});

        softly.assertThat(StrandVersion.versionOf(null)).isNull();
        softly.assertThat(StrandVersion.versionOf(codeSource(tempDir.toUri().toURL())))
                .isNull();
        softly.assertThat(StrandVersion.versionOf(codeSource(notAJar.toUri().toURL())))
                .isNull();
        softly.assertThat(StrandVersion.versionOf(codeSource(new URL("https://example.invalid/strand-core.jar"))))
                .isNull();
        softly.assertAll();
    }

    @Test
    void fallsBackToPackageVersionWhenManifestCannotBeRead() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final Path notAJar = Files.write(Files.createTempFile(tempDir, "not-a-jar", JAR_SUFFIX), new byte[] {1, 2, 3});

        softly.assertThat(StrandVersion.resolve(null, FALLBACK_VERSION)).isEqualTo(FALLBACK_VERSION);
        softly.assertThat(StrandVersion.resolve(codeSource(null), FALLBACK_VERSION))
                .isEqualTo(FALLBACK_VERSION);
        softly.assertThat(StrandVersion.resolve(codeSource(notAJar.toUri().toURL()), FALLBACK_VERSION))
                .isEqualTo(FALLBACK_VERSION);
        softly.assertThat(StrandVersion.resolve(codeSource(tempDir.toUri().toURL()), null))
                .isNull();
        softly.assertAll();
    }

    @Test
    void treatsBlockedCodeSourceLookupAsAbsent() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(StrandVersion.codeSourceOf(() -> {
                    throw new SecurityException("blocked");
                }))
                .isNull();
        final CodeSource source = codeSource(null);
        softly.assertThat(StrandVersion.codeSourceOf(() -> source)).isSameAs(source);
        softly.assertAll();
    }

    @Test
    void manifestVersionWinsOverPackageVersion() throws IOException, ReflectiveOperationException {
        final Path jar = jarWithManifest(JAR_VERSION);

        assertThat(StrandVersion.resolve(codeSource(jar.toUri().toURL()), FALLBACK_VERSION))
                .isEqualTo(JAR_VERSION);
    }

    private static CodeSource codeSource(final @Nullable URL location) {
        return new CodeSource(location, (Certificate[]) null);
    }

    private Path jarWithManifest(final @Nullable String implVersion) throws IOException {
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

    private static InputStream openClassBytes() {
        final InputStream stream = StrandVersion.class.getResourceAsStream("/" + CLASS_ENTRY);
        if (stream == null) {
            throw new IllegalStateException("테스트 클래스패스에서 " + CLASS_ENTRY + "를 찾을 수 없다");
        }
        return stream;
    }

    private static String versionLoadedFrom(final Path jar) throws IOException, ReflectiveOperationException {
        final URL[] urls = {jar.toUri().toURL()};
        try (URLClassLoader loader = new URLClassLoader(urls, null)) {
            final Class<?> type = loader.loadClass("io.github.ppzxc.strand.core.StrandVersion");
            return (String) type.getMethod("get").invoke(null);
        }
    }
}
