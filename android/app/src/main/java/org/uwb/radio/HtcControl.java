package org.uwb.radio;
import android.hardware.usb.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HexFormat;

/** Bounded firmware-control interoperability test. No RF configuration. */
final class HtcControl {
    static byte[] frame(int endpoint, byte[] payload){
        byte[] b=new byte[8+payload.length];
        b[0]=(byte)endpoint;b[2]=(byte)(payload.length>>>8);b[3]=(byte)payload.length;
        System.arraycopy(payload,0,b,8,payload.length);return b;
    }
    static byte[] transfer(UsbDeviceConnection c, UsbEndpoint ep, byte[] tx) throws Exception {
        UsbRequest req=new UsbRequest();
        try{
            if(!req.initialize(c,ep))throw new IOException("request initialize endpoint="+ep.getAddress());
            ByteBuffer b=ByteBuffer.allocateDirect(tx==null?512:tx.length);
            if(tx!=null){b.put(tx);b.flip();}
            if(!req.queue(b))throw new IOException("request queue endpoint="+ep.getAddress());
            if(c.requestWait(3000)!=req)throw new IOException("unexpected USB completion");
            int n=b.position();
            if(tx!=null){if(n!=tx.length)throw new IOException("short control write "+n+"/"+tx.length);return new byte[0];}
            byte[] result=new byte[n];b.flip();b.get(result);return result;
        }finally{req.close();}
    }
    static void send(UsbDeviceConnection c,UsbEndpoint out,int eid,byte[] p,Ar9271.Log log) throws Exception {
        byte[] f=frame(eid,p);log.line("HTC TX "+HexFormat.of().formatHex(f));transfer(c,out,f);
    }
    static byte[] receive(UsbDeviceConnection c,UsbEndpoint in,int eid,int id,Ar9271.Log log) throws Exception {
        for(int i=0;i<4;i++){
            byte[] f=transfer(c,in,null);log.line("HTC RX "+HexFormat.of().formatHex(f));
            if(f.length<10)continue;
            int len=Ar9271.be(f,2);
            if(len<2||len>f.length-8)throw new IOException("invalid HTC length "+len);
            int trailer=(f[1]&2)!=0?f[4]&255:0;
            if(trailer>len-2)throw new IOException("invalid HTC trailer");
            if((f[0]&255)==eid&&Ar9271.be(f,8)==id)return Arrays.copyOfRange(f,8,8+len-trailer);
        }
        throw new IOException("HTC expected response missing endpoint="+eid+" id="+id);
    }
    static void negotiate(UsbDeviceConnection c,UsbEndpoint in,UsbEndpoint out,int credits,Ar9271.Log log) throws Exception {
        log.line("TRY HTC CONNECT_SERVICE WMI_CONTROL");
        send(c,out,0,new byte[]{0,2,1,0,0,0,3,4,0,0},log);
        byte[] rsp=receive(c,in,0,3,log);
        if(rsp.length<10||Ar9271.be(rsp,2)!=0x100)throw new IOException("invalid WMI service response");
        if(rsp[4]!=0)throw new IOException("WMI service rejected status="+(rsp[4]&255));
        int endpoint=rsp[5]&255, max=Ar9271.be(rsp,6);
        if(endpoint==0||endpoint>=22||max<8)throw new IOException("invalid WMI endpoint or max length");
        log.line("PASS HTC WMI_CONTROL endpoint="+endpoint+" max="+max);
        if(credits<1||credits>255)throw new IOException("invalid credit count");
        send(c,out,0,new byte[]{0,5,1,(byte)credits},log);
        send(c,out,0,new byte[]{0,4},log);
        log.line("PASS HTC setup messages transferred; firmware acceptance not yet established");
        log.line("TRY WMI GET_FW_VERSION");
        send(c,out,endpoint,new byte[]{0,3,0,1},log);
        byte[] version=receive(c,in,endpoint,3,log);
        if(version.length<8||Ar9271.be(version,2)!=1)throw new IOException("invalid WMI version response");
        log.line("PASS WMI firmware version "+Ar9271.be(version,4)+"."+Ar9271.be(version,6));
    }
}
