package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

record LauncherScripts(Path dir) {
    static final String RECORD_PID = "echo $$ > \"$0.pid\"\nexec \"$@\"\n";

    String launcher(final String name, final String script) throws IOException {
        return "sh " + Files.writeString(dir.resolve(name), script);
    }

    String recorded(final String name) throws IOException {
        return Files.readString(dir.resolve(name)).strip();
    }

    void awaitFile(final String name) throws InterruptedException {
        while (Files.notExists(dir.resolve(name))) {
            Thread.sleep(Duration.ofMillis(50));
        }
    }

    void assertGone(final String name) throws IOException {
        final long pid = Long.parseLong(recorded(name + ".pid"));
        assertThat(ProcessHandle.of(pid).filter(ProcessHandle::isAlive))
                .as(name + " pid " + pid)
                .isEmpty();
    }
}
