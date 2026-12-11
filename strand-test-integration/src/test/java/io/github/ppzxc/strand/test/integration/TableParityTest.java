package io.github.ppzxc.strand.test.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TableParityTest {

    @Test
    void statusTablesHaveTheSameCodeSetAndValues() {
        assertThat(statusConstants(io.github.ppzxc.strand.core.internal.Status.class))
                .as("core와 api의 Status 코드 이름과 값")
                .isEqualTo(statusConstants(io.github.ppzxc.strand.api.Status.class));
    }

    @Test
    void coreStatusTableEndsAtSixteenLikeTheApi() {
        assertSoftly(softly -> {
            softly.assertThat(io.github.ppzxc.strand.core.internal.Status.UNAUTHENTICATED)
                    .isEqualTo(io.github.ppzxc.strand.api.Status.UNAUTHENTICATED)
                    .isEqualTo(16);
            softly.assertThat(io.github.ppzxc.strand.core.internal.Status.OK)
                    .isEqualTo(io.github.ppzxc.strand.api.Status.OK);
        });
    }

    @Test
    void certaintyTablesHaveTheSameNamesInTheSameOrder() {
        assertThat(names(io.github.ppzxc.strand.core.internal.Certainty.values()))
                .containsExactly(names(io.github.ppzxc.strand.api.Certainty.values()));
    }

    private static Map<String, Integer> statusConstants(final Class<?> table) {
        final SortedMap<String, Integer> constants = new TreeMap<>();
        for (final Field field : table.getDeclaredFields()) {
            if (isPublicIntConstant(field)) {
                try {
                    constants.put(field.getName(), field.getInt(null));
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        return constants;
    }

    private static boolean isPublicIntConstant(final Field field) {
        final int modifiers = field.getModifiers();
        return Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers) && field.getType() == int.class;
    }

    private static String[] names(final Enum<?>... values) {
        return Arrays.stream(values).map(Enum::name).toArray(String[]::new);
    }
}
