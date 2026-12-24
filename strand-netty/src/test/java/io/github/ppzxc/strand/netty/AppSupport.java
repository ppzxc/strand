package io.github.ppzxc.strand.netty;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;

final class AppSupport {
    private AppSupport() {}

    static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
