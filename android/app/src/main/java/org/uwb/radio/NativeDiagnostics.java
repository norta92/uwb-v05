package org.uwb.radio;
import android.system.Os;
import android.system.ErrnoException;
import java.io.FileDescriptor;
final class NativeDiagnostics {
    static String probe(){
        // Linux AF_NETLINK=16, SOCK_RAW=3, NETLINK_GENERIC=16.
        FileDescriptor fd=null;
        try{
            fd=Os.socket(16,3,16);
            return "PASS generic netlink socket creation; nl80211 family and monitor capability not verified";
        }catch(ErrnoException e){return "BLOCKED generic netlink socket errno="+e.errno+" detail="+e.getMessage();}
        catch(Exception e){return "ERROR netlink probe "+e;}
        finally{if(fd!=null)try{Os.close(fd);}catch(ErrnoException ignored){}}
    }
}
