package io.github.ppzxc.strand.core.internal;

abstract class EndpointPart1 extends EndpointPart0 {

    @Override
    boolean isEndpointPart0() {
        return true;
    }

    abstract boolean isEndpointPart1();
}
