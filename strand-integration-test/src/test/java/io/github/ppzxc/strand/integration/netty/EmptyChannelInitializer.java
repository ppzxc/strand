package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class EmptyChannelInitializer extends ChannelInitializer<Channel> {
    @SuppressWarnings("PMD.UncommentedEmptyMethodBody")
    @PolicyException(
            rule = "PMD.UncommentedEmptyMethodBody",
            reason = "This callback intentionally has no effect; adding behavior would violate its contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    protected void initChannel(final Channel channel) {}
}
