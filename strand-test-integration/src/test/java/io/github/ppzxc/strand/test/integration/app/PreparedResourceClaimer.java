package io.github.ppzxc.strand.test.integration.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class PreparedResourceClaimer {
    List<Optional<AppTypes.Prepared>> claim(final AppTypes.Unreleased unreleased, final int callers)
            throws InterruptedException, ExecutionException, TimeoutException {
        final ExecutorService claimers = Executors.newFixedThreadPool(callers);
        final CountDownLatch start = new CountDownLatch(1);
        final List<Future<Optional<AppTypes.Prepared>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < callers; i++) {
                futures.add(claimers.submit(() -> {
                    start.await();
                    return unreleased.claim();
                }));
            }
            start.countDown();
            final List<Optional<AppTypes.Prepared>> claims = new ArrayList<>();
            for (final Future<Optional<AppTypes.Prepared>> future : futures) {
                claims.add(future.get(AppRig.WAIT_SECONDS, TimeUnit.SECONDS));
            }
            return claims;
        } finally {
            start.countDown();
            claimers.shutdownNow();
        }
    }
}
