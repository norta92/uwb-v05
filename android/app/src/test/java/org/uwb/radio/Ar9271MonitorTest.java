package org.uwb.radio;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class Ar9271MonitorTest {
    @Test
    public void channelFrequencyAndSynth() {
        assertEquals(2412, Ar9271.channelToFreq(1));
        assertEquals(2437, Ar9271.channelToFreq(6));
        assertEquals(2472, Ar9271.channelToFreq(13));
        assertEquals(2484, Ar9271.channelToFreq(14));
        int synth = Ar9271.computeSynth2G(0, 2412);
        assertEquals(0x30000000, synth & 0x30000000);
    }

    @Test
    public void parseUsbRxStreamAndDot11Beacon() {
        // Synthetic 802.11 Beacon frame: 24B header + 12B fixed + SSID IE ("TestAP") + DS IE (ch 6)
        byte[] beacon = new byte[24 + 12 + 8 + 3];
        beacon[0] = (byte) 0x80; // Beacon
        // BSSID at offset 16: aa:bb:cc:dd:ee:ff
        beacon[16] = (byte) 0xaa;
        beacon[17] = (byte) 0xbb;
        beacon[18] = (byte) 0xcc;
        beacon[19] = (byte) 0xdd;
        beacon[20] = (byte) 0xee;
        beacon[21] = (byte) 0xff;
        // SSID IE
        beacon[36] = 0;
        beacon[37] = 6;
        System.arraycopy("TestAP".getBytes(), 0, beacon, 38, 6);
        // DS Parameter Set IE
        beacon[44] = 3;
        beacon[45] = 1;
        beacon[46] = 6;

        int htcPayloadLen = Ar9271.HTC_RX_FRAME_HEADER_SIZE + beacon.length;
        int pktLen = 8 + htcPayloadLen;
        byte[] usbBuf = new byte[4 + pktLen + 4];
        // LE pkt_len + tag 0x4e00
        usbBuf[0] = (byte) pktLen;
        usbBuf[1] = (byte) (pktLen >>> 8);
        usbBuf[2] = 0x00;
        usbBuf[3] = 0x4e;
        // HTC frame hdr
        usbBuf[4] = 2; // endpoint
        usbBuf[6] = (byte) (htcPayloadLen >>> 8);
        usbBuf[7] = (byte) htcPayloadLen;
        // ath_htc_rx_status (40B at offset 12)
        usbBuf[12 + 8] = (byte) (beacon.length >>> 8);
        usbBuf[12 + 9] = (byte) beacon.length;
        usbBuf[12 + 10] = 0; // status OK
        usbBuf[12 + 12] = 28; // rssi
        System.arraycopy(beacon, 0, usbBuf, 12 + 40, beacon.length);

        List<Dot11Parser.Info> parsed = new ArrayList<>();
        int count = Ar9271.parseUsbRxStream(usbBuf, 4 + pktLen, (d, off, len, rssi, st) -> {
            assertEquals(28, rssi);
            parsed.add(Dot11Parser.parse(d, off, len));
        });
        assertEquals(1, count);
        assertEquals("BEACON", parsed.get(0).label);
        assertEquals("aa:bb:cc:dd:ee:ff", parsed.get(0).bssid);
        assertEquals("TestAP", parsed.get(0).ssid);
        assertEquals(6, parsed.get(0).dsChannel);
    }

    @Test
    public void pcapWriterFormatsHeaderAndPacket() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (PcapWriter pcap = new PcapWriter(baos)) {
            pcap.writePacket(1000L, new byte[]{1, 2, 3, 4}, 0, 4);
            assertEquals(1, pcap.getPacketCount());
        }
        byte[] out = baos.toByteArray();
        assertEquals(24 + 16 + 4, out.length);
        assertEquals((byte) 0xd4, out[0]);
        assertEquals((byte) 0xa1, out[3]);
    }
}
