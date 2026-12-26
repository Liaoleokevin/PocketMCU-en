package com.pocketmcu.flash;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import com.pocketmcu.compiler.IntelHex;

import org.junit.Test;

public class IntelHexTest {
    @Test public void roundTrip() {
        byte[] data = new byte[300];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 5 + 1);
        String hex = IntelHex.fromBinary(data, 0);
        IntelHex.Image img = IntelHex.parse(hex);
        assertEquals(0, img.baseAddress);
        assertEquals(data.length, img.data.length);
        assertArrayEquals(data, img.data);
    }
}
