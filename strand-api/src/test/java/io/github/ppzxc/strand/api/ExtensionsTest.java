package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Arrays;
import java.util.Optional;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ExtensionsTest {
    @Test
    void validatesKnownWireExtensionsAndCopiesValues() {
        final byte[] key = {1, 2};
        final Extensions extensions =
                Extensions.builder().idempotencyKey(key).timeoutMillis(0).build();
        key[0] = 8;
        final boolean originalWasCopied =
                Arrays.equals(new byte[] {1, 2}, extensions.get(3).get());
        final byte[] read = extensions.get(3).get();
        read[0] = 7;
        assertThat(new boolean[] {
                    originalWasCopied,
                    Arrays.equals(new byte[] {1, 2}, extensions.get(3).get()),
                    catchThrowable(() -> Extensions.builder().idempotencyKey(new byte[0]))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> Extensions.builder().timeoutMillis(-1)) instanceof IllegalArgumentException,
                    catchThrowable(() -> Extensions.builder().timeoutMillis(0x100000000L))
                            instanceof IllegalArgumentException
                })
                .containsExactly(true, true, true, true, true);
    }

    @Test
    void encodesItemsByAscendingTagAndReadsThemBack() {
        final Extensions extensions = Extensions.builder()
                .put(9, new byte[] {1})
                .timeoutMillis(0x01020304)
                .idempotencyKey(new byte[] {5, 6})
                .build();
        final byte[] wire = extensions.toWire();
        final byte[] expected = {0, 1, 0, 4, 1, 2, 3, 4, 0, 3, 0, 2, 5, 6, 0, 9, 0, 1, 1};
        final Extensions parsed = Extensions.fromWire(wire);
        assertThat(new boolean[] {
                    Arrays.equals(expected, wire),
                    Arrays.equals(new byte[] {1}, parsed.get(9).get()),
                    Arrays.equals(new byte[] {5, 6}, parsed.get(3).get()),
                    Arrays.equals(wire, parsed.toWire())
                })
                .containsExactly(true, true, true, true);
    }

    @Test
    void emptyExtensionsEncodeToNothing() {
        assertThat(new Object[] {
                    Extensions.builder().build().toWire().length,
                    Extensions.fromWire(new byte[0]).get(1)
                })
                .containsExactly(0, Optional.empty());
    }

    @Test
    void rejectsMalformedWireBytes() {
        assertThat(new boolean[] {
                    catchThrowable(() -> Extensions.fromWire(new byte[] {0, 9, 0})) instanceof IllegalArgumentException,
                    catchThrowable(() -> Extensions.fromWire(new byte[] {0, 9, 0, 2, 1}))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> Extensions.fromWire(new byte[] {0, 9, 0, 0, 0, 9, 0, 0}))
                            instanceof IllegalArgumentException,
                    catchThrowable(() -> Extensions.fromWire(new byte[] {0, 1, 0, 1, 1}))
                            instanceof IllegalArgumentException
                })
                .containsExactly(true, true, true, true);
    }

    @Test
    void timeoutMillisReadsTheUnsignedValueThePeerSent() {
        final SoftAssertions softly = new SoftAssertions();

        for (final long millis : new long[] {0, 1500, 0x8000_0000L, 0xFFFF_FFFFL}) {
            final byte[] wire =
                    Extensions.builder().timeoutMillis(millis).build().toWire();
            softly.assertThat(Extensions.fromWire(wire).timeoutMillis()).hasValue(millis);
        }
        softly.assertThat(Extensions.builder().build().timeoutMillis()).isEmpty();
        softly.assertAll();
    }
}
