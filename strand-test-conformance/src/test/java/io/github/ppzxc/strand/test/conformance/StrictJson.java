package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class StrictJson {

    private StrictJson() {}

    static JsonElement read(final String fileName, final String json) {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            final JsonElement root = readValue(fileName, reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw fail(fileName, "JSON 문법 오류: 최상위 값 뒤에 내용이 더 있다");
            }
            return root;
        } catch (IOException | JsonParseException | IllegalStateException | NumberFormatException e) {
            throw fail(fileName, "JSON 문법 오류: " + e.getMessage(), e);
        }
    }

    private static JsonElement readValue(final String fileName, final JsonReader reader) throws IOException {
        final JsonElement value;
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                value = readObject(fileName, reader);
                break;
            case BEGIN_ARRAY:
                value = readArray(fileName, reader);
                break;
            case STRING:
                value = new JsonPrimitive(reader.nextString());
                break;
            case NUMBER:
                value = new JsonPrimitive(new BigDecimal(reader.nextString()));
                break;
            case BOOLEAN:
                value = new JsonPrimitive(reader.nextBoolean());
                break;
            case NULL:
                reader.nextNull();
                value = JsonNull.INSTANCE;
                break;
            default:
                throw new IllegalStateException("예상하지 못한 토큰: " + reader.peek());
        }
        return value;
    }

    private static JsonObject readObject(final String fileName, final JsonReader reader) throws IOException {
        final JsonObject object = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            final String name = reader.nextName();
            if (object.has(name)) {
                throw fail(fileName, "JSON 중복 키: " + name);
            }
            object.add(name, readValue(fileName, reader));
        }
        reader.endObject();
        return object;
    }

    private static JsonArray readArray(final String fileName, final JsonReader reader) throws IOException {
        final JsonArray array = new JsonArray();
        reader.beginArray();
        while (reader.hasNext()) {
            array.add(readValue(fileName, reader));
        }
        reader.endArray();
        return array;
    }

    private static InvalidVectorException fail(final String fileName, final String message) {
        return Check.forFile(fileName).fail(message);
    }

    private static InvalidVectorException fail(final String fileName, final String message, final Throwable cause) {
        return Check.forFile(fileName).fail(message, cause);
    }
}
