package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class Check {

    static final String ROOT = "";

    private static final int MAX_DECIMAL_DIGITS = 20;

    private static final Pattern ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern PING_PAYLOAD = Pattern.compile("[0-9a-f]{16}");

    static final Pattern REQUIREMENT_ID = Pattern.compile("req-[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern DECIMAL = Pattern.compile("0|[1-9][0-9]*");

    private static final Pattern MECHANISM = Pattern.compile("[A-Z0-9_-]{1,20}");

    private final String fileName;
    private final String location;

    private Check(final String fileName, final String location) {
        this.fileName = fileName;
        this.location = location;
    }

    static Check forFile(final String fileName) {
        return new Check(fileName, "");
    }

    static Check forVector(final String fileName, final int index, final JsonElement element) {
        return new Check(fileName, locationOf(index, idOrEmpty(element)));
    }

    static Check forVector(final String fileName, final int index, final String id) {
        return new Check(fileName, locationOf(index, id));
    }

    private static String locationOf(final int index, final String id) {
        return id.isEmpty() ? "[" + index + "]" : "[" + index + "](id=" + id + ")";
    }

    private static String idOrEmpty(final JsonElement element) {
        if (element.isJsonObject() && isString(element.getAsJsonObject().get("id"))) {
            return element.getAsJsonObject().get("id").getAsString();
        }
        return "";
    }

    InvalidVectorException fail(final String message) {
        return new InvalidVectorException(fileName + ": " + (location.isEmpty() ? "" : location + " ") + message);
    }

    InvalidVectorException failAt(final String path, final String message) {
        return path.equals(ROOT) ? fail(message) : fail(path + ": " + message);
    }

    static String child(final String path, final String name) {
        return path.equals(ROOT) ? name : path + "." + name;
    }

    static String item(final String path, final int index) {
        return path + "[" + index + "]";
    }

    JsonObject object(final String path, final JsonElement element, final Shape shape) {
        if (!element.isJsonObject()) {
            throw failAt(path, "객체여야 한다");
        }
        final JsonObject object = element.getAsJsonObject();
        for (final String name : object.keySet()) {
            if (!shape.declares(name)) {
                throw failAt(path, "알 수 없는 필드: " + name);
            }
        }
        for (final String name : shape.requiredNames()) {
            if (!object.has(name)) {
                throw failAt(path, "필수 필드 누락: " + name);
            }
        }
        for (final String name : object.keySet()) {
            shape.checkOf(name).check(this, child(path, name), object.get(name));
        }
        return object;
    }

    JsonElement tag(final String path, final JsonElement element, final String tagField) {
        if (!element.isJsonObject()) {
            throw failAt(path, "객체여야 한다");
        }
        final JsonElement tag = element.getAsJsonObject().get(tagField);
        if (tag == null) {
            throw failAt(path, "필수 필드 누락: " + tagField);
        }
        return tag;
    }

    JsonObject objectNamedBy(
            final String path,
            final JsonElement element,
            final String tagField,
            final String tagLabel,
            final Map<String, Shape> shapesByName) {
        final String tagPath = child(path, tagField);
        final String name = string(tagPath, tag(path, element, tagField));
        return object(path, element, shapeFor(tagPath, tagLabel, shapesByName, name));
    }

    Shape shapeFor(
            final String tagPath, final String tagLabel, final Map<String, Shape> shapesByName, final String name) {
        final Shape shape = shapesByName.get(name);
        if (shape == null) {
            throw failAt(tagPath, "알 수 없는 " + tagLabel + ": " + name);
        }
        return shape;
    }

    String string(final String path, final JsonElement element) {
        if (!isString(element)) {
            throw failAt(path, "문자열이어야 한다");
        }
        return element.getAsString();
    }

    JsonArray array(final String path, final JsonElement element) {
        if (!element.isJsonArray()) {
            throw failAt(path, "배열이어야 한다");
        }
        return element.getAsJsonArray();
    }

    void bool(final String path, final JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw failAt(path, "불리언이어야 한다");
        }
    }

    static boolean isString(final JsonElement value) {
        return value != null
                && value.isJsonPrimitive()
                && value.getAsJsonPrimitive().isString();
    }

    void format(final String path, final JsonElement value, final int knownFormat) {
        if (!isInteger(value)) {
            throw failAt(path, "정수여야 한다");
        }
        final BigInteger format = integer(value);
        if (!format.equals(BigInteger.valueOf(knownFormat))) {
            throw failAt(path, "지원하지 않는 format이다(아는 것은 " + knownFormat + "): " + format);
        }
    }

    void id(final String path, final JsonElement element) {
        final String id = string(path, element);
        if (!ID.matcher(id).matches()) {
            throw failAt(path, "kebab-case([a-z0-9]+(-[a-z0-9]+)*)가 아니다: '" + id + "'");
        }
    }

    void nonEmptyText(final String path, final JsonElement element) {
        if (string(path, element).isEmpty()) {
            throw failAt(path, "비어 있으면 안 된다");
        }
    }

    void requirementIds(final String path, final JsonElement element) {
        final JsonArray array = array(path, element);
        if (array.isEmpty()) {
            throw failAt(path, "비어 있으면 안 된다");
        }
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            final String id = string(item(path, i), array.get(i));
            if (!REQUIREMENT_ID.matcher(id).matches()) {
                throw failAt(item(path, i), "요구사항 식별자가 아니다(req-로 시작하는 소문자 kebab-case): '" + id + "'");
            }
            if (!seen.add(id)) {
                throw failAt(item(path, i), "요구사항 식별자가 두 번 나온다: '" + id + "'");
            }
        }
    }

    void oneOf(final String path, final JsonElement element, final List<String> allowed) {
        final String value = string(path, element);
        if (!allowed.contains(value)) {
            throw failAt(path, String.join(" 또는 ", allowed) + "여야 한다: " + value);
        }
    }

    void mechanism(final String path, final JsonElement element) {
        final String mechanism = string(path, element);
        if (!MECHANISM.matcher(mechanism).matches()) {
            throw failAt(path, "대문자·숫자·하이픈·밑줄로 이뤄진 1~20자여야 한다: '" + mechanism + "'");
        }
    }

    void pingPayload(final String path, final JsonElement element) {
        final String payload = string(path, element);
        if (!PING_PAYLOAD.matcher(payload).matches()) {
            throw failAt(path, "공백 없는 소문자 16자리 hex여야 한다: '" + payload + "'");
        }
    }

    private boolean isInteger(final JsonElement element) {
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            return false;
        }
        try {
            element.getAsBigDecimal().toBigIntegerExact();
            return true;
        } catch (ArithmeticException e) {
            return false;
        }
    }

    private BigInteger integer(final JsonElement element) {
        return element.getAsBigDecimal().toBigIntegerExact();
    }

    void decimal(final String path, final JsonElement element, final BigInteger min, final BigInteger max) {
        if (!isString(element)) {
            throw failAt(path, "10진수 문자열이어야 한다(JSON 수가 아니다)");
        }
        final String text = element.getAsString();
        if (text.length() > MAX_DECIMAL_DIGITS || !DECIMAL.matcher(text).matches()) {
            throw failAt(path, "앞자리 0과 부호 없는 10진수 문자열이어야 한다: '" + text + "'");
        }
        final BigInteger value = new BigInteger(text);
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw failAt(path, min + " 이상 " + max + " 이하여야 한다: " + value);
        }
    }

    void range(final String path, final JsonElement element, final long min, final long max) {
        if (!isInteger(element)) {
            throw failAt(path, "정수여야 한다");
        }
        final BigInteger value = integer(element);
        if (value.compareTo(BigInteger.valueOf(min)) < 0 || value.compareTo(BigInteger.valueOf(max)) > 0) {
            throw failAt(path, min + " 이상 " + max + " 이하여야 한다: " + value);
        }
    }

    void named(final String path, final JsonElement element, final List<String> names, final long reservedMax) {
        if (isString(element)) {
            if (!names.contains(element.getAsString())) {
                throw failAt(path, "알 수 없는 이름: " + element.getAsString());
            }
            return;
        }
        range(path, element, names.size(), reservedMax);
    }

    void hex(final String path, final JsonElement element) {
        final String text = string(path, element);
        int digits = 0;
        for (final char c : text.toCharArray()) {
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                continue;
            }
            if (c >= 'A' && c <= 'F') {
                throw failAt(path, "hex에 대문자가 있다(소문자만 허용): " + c);
            }
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                throw failAt(path, "hex가 아닌 문자: " + c);
            }
            digits++;
        }
        if (digits % 2 != 0) {
            throw failAt(path, "hex 길이가 홀수다: " + digits);
        }
    }

    void extensions(final String path, final JsonElement element) {
        final JsonArray array = array(path, element);
        for (int i = 0; i < array.size(); i++) {
            object(item(path, i), array.get(i), VectorSchema.EXTENSION_ENTRY);
        }
    }

    void uniqueAppTypes(final String path, final JsonElement element) {
        final JsonArray array = array(path, element);
        final Set<BigInteger> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            VectorSchema.APP_TYPE.check(this, item(path, i), array.get(i));
            final BigInteger value = integer(array.get(i));
            if (!seen.add(value)) {
                throw failAt(item(path, i), "중복 값: " + value);
            }
        }
    }

    long longOf(final JsonObject object, final String name) {
        return integer(object.get(name)).longValueExact();
    }

    void flags(final String path, final JsonElement element, final List<String> allowed) {
        final JsonArray array = array(path, element);
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            final String flag = string(item(path, i), array.get(i));
            if (!allowed.contains(flag)) {
                throw failAt(item(path, i), "허용되지 않는 플래그: " + flag + " (허용: " + allowed + ")");
            }
            if (!seen.add(flag)) {
                throw failAt(item(path, i), "플래그 중복: " + flag);
            }
        }
    }
}
