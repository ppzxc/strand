package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;

record Bodies(int request, int response) {
    private static final int HEADER_BYTES = 20;
    static final int MAX_BYTES = LoadSupport.FRAME_SIZE_LIMIT - HEADER_BYTES;

    static Bodies same(final int size) {
        return new Bodies(size, size);
    }

    int largest() {
        return Math.max(request, response);
    }

    void addTo(final JsonObject json) {
        json.addProperty("bodyBytes", largest());
        json.addProperty("requestBytes", request);
        json.addProperty("responseBytes", response);
    }
}
