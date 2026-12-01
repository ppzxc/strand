package io.github.ppzxc.strand.load;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@NullMarked
class LoadTlsTest {

    @TempDir
    Path temp;

    @Test
    void deleteTreeRemovesNestedFilesAndDirectories() throws IOException {
        final SoftAssertions softly = new SoftAssertions();
        final Path root = Files.createDirectory(temp.resolve("keystore"));
        final Path nested = Files.createDirectories(root.resolve("nested/deeper"));
        final Path file = Files.write(nested.resolve("store.p12"), new byte[] {1});

        LoadTls.deleteTree(root);

        softly.assertThat(Files.exists(file)).isFalse();
        softly.assertThat(Files.exists(nested)).isFalse();
        softly.assertThat(Files.exists(root)).isFalse();
        softly.assertAll();
    }
}
