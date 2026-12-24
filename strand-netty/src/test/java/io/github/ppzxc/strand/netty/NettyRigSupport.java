package io.github.ppzxc.strand.netty;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class NettyRigSupport {
    private NettyRigSupport() {}

    static void awaitTrue(final BooleanSupplier condition) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("기다린 조건이 되지 않았다");
            }
            Thread.sleep(2);
        }
    }
}
