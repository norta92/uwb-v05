package org.uwb.radio;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Lightweight IEEE 802.11 MAC header & beacon/probe IE parser.
 */
final class Dot11Parser {
    static final class Info {
        final int type;
        final int subtype;
        final String label;
        final String bssid;
        final String ssid;
        final int dsChannel;

        Info(int type, int subtype, String label, String bssid, String ssid, int dsChannel) {
            this.type = type;
            this.subtype = subtype;
            this.label = label;
            this.bssid = bssid;
            this.ssid = ssid;
            this.dsChannel = dsChannel;
        }
    }

    static Info parse(byte[] buf, int off, int len) {
        if (len < 10) return null;
        int fc0 = buf[off] & 0xff;
        int type = (fc0 >>> 2) & 0x3;
        int subtype = (fc0 >>> 4) & 0xf;
        String label = switch (type) {
            case 0 -> switch (subtype) {
                case 0 -> "ASSOC_REQ";
                case 1 -> "ASSOC_RSP";
                case 4 -> "PROBE_REQ";
                case 5 -> "PROBE_RSP";
                case 8 -> "BEACON";
                case 10 -> "DISASSOC";
                case 11 -> "AUTH";
                case 12 -> "DEAUTH";
                default -> "MGMT_" + subtype;
            };
            case 1 -> switch (subtype) {
                case 11 -> "RTS";
                case 12 -> "CTS";
                case 13 -> "ACK";
                default -> "CTRL_" + subtype;
            };
            case 2 -> (subtype & 0x8) != 0 ? "QOS_DATA" : "DATA";
            default -> "TYPE_" + type;
        };

        String bssid = "";
        if (len >= 22) {
            if (type == 0) {
                bssid = mac(buf, off + 16); // Addr3 = BSSID in Mgmt
            } else if (type == 2) {
                int fc1 = buf[off + 1] & 0xff;
                boolean toDs = (fc1 & 0x01) != 0;
                boolean fromDs = (fc1 & 0x02) != 0;
                if (toDs && !fromDs) bssid = mac(buf, off + 4);
                else if (!toDs && fromDs) bssid = mac(buf, off + 10);
                else if (!toDs) bssid = mac(buf, off + 16);
            }
        } else if (len >= 16 && type == 1) {
            bssid = mac(buf, off + 4);
        }

        String ssid = null;
        int dsCh = -1;
        // Beacon (8) or Probe Response (5) fixed params = 12 bytes after 24-byte Mgmt header
        if (type == 0 && (subtype == 8 || subtype == 5) && len > 36) {
            int pos = off + 36;
            int end = off + len;
            while (pos + 2 <= end) {
                int ieId = buf[pos] & 0xff;
                int ieLen = buf[pos + 1] & 0xff;
                pos += 2;
                if (pos + ieLen > end) break;
                if (ieId == 0 && ssid == null) {
                    if (ieLen == 0) {
                        ssid = "<oculto>";
                    } else {
                        String s = new String(buf, pos, ieLen, StandardCharsets.UTF_8).replace("\0", "").trim();
                        ssid = s.isEmpty() ? "<oculto>" : s;
                    }
                } else if (ieId == 3 && ieLen == 1) {
                    dsCh = buf[pos] & 0xff;
                }
                pos += ieLen;
            }
        }
        return new Info(type, subtype, label, bssid, ssid, dsCh);
    }

    static String mac(byte[] b, int o) {
        return String.format(Locale.ROOT, "%02x:%02x:%02x:%02x:%02x:%02x",
                b[o] & 0xff, b[o + 1] & 0xff, b[o + 2] & 0xff,
                b[o + 3] & 0xff, b[o + 4] & 0xff, b[o + 5] & 0xff);
    }
}
