package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface RequestHandle {

    Result<RequestResult> result();

    void cancel();
}
