package io.github.ppzxc.strand.nio;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

@NullMarked
class NioStrandBuilderFixture {

    ExecutorService executor;

    AppFixture fixture;

    @BeforeEach
    void setUp() {
        executor = Executors.newCachedThreadPool();
        fixture = AppFixtureFactory.plain();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
        fixture.close();
    }

    NioStrandClient.Builder complete() {
        return NioStrandClient.builder()
                .executor(executor)
                .resourceLimits(fixture.resourceLimits)
                .preparationDeadline(Duration.ofSeconds(1))
                .shutdownGrace(Duration.ofMillis(500))
                .shutdownDeadline(Duration.ofSeconds(2))
                .security(NioSecurity.externallySecured());
    }
}
