package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyEngineConnectionEndWork2 extends NettyEngineConnectionEndWork {
    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    NettyEngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = NettyEngineRig.client(new NettyEngineRig.Tuning().closeFinish(Duration.ofMillis(FINISH_MS)));
        return rig;
    }

    RequestHandle send() {
        return rig.request(Request.of(NettyEngineRig.TYPE, BODY));
    }

    CloseNotice notice() throws InterruptedException, ExecutionException, TimeoutException {
        return rig.closeNotice();
    }

    RequestResult result(final RequestHandle handle) throws InterruptedException, ExecutionException, TimeoutException {
        return rig.result(handle.result());
    }
}
