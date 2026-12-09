package org.uwb.radio;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Minimal standard PCAP writer (LINKTYPE_IEEE802_11 = 105).
 */
final class PcapWriter implements Closeable {
    static final int LINKTYPE_IEEE802_11 = 105;
    private final OutputStream out;
    private int packetCount = 0;

    PcapWriter(OutputStream rawOut) throws IOException {
        this.out = new BufferedOutputStream(rawOut, 8192);
        byte[] hdr = new byte[24];
        putLe32(hdr, 0, 0xa1b2c3d4); // magic
        putLe16(hdr, 4, 2);          // major
        putLe16(hdr, 6, 4);          // minor
        putLe32(hdr, 8, 0);          // thiszone
        putLe32(hdr, 12, 0);         // sigfigs
        putLe32(hdr, 16, 65535);     // snaplen
        putLe32(hdr, 20, LINKTYPE_IEEE802_11);
        out.write(hdr);
        out.flush();
    }

    synchronized void writePacket(long timestampMs, byte[] data, int offset, int length) throws IOException {
        if (length <= 0 || offset < 0 || offset + length > data.length) return;
        int sec = (int) (timestampMs / 1000L);
        int usec = (int) ((timestampMs % 1000L) * 1000L);
        byte[] rec = new byte[16];
        putLe32(rec, 0, sec);
        putLe32(rec, 4, usec);
        putLe32(rec, 8, length);
        putLe32(rec, 12, length);
        out.write(rec);
        out.write(data, offset, length);
        packetCount++;
        if ((packetCount & 15) == 0) out.flush();
    }

    synchronized int getPacketCount() {
        return packetCount;
    }

    @Override
    public synchronized void close() throws IOException {
        out.flush();
        out.close();
    }

    static void putLe16(byte[] b, int i, int v) {
        b[i] = (byte) v;
        b[i + 1] = (byte) (v >>> 8);
    }

    static void putLe32(byte[] b, int i, int v) {
        b[i] = (byte) v;
        b[i + 1] = (byte) (v >>> 8);
        b[i + 2] = (byte) (v >>> 16);
        b[i + 3] = (byte) (v >>> 24);
    }
}
