package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.DataFormatException;
import org.HdrHistogram.Histogram;

final class Histograms {
    private Histograms() {}

    static String encode(final Histogram histogram) {
        final ByteBuffer buffer = ByteBuffer.allocate(histogram.getNeededByteBufferCapacity());
        final int length = histogram.encodeIntoCompressedByteBuffer(buffer);
        return Base64.getEncoder().encodeToString(Arrays.copyOf(buffer.array(), length));
    }

    static Histogram decode(final String encoded) {
        try {
            return Histogram.decodeFromCompressedByteBuffer(
                    ByteBuffer.wrap(Base64.getDecoder().decode(encoded)), 0);
        } catch (DataFormatException e) {
            throw new IllegalArgumentException("부하 생성기가 보낸 지연 분포를 읽을 수 없다", e);
        }
    }

    static JsonObject percentiles(final Histogram histogram) {
        final JsonObject json = new JsonObject();
        json.addProperty("p50", histogram.getValueAtPercentile(50.0));
        json.addProperty("p99", histogram.getValueAtPercentile(99.0));
        json.addProperty("p999", histogram.getValueAtPercentile(99.9));
        json.addProperty("max", histogram.getMaxValue());
        json.addProperty("mean", histogram.getMean());
        return json;
    }
}
