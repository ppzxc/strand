package io.github.ppzxc.strand.netty;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

final class WsPeerFrames {
    private final List<RawWebSocket.Frame> controlFrames = new CopyOnWriteArrayList<>();
    private final List<RawWebSocket.Frame> receivedTexts = new CopyOnWriteArrayList<>();
    private final List<byte[]> binaryPayloads = new CopyOnWriteArrayList<>();
    private final List<String> arrivalLog = new CopyOnWriteArrayList<>();

    void record(final RawWebSocket.Frame frame) {
        arrivalLog.add(describe(frame));
        switch (frame.opcode) {
            case RawWebSocket.BINARY:
                binaryPayloads.add(frame.payload);
                break;
            case RawWebSocket.TEXT:
                receivedTexts.add(frame);
                break;
            default:
                controlFrames.add(frame);
                break;
        }
    }

    static String describe(final RawWebSocket.Frame frame) {
        final String description;
        switch (frame.opcode) {
            case RawWebSocket.BINARY:
                description = "BINARY";
                break;
            case RawWebSocket.TEXT:
                description = "TEXT";
                break;
            case RawWebSocket.CLOSE:
                description = "CLOSE:" + frame.closeStatus();
                break;
            case RawWebSocket.PING:
                description = "PING";
                break;
            case RawWebSocket.PONG:
                description = "PONG";
                break;
            default:
                description = "OPCODE:" + frame.opcode;
                break;
        }
        return description;
    }

    List<String> arrivals() {
        return new ArrayList<>(arrivalLog);
    }

    List<byte[]> binaryMessages() {
        return new ArrayList<>(binaryPayloads);
    }

    List<RawWebSocket.Frame> textFrames() {
        return new ArrayList<>(receivedTexts);
    }

    List<RawWebSocket.Frame> closes() {
        final List<RawWebSocket.Frame> closes = new ArrayList<>();
        for (final RawWebSocket.Frame frame : controlFrames) {
            if (frame.opcode == RawWebSocket.CLOSE) {
                closes.add(frame);
            }
        }
        return closes;
    }

    List<RawWebSocket.Frame> pongs() {
        final List<RawWebSocket.Frame> pongs = new ArrayList<>();
        for (final RawWebSocket.Frame frame : controlFrames) {
            if (frame.opcode == RawWebSocket.PONG) {
                pongs.add(frame);
            }
        }
        return pongs;
    }
}
