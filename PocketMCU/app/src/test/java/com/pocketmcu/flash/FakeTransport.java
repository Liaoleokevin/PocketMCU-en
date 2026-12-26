package com.pocketmcu.flash;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;

/** 测试用的内存传输层：write() 交给设备模拟器处理，设备用 emit() 把响应放进接收队列。 */
class FakeTransport implements Transport {
    private final ArrayDeque<Byte> rx = new ArrayDeque<>();
    final ByteArrayOutputStream tx = new ByteArrayOutputStream();
    boolean open = false;

    void emit(int... bytes) {
        for (int b : bytes) rx.add((byte) b);
    }

    void emit(byte[] bytes) {
        for (byte b : bytes) rx.add(b);
    }

    @Override public void open() { open = true; }
    @Override public void close() { open = false; }

    @Override public void write(byte[] data) {
        tx.write(data, 0, data.length);
        onHostData(data);
    }

    @Override public byte[] read(int maxLen, int timeoutMs) {
        int n = Math.min(maxLen, rx.size());
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) out[i] = rx.poll();
        return out;
    }

    protected void onHostData(byte[] data) {}
}
