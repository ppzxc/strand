package io.github.ppzxc.strand.core.internal;

abstract class EndpointPart0 {

    static final int MAX_EXTENSIONS = 8192;
    static final String RESET_REFUSED_3 = "00000014000400000000000000000003" + "0000" + "0000" + "00000003";
    static final String RESET_REFUSED_7 = "00000014000400000000000000000007" + "0000" + "0000" + "00000003";
    static final EndpointConfig IDLE_ONE_SECOND =
            EndpointConfig.defaults().ackTimeoutMs(5000).idleIntervalMs(1000);

    static Endpoint server() {
        return Drive.server(EndpointConfig.defaults().idleIntervalMs(0));
    }

    abstract boolean isEndpointPart0();
}
