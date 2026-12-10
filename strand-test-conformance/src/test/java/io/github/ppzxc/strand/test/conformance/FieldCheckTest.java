package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.math.BigInteger;
import java.util.Arrays;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class FieldCheckTest {

    private static final Check CHECK = Check.forFile("f.json");

    @Test
    void rangeRejectsOutsideBoundsAtThePath() {
        final FieldCheck check = FieldCheck.range(1, 5);
        assertSoftly(softly -> {
            softly.assertThatCode(() -> check.check(CHECK, "a.b", JsonParser.parseString("5")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(() -> check.check(CHECK, "a.b", JsonParser.parseString("6")))
                    .hasMessage("f.json: a.b: 1 이상 5 이하여야 한다: 6");
        });
    }

    @Test
    void decimalTakesStringsOnly() {
        final FieldCheck check = FieldCheck.decimal(BigInteger.ZERO, BigInteger.ZERO);
        assertSoftly(softly -> {
            softly.assertThatCode(() -> check.check(CHECK, "id", JsonParser.parseString("\"0\"")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(() -> check.check(CHECK, "id", JsonParser.parseString("0")))
                    .isInstanceOf(InvalidVectorException.class);
        });
    }

    @Test
    void namedAcceptsListedNamesAndReservedIntegersAfterThem() {
        final FieldCheck check = FieldCheck.named(Arrays.asList("A", "B"), 5);
        assertSoftly(softly -> {
            softly.assertThatCode(() -> check.check(CHECK, "s", JsonParser.parseString("\"B\"")))
                    .doesNotThrowAnyException();
            softly.assertThatCode(() -> check.check(CHECK, "s", JsonParser.parseString("5")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(() -> check.check(CHECK, "s", JsonParser.parseString("1")))
                    .hasMessage("f.json: s: 2 이상 5 이하여야 한다: 1");
            softly.assertThatThrownBy(() -> check.check(CHECK, "s", JsonParser.parseString("\"C\"")))
                    .hasMessage("f.json: s: 알 수 없는 이름: C");
        });
    }

    @Test
    void oneOfAndFlagsRejectValuesOutsideTheAllowedList() {
        assertSoftly(softly -> {
            softly.assertThatCode(() ->
                            FieldCheck.oneOf(Arrays.asList("x")).check(CHECK, "o", JsonParser.parseString("\"x\"")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(() ->
                            FieldCheck.oneOf(Arrays.asList("x")).check(CHECK, "o", JsonParser.parseString("\"y\"")))
                    .isInstanceOf(InvalidVectorException.class);
            softly.assertThatCode(() -> FieldCheck.flags(Arrays.asList("ACK"))
                            .check(CHECK, "f", JsonParser.parseString("[\"ACK\"]")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(() -> FieldCheck.flags(Arrays.asList("ACK"))
                            .check(CHECK, "f", JsonParser.parseString("[\"NAK\"]")))
                    .isInstanceOf(InvalidVectorException.class);
        });
    }

    @Test
    void deferredNeverInspectsTheValue() {
        assertThatCode(() -> FieldCheck.DEFERRED.check(CHECK, "x", JsonParser.parseString("[]")))
                .doesNotThrowAnyException();
    }

    @Test
    void shapeRunsTheCheckItHoldsForEachDeclaredField() {
        final Shape shape =
                Shape.EMPTY.require("n", FieldCheck.range(1, 5)).allow("o", FieldCheck.oneOf(Arrays.asList("x")));
        final JsonObject validObject =
                JsonParser.parseString("{\"n\":2,\"o\":\"x\"}").getAsJsonObject();
        assertSoftly(softly -> {
            softly.assertThat(CheckObjects.object(CHECK, "p", validObject, shape))
                    .isSameAs(validObject);
            softly.assertThatThrownBy(() -> CheckObjects.object(CHECK, "p", JsonParser.parseString("{\"n\":9}"), shape))
                    .hasMessage("f.json: p.n: 1 이상 5 이하여야 한다: 9");
            softly.assertThatThrownBy(() -> shape.checkOf("missing")).isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void nestedObjectCheckReportsTheNestedPath() {
        final Shape inner = Shape.EMPTY.require("k", FieldCheck.range(0, 1));
        final Shape outer = Shape.EMPTY.require("in", FieldCheck.object(inner));
        assertThatThrownBy(() -> CheckObjects.object(CHECK, "p", JsonParser.parseString("{\"in\":{\"k\":2}}"), outer))
                .hasMessage("f.json: p.in.k: 0 이상 1 이하여야 한다: 2");
    }
}
