package io.github.ppzxc.strand.api;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;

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

    @SuppressWarnings("PMD.ShortMethodName")
    public static Request of(final int type, final byte[] payload) {
        if (type < 0x100 || type > 0xffff) {
            throw new IllegalArgumentException("type must be an application frame type");
        }
        return new Request(
                type,
                Objects.requireNonNull(payload, "payload").clone(),
                Extensions.builder().build());
    }

    public Request extensions(final Extensions value) {
        return new Request(requestType, requestPayload, Objects.requireNonNull(value));
    }

    public Extensions extensions() {
        return extensionData;
    }

    public int type() {
        return requestType;
    }

    public int payloadLength() {
        return requestPayload.length;
    }

    public byte[] payload() {
        return requestPayload.clone();
    }
}
