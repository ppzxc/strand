package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;

final class VerdictAssert {
    private VerdictAssert() {}

    static void agrees(final JsonObject json, final int exit) {
        final boolean inconclusive = !json.getAsJsonArray("inconclusiveReasons").isEmpty();
        final boolean violated = !json.getAsJsonArray("violations").isEmpty();
        assertThat(json.get("verdict").getAsString())
                .as(json.get("violations") + " " + json.get("inconclusiveReasons"))
                .isEqualTo(inconclusive ? "INCONCLUSIVE" : violated ? "VIOLATED" : "PASS");
        assertThat(exit).isEqualTo(inconclusive || violated ? 1 : 0);
        assertThat(json.get("status").getAsString()).isEqualTo("OK");
    }
}
