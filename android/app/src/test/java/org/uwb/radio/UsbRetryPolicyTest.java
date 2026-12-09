package org.uwb.radio;
import org.junit.Test;
import static org.junit.Assert.*;
public class UsbRetryPolicyTest {
    @Test public void initialDelayAndReset() {
        UsbRetryPolicy p = new UsbRetryPolicy();
        assertTrue(p.allowed(0));
        p.defer(100);
        assertFalse(p.allowed(30099));
        assertTrue(p.allowed(30100));
        p.reset();
        assertTrue(p.allowed(101));
    }
    @Test public void exponentialDelayAndCap() {
        UsbRetryPolicy p = new UsbRetryPolicy();
        p.defer(0);
        p.defer(30000);
        assertFalse(p.allowed(89999));
        assertTrue(p.allowed(90000));
        for (int i=0;i<10;i++) p.defer(100000);
        assertFalse(p.allowed(699999));
        assertTrue(p.allowed(700000));
    }
}
