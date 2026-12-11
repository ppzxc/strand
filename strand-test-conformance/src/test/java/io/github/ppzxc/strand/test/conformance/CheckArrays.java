package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CheckArrays {

    private CheckArrays() {}

    static JsonArray array(final Check check, final String path, final JsonElement element) {
        if (!element.isJsonArray()) {
            throw check.failAt(path, "배열이어야 한다");
        }
        return element.getAsJsonArray();
    }

    static void requirementIds(final Check check, final String path, final JsonElement element) {
        final JsonArray array = array(check, path, element);
        if (array.isEmpty()) {
            throw check.failAt(path, "비어 있으면 안 된다");
        }
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            final String requirementId = CheckText.string(check, Check.item(path, i), array.get(i));
            if (!Check.REQUIREMENT_ID.matcher(requirementId).matches()) {
                throw check.failAt(
                        Check.item(path, i), "요구사항 식별자가 아니다(req-로 시작하는 소문자 kebab-case): '" + requirementId + "'");
            }
            if (!seen.add(requirementId)) {
                throw check.failAt(Check.item(path, i), "요구사항 식별자가 두 번 나온다: '" + requirementId + "'");
            }
        }
    }

    static void hex(final Check check, final String path, final JsonElement element) {
        final String text = CheckText.string(check, path, element);
        int digits = 0;
        for (int i = 0; i < text.length(); i++) {
            final char character = text.charAt(i);
            if (character == ' ' || character == '\t' || character == '\n' || character == '\r') {
                continue;
            }
            checkHexDigit(check, path, character);
            digits++;
        }
        if (digits % 2 != 0) {
            throw check.failAt(path, "hex 길이가 홀수다: " + digits);
        }
    }

    static void checkHexDigit(final Check check, final String path, final char character) {
        if (character >= 'A' && character <= 'F') {
            throw check.failAt(path, "hex에 대문자가 있다(소문자만 허용): " + character);
        }
        if (!((character >= '0' && character <= '9') || (character >= 'a' && character <= 'f'))) {
            throw check.failAt(path, "hex가 아닌 문자: " + character);
        }
    }

    static void extensions(final Check check, final String path, final JsonElement element) {
        final JsonArray array = array(check, path, element);
        for (int i = 0; i < array.size(); i++) {
            CheckObjects.object(check, Check.item(path, i), array.get(i), VectorSchema.EXTENSION_ENTRY);
        }
    }

    static void uniqueAppTypes(final Check check, final String path, final JsonElement element) {
        final JsonArray array = array(check, path, element);
        final Set<BigInteger> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            VectorSchema.APP_TYPE.check(check, Check.item(path, i), array.get(i));
            final BigInteger value = CheckNumbers.integer(array.get(i));
            if (!seen.add(value)) {
                throw check.failAt(Check.item(path, i), "중복 값: " + value);
            }
        }
    }

    static void flags(final Check check, final String path, final JsonElement element, final List<String> allowed) {
        final JsonArray array = array(check, path, element);
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            final String flag = CheckText.string(check, Check.item(path, i), array.get(i));
            if (!allowed.contains(flag)) {
                throw check.failAt(Check.item(path, i), "허용되지 않는 플래그: " + flag + " (허용: " + allowed + ")");
            }
            if (!seen.add(flag)) {
                throw check.failAt(Check.item(path, i), "플래그 중복: " + flag);
            }
        }
    }
}
