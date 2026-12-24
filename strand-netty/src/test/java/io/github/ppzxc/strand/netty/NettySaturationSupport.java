package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.logging.Logger;

final class NettySaturationSupport {

    static final String FIRST_PAYLOAD = "first";

    static final byte HOLD_BYTE = (byte) 'x';

    static final byte ANSWER_BYTE = (byte) 'b';

    static final byte IGNORE_BYTE = (byte) 'g';

    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");

    private NettySaturationSupport() {}

    static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(5);
        }
    }

    static void respondOrHold(final IncomingRequest request, final CountDownLatch hold) throws InterruptedException {
        if (request.payload()[0] == HOLD_BYTE) {
            hold.await();
        } else {
            request.respond(Status.OK, AppSupport.bytes("ok"));
        }
    }
}
