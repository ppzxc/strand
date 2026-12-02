package io.github.ppzxc.strand.core.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Golden {

    private static final Path RESOURCE_DIR = Paths.get("src/test/resources/io/github/ppzxc/strand/core/internal");

    private Golden() {}

    static String sha256(final String text) {
        try {
            final byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            final StringBuilder hex = new StringBuilder();
            for (final byte b : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<String> lines(final String resource, final List<String> actual) {
        final boolean updating = Objects.equals(System.getenv("STRAND_GOLDEN_UPDATE"), "1");
        if (updating) {
            writeGolden(resource, actual);
        }
        return updating ? actual : readGolden(resource);
    }

    private static void writeGolden(final String resource, final List<String> actual) {
        if (System.getenv("CI") != null) {
            throw new IllegalStateException("CI에서는 STRAND_GOLDEN_UPDATE를 쓸 수 없다");
        }
        try {
            Files.write(
                    RESOURCE_DIR.resolve(resource),
                    (String.join("\n", actual) + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> readGolden(final String resource) {
        try (InputStream input = Golden.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("골든 파일이 없다: " + resource);
            }
            return Arrays.asList(readStream(input).split("\n"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String readStream(final InputStream input) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[4096];
        for (int read = input.read(buffer); read >= 0; read = input.read(buffer)) {
            bytes.write(buffer, 0, read);
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }
}
