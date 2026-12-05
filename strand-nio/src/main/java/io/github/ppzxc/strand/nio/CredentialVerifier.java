package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Verifies credentials presented during connection preparation. */
@FunctionalInterface
@NullMarked
public interface CredentialVerifier {

    /// Verifies credentials and returns the authentication decision.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    AuthenticationResult verify(Credentials credentials) throws Exception;
}
