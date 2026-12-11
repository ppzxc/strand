package io.github.ppzxc.strand.support.load;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
interface ServerBackend {
    int listen() throws ExecutionException, InterruptedException, TimeoutException;

    void shutdown() throws ExecutionException, InterruptedException, TimeoutException;
}
