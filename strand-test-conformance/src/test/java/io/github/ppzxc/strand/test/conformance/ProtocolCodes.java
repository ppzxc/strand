package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonElement;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ProtocolCodes {

    private ProtocolCodes() {}

    static int errorCode(final JsonElement element) {
        return element.getAsJsonPrimitive().isString()
                ? Protocol.ERROR_CODE_NAMES.indexOf(element.getAsString())
                : element.getAsInt();
    }

    static String nameOfError(final JsonElement element) {
        return nameOfError(errorCode(element));
    }

    static String nameOfError(final int code) {
        return code < Protocol.ERROR_CODE_NAMES.size() ? Protocol.ERROR_CODE_NAMES.get(code) : String.valueOf(code);
    }

    static int statusCode(final JsonElement element) {
        return element.getAsJsonPrimitive().isString()
                ? Protocol.STATUS_NAMES.indexOf(element.getAsString())
                : element.getAsInt();
    }

    static String nameOfStatus(final JsonElement element) {
        return element.getAsJsonPrimitive().isString() ? element.getAsString() : nameOfStatus(element.getAsInt());
    }

    static String nameOfStatus(final int status) {
        return status < Protocol.STATUS_NAMES.size() ? Protocol.STATUS_NAMES.get(status) : String.valueOf(status);
    }
}
