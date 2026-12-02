package io.github.ppzxc.strand.api;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/** Application request payload and optional protocol extensions. */
@NullMarked
public final class Request {
    private final int requestType;
    private final byte[] requestPayload;
    private final Extensions extensionData;

    private Request(final int type, final byte[] payload, final Extensions extensions) {
        this.requestType = type;
        this.requestPayload = payload;
        this.extensionData = extensions;
    }

    /** Creates a request with the supplied application type and payload. */
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static Request of(final int type, final byte[] payload) {
        if (type < 0x100 || type > 0xffff) {
            throw new IllegalArgumentException("type must be an application frame type");
        }
        return new Request(
                type,
                Objects.requireNonNull(payload, "payload").clone(),
                Extensions.builder().build());
    }

    /** Returns a copy of this request with the supplied protocol extensions. */
    public Request extensions(final Extensions value) {
        return new Request(requestType, requestPayload, Objects.requireNonNull(value));
    }

    /** Returns this request's protocol extensions. */
    public Extensions extensions() {
        return extensionData;
    }

    /** Returns the application frame type. */
    public int type() {
        return requestType;
    }

    /** Returns the payload length in bytes. */
    public int payloadLength() {
        return requestPayload.length;
    }

    /** Returns a copy of the request payload. */
    public byte[] payload() {
        return requestPayload.clone();
    }
}
