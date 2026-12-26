package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

@FunctionalInterface
public interface CredentialVerifier {

    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            justification =
                    "The callback contract permits checked provider failures, which the engine reports through the authentication failure path.")
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    AuthenticationResult verify(AuthenticationRequest request) throws Exception;
}
