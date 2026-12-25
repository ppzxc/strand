package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

final class EngineRigFactory {
    private EngineRigFactory() {}

    static EngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return client(new EngineRigTuning());
    }

    static EngineRig client(final EngineRigTuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return create(ConnectionParams.Role.CLIENT, null, null, tuning);
    }

    static EngineRig server(final RequestHandler handler)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return server(handler, (Executor) null);
    }

    static EngineRig server(final RequestHandler handler, final EngineRigTuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return create(ConnectionParams.Role.SERVER, handler, null, tuning);
    }

    static EngineRig server(final RequestHandler handler, final @Nullable Executor appExecutor)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return create(ConnectionParams.Role.SERVER, handler, appExecutor, new EngineRigTuning());
    }

    private static EngineRig create(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final @Nullable Executor appExecutor,
            final EngineRigTuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        final EngineRig rig = new EngineRig(role, handler, pair.first(), pair.second(), appExecutor, tuning);
        rig.controls().driver().start();
        return rig;
    }
}
