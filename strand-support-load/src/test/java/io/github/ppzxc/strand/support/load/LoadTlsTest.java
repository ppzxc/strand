package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@NullMarked
class LoadTlsTest {

    @TempDir
    Path temp;

    @Test
    @SuppressWarnings({"PMD.UnitTestContainsTooManyAsserts"})
    void deleteTreeRemovesNestedFilesAndDirectories() throws IOException {
        final Path root = Files.createDirectory(temp.resolve("keystore"));
        final Path nested = Files.createDirectories(root.resolve("nested/deeper"));
        final Path file = Files.write(nested.resolve("store.p12"), new byte[] {1});

        LoadTls.deleteTree(root);

        assertThat(Files.exists(file)).isFalse();
        assertThat(Files.exists(nested)).isFalse();
        assertThat(Files.exists(root)).isFalse();
    }
}
