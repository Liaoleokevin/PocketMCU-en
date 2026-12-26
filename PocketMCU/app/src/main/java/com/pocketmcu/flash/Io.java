package com.pocketmcu.flash;


import com.pocketmcu.i18n.I18n;
import java.io.ByteArrayOutputStream;

/** Transport 上的同步读取小工具。 */
public final class Io {
    private Io() {}

    /** 读满 len 字节；超时抛出 FlashException。 */
    public static byte[] readFully(Transport t, int len, int timeoutMs) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (out.size() < len) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                throw new FlashException(I18n.t("等待设备响应超时（需要 ") + len + I18n.t(" 字节，只收到 ") + out.size() + I18n.t(" 字节）"));
            }
            byte[] chunk = t.read(len - out.size(), (int) Math.min(left, 200));
            if (chunk != null && chunk.length > 0) out.write(chunk);
        }
        return out.toByteArray();
    }

    /** 读取一个字节，超时返回 -1。 */
    public static int readByte(Transport t, int timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return -1;
            byte[] chunk = t.read(1, (int) Math.min(left, 100));
            if (chunk != null && chunk.length > 0) return chunk[0] & 0xFF;
        }
    }

    /** 丢弃输入缓冲中残留的数据。 */
    public static void drain(Transport t) throws Exception {
        long deadline = System.currentTimeMillis() + 150;
        while (System.currentTimeMillis() < deadline) {
            byte[] junk = t.read(256, 30);
            if (junk == null || junk.length == 0) break;
        }
    }
}
