package io.github.ppzxc.strand.test.conformance;

import org.jspecify.annotations.NullMarked;

@NullMarked
final class Java8Strings {

    private Java8Strings() {}

    static boolean isEmptyAfterTrim(final String value) {
        int index = 0;
        while (index < value.length() && value.charAt(index) <= ' ') {
            index++;
        }
        return index == value.length();
    }
}
