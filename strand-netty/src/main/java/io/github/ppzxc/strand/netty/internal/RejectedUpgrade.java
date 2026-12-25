package io.github.ppzxc.strand.netty.internal;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.util.ReferenceCountUtil;
import java.util.Objects;
import java.util.function.Supplier;

final class RejectedUpgrade extends ChannelInboundHandlerAdapter {
    private final Supplier<WebSocketWire> wire;

    RejectedUpgrade(final Supplier<WebSocketWire> wire) {
        super();
        this.wire = wire;
    }

    @Override
    public void channelRead(final ChannelHandlerContext ctx, final Object message) {
        if (message instanceof HttpResponse
                && !Objects.equals(((HttpResponse) message).status(), HttpResponseStatus.SWITCHING_PROTOCOLS)) {
            final HttpResponseStatus status = ((HttpResponse) message).status();
            ReferenceCountUtil.release(message);
            wire.get().failUpgrade(new WireUpgradeException("업그레이드 응답이 거절됐다: " + status, status.code()));
        } else {
            ctx.fireChannelRead(message);
        }
    }
}
