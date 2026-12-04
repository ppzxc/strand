package io.github.ppzxc.strand.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class StrandVersionTest extends StrandVersionPart0 {
    private static CodeSource blockedCodeSource() {
        throw new SecurityException("blocked");
    }

    @Override
    boolean isStrandVersionPart0() {
        return true;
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
        softly.assertThat(StrandVersion.codeSourceOf(StrandVersionTest::blockedCodeSource))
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
}
