package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Checks that a connection's first stream id belongs to its role. */
@NullMarked
final class FirstStream {
    private FirstStream() {}

    static long checked(final boolean server, final EndpointConfig config) {
        final int ownStart = server ? EndpointBudget.SERVER_FIRST_ID : EndpointBudget.CLIENT_FIRST_ID;
        final long firstStreamId = config.getFirstStreamId(ownStart);
        final int ownParity = server ? 0 : 1;
        if ((firstStreamId & 1) != ownParity) {
            throw new IllegalArgumentException(
                    "nextStreamId " + firstStreamId + "는 " + (server ? "서버(짝수)" : "클라이언트(홀수)") + "의 번호 공간이 아니다");
        }
        return firstStreamId;
    }
}
