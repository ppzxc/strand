package io.github.ppzxc.strand.core;

import static io.github.ppzxc.strand.core.StrandVersionFixture.FALLBACK_VERSION;
import static io.github.ppzxc.strand.core.StrandVersionFixture.JAR_SUFFIX;
import static io.github.ppzxc.strand.core.StrandVersionFixture.codeSource;

import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StrandVersionFallbackTest {

    @TempDir
    Path tempDir;

    private static CodeSource blockedCodeSource() {
        throw new SecurityException("blocked");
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
        softly.assertThat(StrandVersion.codeSourceOf(StrandVersionFallbackTest::blockedCodeSource))
                .isNull();
        final CodeSource source = codeSource(null);
        softly.assertThat(StrandVersion.codeSourceOf(() -> source)).isSameAs(source);
        softly.assertAll();
    }
}
