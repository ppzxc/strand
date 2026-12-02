package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This test-only conformance validator reads nested Gson values as required by the JSON input format.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class Check {

    static final String ROOT = "";

    private static final int DECIMAL_LIMIT = 20;

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern PING_PAYLOAD = Pattern.compile("[0-9a-f]{16}");

    static final Pattern REQUIREMENT_ID = Pattern.compile("req-[a-z0-9]+(-[a-z0-9]+)*");
    private static final Pattern DECIMAL_PATTERN = Pattern.compile("0|[1-9][0-9]*");

    private static final Pattern MECHANISM_PATTERN = Pattern.compile("[A-Z0-9_-]{1,20}");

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

    static Check forVector(final String fileName, final int index, final String vectorId) {
        return new Check(fileName, locationOf(index, vectorId));
    }

    private static String locationOf(final int index, final String vectorId) {
        return vectorId.isEmpty() ? "[" + index + "]" : "[" + index + "](id=" + vectorId + ")";
    }

    private static String idOrEmpty(final JsonElement element) {
        String identifier = "";
        if (element.isJsonObject() && isString(element.getAsJsonObject().get("id"))) {
            identifier = element.getAsJsonObject().get("id").getAsString();
        }
        return identifier;
    }

    InvalidVectorException fail(final String message) {
        return new InvalidVectorException(fileName + ": " + (location.isEmpty() ? "" : location + " ") + message);
    }

    InvalidVectorException fail(final String message, final Throwable cause) {
        return new InvalidVectorException(
                fileName + ": " + (location.isEmpty() ? "" : location + " ") + message, cause);
    }

    InvalidVectorException failAt(final String path, final String message) {
        return Objects.equals(path, ROOT) ? fail(message) : fail(path + ": " + message);
    }

    static String child(final String path, final String name) {
        return Objects.equals(path, ROOT) ? name : path + "." + name;
    }

    static String item(final String path, final int index) {
        return path + "[" + index + "]";
    }

    JsonObject object(final String path, final JsonElement element, final Shape shape) {
        if (!element.isJsonObject()) {
            throw failAt(path, "객체여야 한다");
        }
        final JsonObject object = element.getAsJsonObject();
        checkShape(path, object, shape);
        for (final String name : object.keySet()) {
            shape.checkOf(name).check(this, child(path, name), object.get(name));
        }
        return object;
    }

    private void checkShape(final String path, final JsonObject object, final Shape shape) {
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

    static boolean isString(final @Nullable JsonElement value) {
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

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "The validator name matches the protocol JSON field it checks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void id(final String path, final JsonElement element) {
        final String identifier = string(path, element);
        if (!ID_PATTERN.matcher(identifier).matches()) {
            throw failAt(path, "kebab-case([a-z0-9]+(-[a-z0-9]+)*)가 아니다: '" + identifier + "'");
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
            final String requirementId = string(item(path, i), array.get(i));
            if (!REQUIREMENT_ID.matcher(requirementId).matches()) {
                throw failAt(item(path, i), "요구사항 식별자가 아니다(req-로 시작하는 소문자 kebab-case): '" + requirementId + "'");
            }
            if (!seen.add(requirementId)) {
                throw failAt(item(path, i), "요구사항 식별자가 두 번 나온다: '" + requirementId + "'");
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
        if (!MECHANISM_PATTERN.matcher(mechanism).matches()) {
            throw failAt(path, "대문자·숫자·하이픈·밑줄로 이뤄진 1~20자여야 한다: '" + mechanism + "'");
        }
    }

    void pingPayload(final String path, final JsonElement element) {
        final String payload = string(path, element);
        if (!PING_PAYLOAD.matcher(payload).matches()) {
            throw failAt(path, "공백 없는 소문자 16자리 hex여야 한다: '" + payload + "'");
        }
    }

    private static boolean isInteger(final JsonElement element) {
        return element.isJsonPrimitive()
                && element.getAsJsonPrimitive().isNumber()
                && element.getAsBigDecimal().stripTrailingZeros().scale() <= 0;
    }

    private static BigInteger integer(final JsonElement element) {
        return element.getAsBigDecimal().toBigIntegerExact();
    }

    void decimal(final String path, final JsonElement element, final BigInteger min, final BigInteger max) {
        if (!isString(element)) {
            throw failAt(path, "10진수 문자열이어야 한다(JSON 수가 아니다)");
        }
        final String text = element.getAsString();
        if (text.length() > DECIMAL_LIMIT || !DECIMAL_PATTERN.matcher(text).matches()) {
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
        for (int i = 0; i < text.length(); i++) {
            final char character = text.charAt(i);
            if (character == ' ' || character == '\t' || character == '\n' || character == '\r') {
                continue;
            }
            checkHexDigit(path, character);
            digits++;
        }
        if (digits % 2 != 0) {
            throw failAt(path, "hex 길이가 홀수다: " + digits);
        }
    }

    private void checkHexDigit(final String path, final char character) {
        if (character >= 'A' && character <= 'F') {
            throw failAt(path, "hex에 대문자가 있다(소문자만 허용): " + character);
        }
        if (!((character >= '0' && character <= '9') || (character >= 'a' && character <= 'f'))) {
            throw failAt(path, "hex가 아닌 문자: " + character);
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
