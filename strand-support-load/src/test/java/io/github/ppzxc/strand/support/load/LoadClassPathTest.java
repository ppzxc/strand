package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class LoadClassPathTest {
    @TempDir
    Path dir;

    @Test
    @Timeout(60)
    void aToolStartedWithARelativeClassPathThroughALinkMeetsItsOwnChildren() throws IOException, InterruptedException {
        final Path target = Files.createDirectories(dir.resolve("deep/nested")).toRealPath();
        Files.createSymbolicLink(dir.resolve("link"), target);
        final String relative = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator, -1))
                .map(entry -> "link/../"
                        + target.relativize(Path.of(entry).toAbsolutePath())
                                .toString()
                                .substring(3))
                .collect(Collectors.joining(File.pathSeparator));

        assertThat(runTool(relative))
                .as(new LauncherScripts(dir).recorded("tool.txt"))
                .isZero();
    }

    @Test
    @Timeout(60)
    void aToolWhoseLinkedDirectoryChangedIsAnotherTool() throws IOException, InterruptedException {
        final Path target = Files.createDirectories(dir.resolve("classes"));
        Files.writeString(target.resolve("content"), "before\n");
        final Path link = Files.createSymbolicLink(dir.resolve("link"), target);
        final Path content = target.resolve("content");
        final String change = new LauncherScripts(dir)
                .launcher(
                        "change.sh",
                        "echo after > '" + content + "'\n\"$@\" | { read -r hello; echo before > '" + content
                                + "'; echo \"$hello\"; cat; }\n");

        final int exit =
                runTool(System.getProperty("java.class.path") + File.pathSeparator + link, "--server-launcher", change);

        assertThat(exit).isEqualTo(1);
        assertThat(new LauncherScripts(dir).recorded("tool.txt")).contains("서버의 도구 배포본이 다르다");
    }

    private int runTool(final String classPath, final String... more) throws IOException, InterruptedException {
        final String[] command = {
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp",
            classPath,
            LoadCli.class.getName(),
            "run",
            "--plaintext",
            "--warmup",
            "200ms",
            "--measure",
            "300ms",
            "--repetitions",
            "1"
        };
        return new ProcessBuilder(CliOutcome.concat(command, more))
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(dir.resolve("tool.txt").toFile())
                .start()
                .waitFor();
    }
}
