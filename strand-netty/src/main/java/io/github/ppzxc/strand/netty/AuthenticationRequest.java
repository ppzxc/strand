package io.github.ppzxc.strand.netty;

import java.net.SocketAddress;
import java.security.cert.Certificate;
import java.util.Collections;
import java.util.List;

public final class AuthenticationRequest {
    private final String mechanismValue;
    private final byte[] secretValue;
    private final SocketAddress peerAddress;
    private final List<Certificate> certificates;

    AuthenticationRequest(
            final String mechanism,
            final byte[] secret,
            final SocketAddress remoteAddress,
            final List<Certificate> peerCertificates) {
        this.mechanismValue = mechanism;
        this.secretValue = secret.clone();
        this.peerAddress = remoteAddress;
        this.certificates = Collections.unmodifiableList(peerCertificates);
    }

    public String mechanism() {
        return mechanismValue;
    }

    public byte[] secret() {
        return secretValue.clone();
    }

    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    public List<Certificate> peerCertificates() {
        return certificates;
    }

    @Override
    public String toString() {
        return "AuthenticationRequest[mechanism=" + mechanismValue + ", secret=<redacted>, remoteAddress=" + peerAddress
                + "]";
    }
}
