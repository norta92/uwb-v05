package org.uwb.radio;

import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbRequest;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * HTC control & WMI command session for AR9271 over Android USB Host.
 */
final class HtcControl {
    static final int WMI_CONTROL_SVC = 0x0100;
    static final int WMI_BEACON_SVC = 0x0101;
    static final int WMI_CAB_SVC = 0x0102;
    static final int WMI_UAPSD_SVC = 0x0103;
    static final int WMI_MGMT_SVC = 0x0104;
    static final int WMI_DATA_VO_SVC = 0x0105;
    static final int WMI_DATA_VI_SVC = 0x0106;
    static final int WMI_DATA_BE_SVC = 0x0107;
    static final int WMI_DATA_BK_SVC = 0x0108;

    static final int WMI_GET_FW_VERSION = 0x0003;
    static final int WMI_DISABLE_INTR_CMDID = 0x0004;
    static final int WMI_ENABLE_INTR_CMDID = 0x0005;
    static final int WMI_ATH_INIT_CMDID = 0x0006;
    static final int WMI_START_RECV_CMDID = 0x000C;
    static final int WMI_STOP_RECV_CMDID = 0x000D;
    static final int WMI_FLUSH_RECV_CMDID = 0x000E;
    static final int WMI_SET_MODE_CMDID = 0x000F;
    static final int WMI_VAP_CREATE_CMDID = 0x0013;
    static final int WMI_REG_READ_CMDID = 0x0014;
    static final int WMI_REG_WRITE_CMDID = 0x0015;
    static final int WMI_TARGET_IC_UPDATE_CMDID = 0x0018;
    static final int WMI_INT_STATS_CMDID = 0x001B;
    static final int WMI_RX_STATS_CMDID = 0x001D;

    private final UsbDeviceConnection conn;
    private final UsbEndpoint epIn;
    private final UsbEndpoint epOut;
    private final Ar9271.Log log;
    private int wmiEndpoint = -1;
    private int seq = 1;

    HtcControl(UsbDeviceConnection conn, UsbEndpoint epIn, UsbEndpoint epOut, Ar9271.Log log) {
        this.conn = conn;
        this.epIn = epIn;
        this.epOut = epOut;
        this.log = log;
    }

    int getWmiEndpoint() {
        return wmiEndpoint;
    }

    static byte[] frame(int endpoint, byte[] payload) {
        byte[] b = new byte[8 + payload.length];
        b[0] = (byte) endpoint;
        b[2] = (byte) (payload.length >>> 8);
        b[3] = (byte) payload.length;
        System.arraycopy(payload, 0, b, 8, payload.length);
        return b;
    }

    static byte[] transfer(UsbDeviceConnection c, UsbEndpoint ep, byte[] tx) throws Exception {
        UsbRequest req = new UsbRequest();
        try {
            if (!req.initialize(c, ep)) throw new IOException("request initialize endpoint=" + ep.getAddress());
            ByteBuffer b = ByteBuffer.allocateDirect(tx == null ? 512 : tx.length);
            if (tx != null) {
                b.put(tx);
                b.flip();
            }
            if (!req.queue(b)) throw new IOException("request queue endpoint=" + ep.getAddress());
            if (c.requestWait(3000) != req) throw new IOException("unexpected USB completion");
            int n = b.position();
            if (tx != null) {
                if (n != tx.length) throw new IOException("short control write " + n + "/" + tx.length);
                return new byte[0];
            }
            byte[] result = new byte[n];
            b.flip();
            b.get(result);
            return result;
        } finally {
            req.close();
        }
    }

    void send(int eid, byte[] p, boolean verbose) throws Exception {
        byte[] f = frame(eid, p);
        if (verbose) log.line("HTC TX " + HexFormat.of().formatHex(f));
        transfer(conn, epOut, f);
    }

    byte[] receive(int eid, int id, boolean verbose) throws Exception {
        for (int i = 0; i < 8; i++) {
            byte[] f = transfer(conn, epIn, null);
            if (verbose) log.line("HTC RX " + HexFormat.of().formatHex(f));
            if (f.length < 10) continue;
            int len = Ar9271.be16(f, 2);
            if (len < 2 || len > f.length - 8) throw new IOException("invalid HTC length " + len);
            int trailer = (f[1] & 2) != 0 ? f[4] & 255 : 0;
            if (trailer > len - 2) throw new IOException("invalid HTC trailer");
            if ((f[0] & 255) == eid && Ar9271.be16(f, 8) == id) {
                return Arrays.copyOfRange(f, 8, 8 + len - trailer);
            }
        }
        throw new IOException("HTC expected response missing endpoint=" + eid + " id=" + id);
    }

    int connectService(int serviceId, int dlPipe, int ulPipe) throws Exception {
        byte[] req = new byte[]{
                0, 2,
                (byte) (serviceId >>> 8), (byte) serviceId,
                0, 0,
                (byte) dlPipe, (byte) ulPipe,
                0, 0
        };
        send(0, req, serviceId == WMI_CONTROL_SVC);
        byte[] rsp = receive(0, 3, serviceId == WMI_CONTROL_SVC);
        if (rsp.length < 10 || Ar9271.be16(rsp, 2) != serviceId) {
            throw new IOException("invalid service response svc=0x" + Integer.toHexString(serviceId));
        }
        if (rsp[4] != 0) {
            throw new IOException("service rejected svc=0x" + Integer.toHexString(serviceId) + " status=" + (rsp[4] & 255));
        }
        int ep = rsp[5] & 255;
        int max = Ar9271.be16(rsp, 6);
        if (ep == 0 || ep >= 22 || max < 8) {
            throw new IOException("invalid endpoint or max length svc=0x" + Integer.toHexString(serviceId));
        }
        return ep;
    }

    void negotiateAll(int credits) throws Exception {
        log.line("TRY HTC CONNECT_SERVICE WMI_CONTROL");
        wmiEndpoint = connectService(WMI_CONTROL_SVC, 3, 4);
        log.line("PASS HTC WMI_CONTROL endpoint=" + wmiEndpoint);

        int[] wlanServices = {
                WMI_BEACON_SVC, WMI_CAB_SVC, WMI_UAPSD_SVC, WMI_MGMT_SVC,
                WMI_DATA_VO_SVC, WMI_DATA_VI_SVC, WMI_DATA_BE_SVC, WMI_DATA_BK_SVC
        };
        for (int svc : wlanServices) {
            connectService(svc, 2, 1);
        }
        log.line("PASS HTC WLAN services connected (beacon/mgmt/data)");

        if (credits < 1 || credits > 255) throw new IOException("invalid credit count");
        send(0, new byte[]{0, 5, 1, (byte) credits}, true);
        send(0, new byte[]{0, 4}, true);

        log.line("TRY WMI GET_FW_VERSION");
        byte[] version = wmiCmd(WMI_GET_FW_VERSION, new byte[0], true);
        if (version.length < 8 || Ar9271.be16(version, 2) != 1) {
            throw new IOException("invalid WMI version response");
        }
        log.line("PASS WMI firmware version " + Ar9271.be16(version, 4) + "." + Ar9271.be16(version, 6));
    }

    byte[] wmiCmd(int cmdId, byte[] payload, boolean verbose) throws Exception {
        if (wmiEndpoint <= 0) throw new IllegalStateException("WMI endpoint not connected");
        int s = seq++;
        byte[] p = new byte[4 + payload.length];
        p[0] = (byte) (cmdId >>> 8);
        p[1] = (byte) cmdId;
        p[2] = (byte) (s >>> 8);
        p[3] = (byte) s;
        if (payload.length > 0) System.arraycopy(payload, 0, p, 4, payload.length);
        send(wmiEndpoint, p, verbose);
        return receive(wmiEndpoint, cmdId, verbose);
    }

    byte[] wmiCmd(int cmdId, byte[] payload) throws Exception {
        return wmiCmd(cmdId, payload, false);
    }

    int regRead(int addr) throws Exception {
        byte[] p = new byte[4];
        putBe32(p, 0, addr);
        byte[] rsp = wmiCmd(WMI_REG_READ_CMDID, p);
        if (rsp.length < 8) throw new IOException("short regRead response len=" + rsp.length);
        return be32(rsp, 4);
    }

    void regWrite(int addr, int val) throws Exception {
        byte[] p = new byte[8];
        putBe32(p, 0, addr);
        putBe32(p, 4, val);
        wmiCmd(WMI_REG_WRITE_CMDID, p);
    }

    void regWritePairs(int[] pairs) throws Exception {
        final int maxPerBatch = 32;
        int totalPairs = pairs.length / 2;
        for (int off = 0; off < totalPairs; off += maxPerBatch) {
            int count = Math.min(maxPerBatch, totalPairs - off);
            byte[] p = new byte[count * 8];
            for (int i = 0; i < count; i++) {
                int idx = (off + i) * 2;
                putBe32(p, i * 8, pairs[idx]);
                putBe32(p, i * 8 + 4, pairs[idx + 1]);
            }
            wmiCmd(WMI_REG_WRITE_CMDID, p);
        }
    }

    void regRmw(int addr, int setMask, int clearMask) throws Exception {
        int v = regRead(addr);
        v = (v & ~clearMask) | setMask;
        regWrite(addr, v);
    }

    static int be32(byte[] b, int i) {
        return ((b[i] & 255) << 24)
                | ((b[i + 1] & 255) << 16)
                | ((b[i + 2] & 255) << 8)
                | (b[i + 3] & 255);
    }

    static void putBe32(byte[] b, int i, int v) {
        b[i] = (byte) (v >>> 24);
        b[i + 1] = (byte) (v >>> 16);
        b[i + 2] = (byte) (v >>> 8);
        b[i + 3] = (byte) v;
    }
}
