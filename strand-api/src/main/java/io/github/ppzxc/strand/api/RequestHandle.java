package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Controls a submitted request and exposes its result and lifecycle events. */
@NullMarked
public interface RequestHandle {

    /** Returns the request's retained result. */
    Result<RequestResult> result();

    /** Requests cancellation of this request. */
    void cancel();
}
