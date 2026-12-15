package io.github.ppzxc.strand.netty;

@FunctionalInterface
public interface CredentialVerifier {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    AuthenticationResult verify(Credentials credentials) throws Exception;
}
