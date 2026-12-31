package io.github.ppzxc.strand.support.load;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

final class LoadOutput {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private LoadOutput() {}

    static void emitFailed(final Orchestrator.RunFailed failure, final @Nullable String output, final PrintStream out)
            throws IOException {
        final Optional<JsonObject> kept = failure.measured();
        if (kept.isPresent()) {
            final JsonObject measured = kept.get();
            measured.addProperty("status", "FAILED");
            measured.addProperty("failure", failure.getMessage());
            emit(measured, output, out);
        }
    }

    static void emit(final JsonObject result, final @Nullable String output, final PrintStream out) throws IOException {
        final String json = GSON.toJson(result);
        if (output == null) {
            out.println(json);
        } else {
            final Path path = Paths.get(output);
            final Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, json + System.lineSeparator());
        }
    }
}
