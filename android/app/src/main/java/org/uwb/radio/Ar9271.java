package org.uwb.radio;

import android.hardware.usb.*;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Port of the existing volatile USB boot protocol to the Android USB Host API. */
final class Ar9271 {
    static final String HASH = "78f7d592a95b419a02fde7440f30c606fc31a871cf0ce150ced40d4857173eb0";
    interface Log { void line(String message); }
    static boolean matches(UsbDevice d) { return d.getVendorId()==0x0cf3 && d.getProductId()==0x9271; }
    static int be(byte[] b, int i) { return ((b[i]&255)<<8)|(b[i+1]&255); }
    static boolean ready(byte[] b,int n) {
        return n==16 && b[0]==0 && b[1]==0 && be(b,2)==8 && be(b,8)==1 && be(b,10)>0 && be(b,12)>0 && (b[14]&255)>0;
    }
    static void boot(UsbManager manager, UsbDevice device, byte[] firmware, Log log) throws Exception {
        if (!matches(device)) throw new IOException("identity: unexpected VID/PID");
        if (firmware.length!=51008 || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(firmware)).equals(HASH))
            throw new IOException("firmware: SHA-256 or length mismatch");
        log.line("PASS firmware SHA-256; 51008 bytes");
        UsbInterface iface=null; UsbEndpoint ep=null; UsbEndpoint out=null;
        for(int i=0;i<device.getInterfaceCount();i++){
            UsbInterface candidate=device.getInterface(i);
            if(candidate.getAlternateSetting()!=0) continue;
            for(int j=0;j<candidate.getEndpointCount();j++){
                UsbEndpoint endpoint=candidate.getEndpoint(j);
                if(endpoint.getAddress()==0x83 && endpoint.getType()==UsbConstants.USB_ENDPOINT_XFER_INT){iface=candidate;ep=endpoint;break;}
            }
            if(ep!=null)break;
        }
        if(iface==null)throw new IOException("USB endpoint 0x83 interrupt IN missing");
        for(int j=0;j<iface.getEndpointCount();j++){UsbEndpoint e=iface.getEndpoint(j);if(e.getAddress()==0x04&&e.getType()==UsbConstants.USB_ENDPOINT_XFER_INT)out=e;}
        if(out==null)throw new IOException("USB endpoint 0x04 interrupt OUT missing");
        UsbDeviceConnection connection=manager.openDevice(device);
        if(connection==null)throw new IOException("openDevice: null (permission or detach)");
        try{
            log.line("PASS USB descriptor fd="+connection.getFileDescriptor());
            if(!connection.claimInterface(iface,false))throw new IOException("claimInterface: failed; close competing apps");
            try{
                log.line("PASS interface "+iface.getId()+" control IN="+ep.getAddress()+" maxPacket="+ep.getMaxPacketSize());
                for(int off=0;off<firmware.length;){
                    int n=Math.min(4096,firmware.length-off);
                    int r=connection.controlTransfer(0x40,0x30,(0x501000+off)>>8,0,firmware,off,n,2000);
                    if(r!=n)throw new IOException("firmware_upload offset="+off+" expected="+n+" actual="+r);
                    off+=n;
                    log.line("FIRMWARE progress "+off+"/"+firmware.length);
                }
                int r=connection.controlTransfer(0x40,0x31,0x9030,0,null,0,2000);
                if(r!=0)throw new IOException("firmware_start returned "+r);
                log.line("PASS firmware upload; waiting HTC READY");
                // Interrupt endpoints use UsbRequest rather than bulkTransfer.
                UsbRequest request=new UsbRequest();
                try{
                    if(!request.initialize(connection,ep))throw new IOException("HTC request initialize failed");
                    java.nio.ByteBuffer buffer=java.nio.ByteBuffer.allocateDirect(512);
                    if(!request.queue(buffer))throw new IOException("HTC request queue failed");
                    if(connection.requestWait(5000)!=request)throw new IOException("HTC request completion mismatch");
                    int count=buffer.position(); byte[] bytes=new byte[count]; buffer.flip();buffer.get(bytes);
                    if(!ready(bytes,count))throw new IOException("HTC READY invalid; bytes="+count+" hex="+HexFormat.of().formatHex(bytes));
                    log.line("PASS HTC READY credits="+be(bytes,10)+" credit_size="+be(bytes,12));
                    int credits=be(bytes,10);
                    HtcControl.negotiate(connection,ep,out,credits,log);
                }finally{request.close();}
            }finally{connection.releaseInterface(iface);}
        }finally{connection.close();}
        log.line("NOT_IMPLEMENTED RF initialization, monitor activation and RX; USB session closed after protocol test");
    }
}
