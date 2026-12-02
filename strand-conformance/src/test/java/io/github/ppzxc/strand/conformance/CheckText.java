package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CheckText {

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern PING_PAYLOAD = Pattern.compile("[0-9a-f]{16}");
    private static final Pattern MECHANISM_PATTERN = Pattern.compile("[A-Z0-9_-]{1,20}");

    private CheckText() {}

    static String string(final Check check, final String path, final JsonElement element) {
        if (!Check.isString(element)) {
            throw check.failAt(path, "문자열이어야 한다");
        }
        return element.getAsString();
    }

    static void bool(final Check check, final String path, final JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw check.failAt(path, "불리언이어야 한다");
        }
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "The validator name matches the protocol JSON field it checks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void id(final Check check, final String path, final JsonElement element) {
        final String identifier = string(check, path, element);
        if (!ID_PATTERN.matcher(identifier).matches()) {
            throw check.failAt(path, "kebab-case([a-z0-9]+(-[a-z0-9]+)*)가 아니다: '" + identifier + "'");
        }
    }

    static void nonEmptyText(final Check check, final String path, final JsonElement element) {
        if (string(check, path, element).isEmpty()) {
            throw check.failAt(path, "비어 있으면 안 된다");
        }
    }

    static void oneOf(final Check check, final String path, final JsonElement element, final List<String> allowed) {
        final String value = string(check, path, element);
        if (!allowed.contains(value)) {
            throw check.failAt(path, String.join(" 또는 ", allowed) + "여야 한다: " + value);
        }
    }

    static void mechanism(final Check check, final String path, final JsonElement element) {
        final String mechanism = string(check, path, element);
        if (!MECHANISM_PATTERN.matcher(mechanism).matches()) {
            throw check.failAt(path, "대문자·숫자·하이픈·밑줄로 이뤄진 1~20자여야 한다: '" + mechanism + "'");
        }
    }

    static void pingPayload(final Check check, final String path, final JsonElement element) {
        final String payload = string(check, path, element);
        if (!PING_PAYLOAD.matcher(payload).matches()) {
            throw check.failAt(path, "공백 없는 소문자 16자리 hex여야 한다: '" + payload + "'");
        }
    }
}
