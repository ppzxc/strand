package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

@FunctionalInterface
@NullMarked
public interface CredentialVerifier {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    AuthenticationResult verify(Credentials credentials) throws Exception;
}
