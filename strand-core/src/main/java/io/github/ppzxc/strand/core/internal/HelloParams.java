package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class HelloParams {

    static final int HELLO_PARAM_SIZE = 6;

    static final int MAX_FRAME_SIZE_ID = 0x0001;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the HELLO parameter's exact specification name and `_ID` suffix.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final int MAX_CONCURRENT_STREAMS_ID = 0x0002;

    static final int CAPABILITIES_ID = 0x0003;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the default paired with the exact HELLO frame-size parameter name.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final long DEFAULT_MAX_FRAME_SIZE = 65_536L;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the default paired with the exact HELLO concurrent-streams parameter name.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final long DEFAULT_MAX_CONCURRENT_STREAMS = 100L;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "Keep the frame-size upper bound distinct from the configured default.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final long MAX_FRAME_SIZE_UPPER_LIMIT = 1_048_576L;

    private HelloParams() {}
}
