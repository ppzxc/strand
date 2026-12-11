package io.github.ppzxc.strand.support.examples;

import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.nio.Credentials;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ExampleSupport {

    private static final Logger LOGGER = Logger.getLogger(ExampleSupport.class.getName());

    static final int DEMO_REQUEST_TYPE = 256;

    static final int STATUS_OK = 0;

    static final long TIMEOUT_SECONDS = 5;

    static final String AUTH_MECHANISM = "BEARER";

    static final byte[] AUTH_CREDENTIALS = "demo-token".getBytes(StandardCharsets.UTF_8);

    private ExampleSupport() {}

    static void log(final String message) {
        LOGGER.info(message);
    }

    static void logFailure(final String message) {
        LOGGER.warning(message);
    }

    static Credentials credentials() {
        return Credentials.of(AUTH_MECHANISM, AUTH_CREDENTIALS);
    }

    static void handleResult(final RequestResult result) {
        switch (result.certainty()) {
            case RESPONSE:
                log("  -> 응답을 받았다. status=" + result.status() + " body="
                        + new String(result.payload(), StandardCharsets.UTF_8));
                break;
            case NOT_PROCESSED:
                log("  -> 처리되지 않았다. 다시 보내도 안전하다");
                break;
            case UNKNOWN:
                log("  -> 처리 여부를 알 수 없다. 멱등 키 없이 다시 보내지 않는다");
                break;
        }
    }

    static String arg(final String[] args, final int index, final String fallback) {
        return args.length > index ? args[index] : fallback;
    }
}
