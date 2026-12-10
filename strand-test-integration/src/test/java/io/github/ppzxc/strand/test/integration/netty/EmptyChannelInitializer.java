package io.github.ppzxc.strand.test.integration.netty;

import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class EmptyChannelInitializer extends ChannelInitializer<Channel> {
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @Override
    protected void initChannel(final Channel channel) {}
}
