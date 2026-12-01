package io.github.ppzxc.strand.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit 5 constructs this package-private test class through its implicit no-argument constructor; an explicit empty constructor adds no behavior.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class LoadTlsTest {

    @TempDir
    Path temp;

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
