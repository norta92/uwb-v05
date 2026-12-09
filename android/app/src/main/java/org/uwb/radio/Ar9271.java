package org.uwb.radio;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbRequest;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AR9271 USB boot, HTC/WMI monitor initialization, channel tuning and Bulk RX stream.
 */
final class Ar9271 {
    static final String HASH = "78f7d592a95b419a02fde7440f30c606fc31a871cf0ce150ced40d4857173eb0";
    static final int ATH_USB_RX_STREAM_MODE_TAG = 0x4e00;
    static final int HTC_RX_FRAME_HEADER_SIZE = 40;

    // AR9271 registers (from Linux ath9k reg.h / ar9002_phy.h)
    private static final int AR_CR = 0x0008;
    private static final int AR_CR_RXE = 0x00000004;
    private static final int AR_RXDP = 0x000C;
    private static final int AR_IER = 0x0024;
    private static final int AR_ISR = 0x0080;
    private static final int AR_IMR = 0x00a0;
    private static final int AR_IMR_RXOK = 0x00000001;
    private static final int AR_IMR_RXDESC = 0x00000002;
    private static final int AR_RTC_PLL_CONTROL = 0x7014;
    private static final int AR_RTC_RESET = 0x7040;
    private static final int AR_RTC_FORCE_WAKE = 0x704c;
    private static final int AR_RX_FILTER = 0x803C;
    private static final int AR_MCAST_FIL0 = 0x8040;
    private static final int AR_MCAST_FIL1 = 0x8044;
    private static final int AR_DIAG_SW = 0x8048;
    private static final int AR_DIAG_RX_DIS = 0x00000020;
    private static final int AR_DIAG_RX_ABORT = 0x02000000;
    private static final int AR_PHY_ACTIVE = 0x981C;
    private static final int AR_PHY_AGC_CONTROL = 0x9860;
    private static final int AR_PHY_SYNTH_CONTROL = 0x9874;
    private static final int AR_PHY_CCK_TX_CTRL = 0xA204;
    private static final int AR_PHY_CCK_TX_CTRL_JAPAN = 0x00000010;

    // UCAST | MCAST | BCAST | CONTROL | BEACON | PROM | PROBEREQ
    private static final int MONITOR_RX_FILTER = 0x000000BF;

    interface Log {
        void line(String message);
    }

    interface FrameConsumer {
        void onFrame(byte[] data, int offset, int length, int rssi, int status);
    }

    static boolean matches(UsbDevice d) {
        return d.getVendorId() == 0x0cf3 && d.getProductId() == 0x9271;
    }

    static int be(byte[] b, int i) {
        return be16(b, i);
    }

    static int be16(byte[] b, int i) {
        return ((b[i] & 255) << 8) | (b[i + 1] & 255);
    }

    static int le16(byte[] b, int i) {
        return (b[i] & 255) | ((b[i + 1] & 255) << 8);
    }

    static boolean ready(byte[] b, int n) {
        return n == 16 && b[0] == 0 && b[1] == 0 && be16(b, 2) == 8 && be16(b, 8) == 1
                && be16(b, 10) > 0 && be16(b, 12) > 0 && (b[14] & 255) > 0;
    }

    static int channelToFreq(int channel) {
        if (channel == 14) return 2484;
        if (channel >= 1 && channel <= 13) return 2407 + channel * 5;
        throw new IllegalArgumentException("Invalid 2.4 GHz channel: " + channel);
    }

    static int computeSynth2G(int prevReg, int freqMhz) {
        int chanSel = (freqMhz * 0x10000) / 15;
        int upper = prevReg & 0xc0000000;
        return upper | (1 << 29) | (1 << 28) | chanSel;
    }

    static void tuneChannel(HtcControl htc, int channel) throws Exception {
        int freq = channelToFreq(channel);
        int synth = htc.regRead(AR_PHY_SYNTH_CONTROL);
        htc.regWrite(AR_PHY_SYNTH_CONTROL, computeSynth2G(synth, freq));
        int txCtrl = htc.regRead(AR_PHY_CCK_TX_CTRL);
        if (freq == 2484) {
            htc.regWrite(AR_PHY_CCK_TX_CTRL, txCtrl | AR_PHY_CCK_TX_CTRL_JAPAN);
        } else {
            htc.regWrite(AR_PHY_CCK_TX_CTRL, txCtrl & ~AR_PHY_CCK_TX_CTRL_JAPAN);
        }
    }

    static void initMonitor(HtcControl htc, int channel, Log log) throws Exception {
        log.line("INIT AR9271 monitor mode ch=" + channel + " (" + channelToFreq(channel) + " MHz)");
        htc.wmiCmd(HtcControl.WMI_FLUSH_RECV_CMDID, new byte[0]);

        // Wake RTC, reset, and configure 2.4 GHz PLL (ref_div=5, pll_div=0x2c -> 0x142c)
        htc.regWrite(AR_RTC_FORCE_WAKE, 0x00000001);
        htc.regWrite(AR_RTC_RESET, 0x00000000);
        Thread.sleep(2);
        htc.regWrite(AR_RTC_RESET, 0x00000001);
        Thread.sleep(2);
        htc.regWrite(AR_RTC_PLL_CONTROL, 0x0000142C);
        Thread.sleep(2);

        log.line("INIT AR9271 loading " + (Ar9271InitVals.PAIRS.length / 2) + " baseband/MAC initvals");
        htc.regWritePairs(Ar9271InitVals.PAIRS);

        tuneChannel(htc, channel);

        // Activate baseband & run initial AGC calibration
        htc.regWrite(AR_PHY_ACTIVE, 0x00000001);
        int agc = htc.regRead(AR_PHY_AGC_CONTROL);
        htc.regWrite(AR_PHY_AGC_CONTROL, agc | 0x00000001);
        Thread.sleep(5);

        // Set HTC_MODE_11NG (1), update target caps, and start target RX
        htc.wmiCmd(HtcControl.WMI_SET_MODE_CMDID, new byte[]{0, 1});
        htc.wmiCmd(HtcControl.WMI_ATH_INIT_CMDID, new byte[0]);
        htc.wmiCmd(HtcControl.WMI_TARGET_IC_UPDATE_CMDID, new byte[]{0, 0, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0, 1, 0});
        htc.wmiCmd(HtcControl.WMI_START_RECV_CMDID, new byte[0]);

        // Enable MAC RX engine + promiscuous/monitor filter + multicast all + RX interrupts
        htc.regRmw(AR_DIAG_SW, 0, AR_DIAG_RX_DIS | AR_DIAG_RX_ABORT);
        htc.regWrite(AR_RX_FILTER, MONITOR_RX_FILTER);
        htc.regWrite(AR_MCAST_FIL0, 0xFFFFFFFF);
        htc.regWrite(AR_MCAST_FIL1, 0xFFFFFFFF);
        htc.regRmw(AR_IMR, AR_IMR_RXOK | AR_IMR_RXDESC, 0);
        htc.regWrite(AR_IER, 0x00000001);
        htc.regRmw(AR_CR, AR_CR_RXE, 0);

        htc.wmiCmd(HtcControl.WMI_ENABLE_INTR_CMDID, new byte[0]);
        log.line(String.format(java.util.Locale.ROOT,
                "INFO AR9271 registers configured; RF reception not verified ch=%d CR=0x%08x RXF=0x%08x PLL=0x%08x SYNTH=0x%08x",
                channel, htc.regRead(AR_CR), htc.regRead(AR_RX_FILTER),
                htc.regRead(AR_RTC_PLL_CONTROL), htc.regRead(AR_PHY_SYNTH_CONTROL)));
    }

    static void switchChannel(HtcControl htc, int channel, Log log) throws Exception {
        htc.wmiCmd(HtcControl.WMI_DISABLE_INTR_CMDID, new byte[0]);
        htc.wmiCmd(HtcControl.WMI_STOP_RECV_CMDID, new byte[0]);
        tuneChannel(htc, channel);
        htc.wmiCmd(HtcControl.WMI_START_RECV_CMDID, new byte[0]);
        htc.regRmw(AR_DIAG_SW, 0, AR_DIAG_RX_DIS | AR_DIAG_RX_ABORT);
        htc.regWrite(AR_RX_FILTER, MONITOR_RX_FILTER);
        htc.regRmw(AR_CR, AR_CR_RXE, 0);
        htc.wmiCmd(HtcControl.WMI_ENABLE_INTR_CMDID, new byte[0]);
        log.line("CH_SWITCH ch=" + channel + " (" + channelToFreq(channel) + " MHz)");
    }

    static int parseUsbRxStream(byte[] buf, int len, FrameConsumer consumer) {
        int idx = 0;
        int parsed = 0;
        while (idx + 4 <= len) {
            int pktLen = le16(buf, idx);
            int pktTag = le16(buf, idx + 2);
            if (pktTag != ATH_USB_RX_STREAM_MODE_TAG || pktLen <= 0 || idx + 4 + pktLen > len) {
                break;
            }
            int htcOff = idx + 4;
            if (pktLen >= 8 + HTC_RX_FRAME_HEADER_SIZE) {
                int flags = buf[htcOff + 1] & 0xff;
                int htcLen = be16(buf, htcOff + 2);
                int trailer = (flags & 2) != 0 ? (buf[htcOff + 4] & 0xff) : 0;
                int rxStatOff = htcOff + 8;
                int availPayload = Math.min(pktLen - 8, htcLen) - trailer;
                if (availPayload >= HTC_RX_FRAME_HEADER_SIZE + 10) {
                    int dataLen = be16(buf, rxStatOff + 8);
                    int status = buf[rxStatOff + 10] & 0xff;
                    int rssi = buf[rxStatOff + 12]; // signed dB
                    int frameOff = rxStatOff + HTC_RX_FRAME_HEADER_SIZE;
                    boolean isPhyErr = (status & 0x02) != 0;
                    if (!isPhyErr && dataLen >= 10 && HTC_RX_FRAME_HEADER_SIZE + dataLen <= availPayload) {
                        consumer.onFrame(buf, frameOff, dataLen, rssi, status);
                        parsed++;
                    }
                }
            }
            int pad = (4 - (pktLen & 3)) & 3;
            idx += 4 + pktLen + pad;
        }
        return parsed;
    }

    static void runMonitor(
            UsbManager manager,
            UsbDevice device,
            byte[] firmware,
            int initialChannel,
            AtomicBoolean running,
            AtomicInteger targetChannel,
            PcapWriter pcap,
            FrameConsumer onFrame,
            Log log
    ) throws Exception {
        if (!matches(device)) throw new IOException("identity: unexpected VID/PID");
        if (firmware.length != 51008 || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(firmware)).equals(HASH)) {
            throw new IOException("firmware: SHA-256 or length mismatch");
        }
        log.line("PASS firmware SHA-256; 51008 bytes");

        UsbInterface iface = null;
        UsbEndpoint epIntIn = null;
        UsbEndpoint epIntOut = null;
        UsbEndpoint epBulkIn = null;

        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface candidate = device.getInterface(i);
            if (candidate.getAlternateSetting() != 0) continue;
            for (int j = 0; j < candidate.getEndpointCount(); j++) {
                UsbEndpoint e = candidate.getEndpoint(j);
                if (e.getAddress() == 0x83 && e.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) epIntIn = e;
                if (e.getAddress() == 0x04 && e.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) epIntOut = e;
                if (e.getAddress() == 0x82 && e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) epBulkIn = e;
            }
            if (epIntIn != null && epIntOut != null) {
                iface = candidate;
                break;
            }
        }
        if (iface == null || epIntIn == null) throw new IOException("USB endpoint 0x83 interrupt IN missing");
        if (epIntOut == null) throw new IOException("USB endpoint 0x04 interrupt OUT missing");
        if (epBulkIn == null) throw new IOException("USB endpoint 0x82 bulk IN missing");

        UsbDeviceConnection connection = manager.openDevice(device);
        if (connection == null) throw new IOException("openDevice: null (permission or detach)");
        try {
            log.line("PASS USB descriptor fd=" + connection.getFileDescriptor());
            if (!connection.claimInterface(iface, false)) {
                throw new IOException("claimInterface: failed; close competing apps");
            }
            try {
                log.line("PASS interface " + iface.getId() + " bulkIn=0x82 maxPacket=" + epBulkIn.getMaxPacketSize());
                for (int off = 0; off < firmware.length; ) {
                    int n = Math.min(4096, firmware.length - off);
                    int r = connection.controlTransfer(0x40, 0x30, (0x501000 + off) >> 8, 0, firmware, off, n, 2000);
                    if (r != n) throw new IOException("firmware_upload offset=" + off + " expected=" + n + " actual=" + r);
                    off += n;
                }
                int r = connection.controlTransfer(0x40, 0x31, 0x9030, 0, null, 0, 2000);
                if (r != 0) throw new IOException("firmware_start returned " + r);
                log.line("PASS firmware upload; waiting HTC READY");

                int credits;
                UsbRequest request = new UsbRequest();
                try {
                    if (!request.initialize(connection, epIntIn)) throw new IOException("HTC request initialize failed");
                    ByteBuffer buffer = ByteBuffer.allocateDirect(512);
                    if (!request.queue(buffer)) throw new IOException("HTC request queue failed");
                    if (connection.requestWait(5000) != request) throw new IOException("HTC request completion mismatch");
                    int count = buffer.position();
                    byte[] bytes = new byte[count];
                    buffer.flip();
                    buffer.get(bytes);
                    if (!ready(bytes, count)) {
                        throw new IOException("HTC READY invalid; bytes=" + count + " hex=" + HexFormat.of().formatHex(bytes));
                    }
                    credits = be16(bytes, 10);
                    log.line("PASS HTC READY credits=" + credits + " credit_size=" + be16(bytes, 12));
                } finally {
                    request.close();
                }

                HtcControl htc = new HtcControl(connection, epIntIn, epIntOut, log);
                htc.negotiateAll(credits);

                int currentCh = initialChannel;
                initMonitor(htc, currentCh, log);

                byte[] rxBuf = new byte[16384];
                boolean loggedRawMismatch = false;
                int emptyPolls = 0;
                long totalFrames = 0;
                while (running.get()) {
                    int desiredCh = targetChannel.get();
                    if (desiredCh != currentCh) {
                        currentCh = desiredCh;
                        switchChannel(htc, currentCh, log);
                    }
                    int n = connection.bulkTransfer(epBulkIn, rxBuf, rxBuf.length, 250);
                    if (n > 0) {
                        emptyPolls = 0;
                        int parsed = parseUsbRxStream(rxBuf, n, (data, offset, length, rssi, status) -> {
                            if (pcap != null) {
                                try {
                                    pcap.writePacket(System.currentTimeMillis(), data, offset, length);
                                } catch (IOException ignored) {
                                }
                            }
                            if (onFrame != null) onFrame.onFrame(data, offset, length, rssi, status);
                        });
                        totalFrames += parsed;
                        if (parsed == 0 && !loggedRawMismatch && n >= 4) {
                            loggedRawMismatch = true;
                            log.line("DEBUG bulk RX n=" + n + " head=" + HexFormat.of().formatHex(rxBuf, 0, Math.min(24, n)));
                        }
                    } else if (totalFrames == 0 && ++emptyPolls == 8) {
                        log.line(String.format(java.util.Locale.ROOT,
                                "DEBUG bulk RX n=%d ch=%d IER=0x%08x IMR=0x%08x ISR=0x%08x RXDP=0x%08x DIAG=0x%08x AGC=0x%08x",
                                n, currentCh,
                                htc.regRead(AR_IER), htc.regRead(AR_IMR), htc.regRead(AR_ISR),
                                htc.regRead(AR_RXDP), htc.regRead(AR_DIAG_SW), htc.regRead(AR_PHY_AGC_CONTROL)));
                        try {
                            byte[] intStats = htc.wmiCmd(HtcControl.WMI_INT_STATS_CMDID, new byte[0]);
                            byte[] rxStats = htc.wmiCmd(HtcControl.WMI_RX_STATS_CMDID, new byte[0]);
                            log.line("DEBUG WMI_INT_STATS=" + HexFormat.of().formatHex(intStats));
                            log.line("DEBUG WMI_RX_STATS=" + HexFormat.of().formatHex(rxStats));
                        } catch (Exception ex) {
                            log.line("DEBUG stats err=" + ex.getMessage());
                        }
                    }
                }

                try {
                    htc.wmiCmd(HtcControl.WMI_DISABLE_INTR_CMDID, new byte[0]);
                    htc.wmiCmd(HtcControl.WMI_STOP_RECV_CMDID, new byte[0]);
                } catch (Exception ignored) {
                }
                log.line("STOP monitor RX loop closed cleanly");
            } finally {
                connection.releaseInterface(iface);
            }
        } finally {
            connection.close();
        }
    }
}
