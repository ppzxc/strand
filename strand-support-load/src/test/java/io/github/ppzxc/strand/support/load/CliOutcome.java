package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

record CliOutcome(int exit, String out, String err) {
    static CliOutcome execute(final String... args) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteArrayOutputStream err = new ByteArrayOutputStream();
        final int exit = LoadCli.execute(
                List.of(args),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new CliOutcome(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    static CliOutcome executeTo(final Path result, final String... args) {
        final List<String> all = new ArrayList<>(List.of(args));
        all.addAll(List.of("--output", result.toString()));
        return execute(all.toArray(String[]::new));
    }

    static JsonObject read(final Path result) throws IOException {
        return JsonParser.parseString(Files.readString(result)).getAsJsonObject();
    }

    static List<JsonObject> objects(final JsonObject json, final String name) {
        return json.getAsJsonArray(name).asList().stream()
                .map(JsonElement::getAsJsonObject)
                .toList();
    }

    static JsonObject firstMeasurement(final JsonObject json) {
        return objects(json, "runs").get(0).getAsJsonObject("measurement");
    }

    static String[] concat(final String[] head, final String... tail) {
        return Stream.of(head, tail).flatMap(Stream::of).toArray(String[]::new);
    }
}
