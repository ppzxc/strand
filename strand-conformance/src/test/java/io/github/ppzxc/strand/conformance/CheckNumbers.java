package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.math.BigInteger;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason = "This test-only conformance validator reads nested Gson values as required by the JSON input format.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class CheckNumbers {

    private static final int DECIMAL_LIMIT = 20;
    private static final Pattern DECIMAL_PATTERN = Pattern.compile("0|[1-9][0-9]*");

    private CheckNumbers() {}

    static void format(final Check check, final String path, final JsonElement value, final int knownFormat) {
        if (!isInteger(value)) {
            throw check.failAt(path, "정수여야 한다");
        }
        final BigInteger format = integer(value);
        if (!format.equals(BigInteger.valueOf(knownFormat))) {
            throw check.failAt(path, "지원하지 않는 format이다(아는 것은 " + knownFormat + "): " + format);
        }
    }

    static boolean isInteger(final JsonElement element) {
        return element.isJsonPrimitive()
                && element.getAsJsonPrimitive().isNumber()
                && element.getAsBigDecimal().stripTrailingZeros().scale() <= 0;
    }

    static BigInteger integer(final JsonElement element) {
        return element.getAsBigDecimal().toBigIntegerExact();
    }

    static void decimal(
            final Check check,
            final String path,
            final JsonElement element,
            final BigInteger min,
            final BigInteger max) {
        if (!Check.isString(element)) {
            throw check.failAt(path, "10진수 문자열이어야 한다(JSON 수가 아니다)");
        }
        final String text = element.getAsString();
        if (text.length() > DECIMAL_LIMIT || !DECIMAL_PATTERN.matcher(text).matches()) {
            throw check.failAt(path, "앞자리 0과 부호 없는 10진수 문자열이어야 한다: '" + text + "'");
        }
        final BigInteger value = new BigInteger(text);
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw check.failAt(path, min + " 이상 " + max + " 이하여야 한다: " + value);
        }
    }

    static void range(final Check check, final String path, final JsonElement element, final long min, final long max) {
        if (!isInteger(element)) {
            throw check.failAt(path, "정수여야 한다");
        }
        final BigInteger value = integer(element);
        if (value.compareTo(BigInteger.valueOf(min)) < 0 || value.compareTo(BigInteger.valueOf(max)) > 0) {
            throw check.failAt(path, min + " 이상 " + max + " 이하여야 한다: " + value);
        }
    }

    static void named(
            final Check check,
            final String path,
            final JsonElement element,
            final List<String> names,
            final long reservedMax) {
        if (Check.isString(element)) {
            if (!names.contains(element.getAsString())) {
                throw check.failAt(path, "알 수 없는 이름: " + element.getAsString());
            }
            return;
        }
        range(check, path, element, names.size(), reservedMax);
    }

    static long longOf(final JsonObject object, final String name) {
        return integer(object.get(name)).longValueExact();
    }
}
