package com.pocketmcu.flash;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.pocketmcu.flash.BoardTarget.Esp32Chip;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ESP32 烧录器协议单测：用内存模拟 ROM Bootloader（SLIP 帧 + esptool 命令集），
 * 校验 SYNC / 芯片识别（magic 与 GET_SECURITY_INFO 两条路径）/ 多镜像写入 + XOR 校验 + MD5。
 */
public class Esp32FlasherTest {

    /** 模拟一台 ESP32 ROM：记录写入的 Flash 内容，按 esptool 协议应答。 */
    static class FakeEsp32 extends FakeTransport {
        final int magic;          // READ_REG(0x40001000) 返回值；0 表示不支持 magic 的型号
        final int chipId;         // GET_SECURITY_INFO 的 chip_id；-1 表示只回 12 字节（S2）
        final Map<Integer, Byte> flash = new HashMap<>();
        final ByteArrayOutputStream acc = new ByteArrayOutputStream();
        int curOffset;
        int blocksLeft;
        int seckedOffset = -1;

        FakeEsp32(int magic, int chipId) {
            this.magic = magic;
            this.chipId = chipId;
        }

        @Override protected void onHostData(byte[] data) {
            for (byte bb : data) {
                int b = bb & 0xFF;
                if (b == 0xC0) {
                    if (acc.size() > 0) {
                        try { handle(Esp32Flasher.slipDecode(acc.toByteArray())); } catch (Exception ignored) {}
                        acc.reset();
                    }
                } else {
                    acc.write(b);
                }
            }
        }

        private void reply(int op, int value, byte[] body) {
            byte[] pkt = new byte[8 + body.length + 2];
            pkt[0] = 0x01; pkt[1] = (byte) op;
            int len = body.length + 2;
            pkt[2] = (byte) len; pkt[3] = (byte) (len >> 8);
            pkt[4] = (byte) value; pkt[5] = (byte) (value >> 8);
            pkt[6] = (byte) (value >> 16); pkt[7] = (byte) (value >> 24);
            System.arraycopy(body, 0, pkt, 8, body.length);
            emit(Esp32Flasher.slipEncode(pkt));
        }

        private static int u32(byte[] b, int o) {
            return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
        }

        private void handle(byte[] pkt) throws Exception {
            if (pkt.length < 8 || (pkt[0] & 0xFF) != 0x00) return;
            int op = pkt[1] & 0xFF;
            int chk = u32(pkt, 4);
            byte[] payload = Arrays.copyOfRange(pkt, 8, pkt.length);
            switch (op) {
                case Esp32Flasher.OP_SYNC:
                    reply(op, 0, new byte[0]);
                    break;
                case Esp32Flasher.OP_READ_REG:
                    reply(op, magic, new byte[0]);
                    break;
                case Esp32Flasher.OP_GET_SECURITY_INFO: {
                    if (chipId < 0) {
                        // ESP32-S2：只回 12 字节
                        byte[] body = new byte[12];
                        byte[] pktOut = new byte[8 + 12];
                        pktOut[0] = 0x01; pktOut[1] = (byte) op;
                        pktOut[2] = 12;
                        System.arraycopy(body, 0, pktOut, 8, 12);
                        emit(Esp32Flasher.slipEncode(pktOut));
                        emit(0x00, 0x00); // 帧外紧跟 2 字节状态（S2 实测格式）
                    } else {
                        byte[] body = new byte[20];
                        body[12] = (byte) chipId; body[13] = (byte) (chipId >> 8);
                        body[14] = (byte) (chipId >> 16); body[15] = (byte) (chipId >> 24);
                        reply(op, 0, body);
                    }
                    break;
                }
                case Esp32Flasher.OP_FLASH_BEGIN: {
                    int size = u32(payload, 0), blocks = u32(payload, 4), off = u32(payload, 12);
                    seckedOffset = off;
                    curOffset = off;
                    blocksLeft = blocks;
                    if (size > 0) {
                        for (int i = 0; i < size; i++) flash.put(off + i, (byte) 0xFF);
                    }
                    reply(op, 0, new byte[0]);
                    break;
                }
                case Esp32Flasher.OP_FLASH_DATA: {
                    int n = u32(payload, 0), seq = u32(payload, 4);
                    byte[] block = Arrays.copyOfRange(payload, 16, 16 + n);
                    int expect = 0xEF;
                    for (byte x : block) expect ^= (x & 0xFF);
                    if (expect != chk) { reply(op, 0x11, new byte[0]); break; }
                    int base = seckedOffset + seq * Esp32Flasher.BLOCK;
                    for (int i = 0; i < n; i++) flash.put(base + i, block[i]);
                    curOffset = base + n;
                    blocksLeft--;
                    reply(op, 0, new byte[0]);
                    break;
                }
                case Esp32Flasher.OP_SPI_FLASH_MD5: {
                    int off = u32(payload, 0), len = u32(payload, 4);
                    byte[] data = new byte[len];
                    for (int i = 0; i < len; i++) {
                        Byte v = flash.get(off + i);
                        data[i] = v == null ? (byte) 0xFF : v;
                    }
                    String md5 = Esp32Flasher.md5Hex(data);
                    reply(op, 0, md5.getBytes(StandardCharsets.US_ASCII));
                    break;
                }
                case Esp32Flasher.OP_FLASH_END:
                    reply(op, 0, new byte[0]);
                    break;
                default:
                    reply(op, 0x12, new byte[0]);
            }
        }
    }

    private static Esp32Flasher.Listener silent() {
        return new Esp32Flasher.Listener() {};
    }

    @Test public void slipRoundTrip() throws Exception {
        byte[] src = {0x00, (byte) 0xC0, (byte) 0xDB, 0x12, (byte) 0xFF};
        byte[] enc = Esp32Flasher.slipEncode(src);
        assertEquals((byte) 0xC0, enc[0]);
        assertEquals((byte) 0xC0, enc[enc.length - 1]);
        byte[] mid = Arrays.copyOfRange(enc, 1, enc.length - 1);
        assertArrayEquals(src, Esp32Flasher.slipDecode(mid));
    }

    @Test public void detectsEsp32ByMagic() throws Exception {
        FakeEsp32 dev = new FakeEsp32(0x00F01D83, 0);
        Esp32Flasher f = new Esp32Flasher(dev, silent());
        f.sync();
        assertEquals(Esp32Chip.ESP32, f.detectChip());
    }

    @Test public void detectsEsp32S2ByMagic() throws Exception {
        FakeEsp32 dev = new FakeEsp32(0x000007C6, -1);
        Esp32Flasher f = new Esp32Flasher(dev, silent());
        f.sync();
        assertEquals(Esp32Chip.ESP32S2, f.detectChip());
    }

    @Test public void detectsEsp32S3BySecurityInfoChipId() throws Exception {
        FakeEsp32 dev = new FakeEsp32(0x1BADB002, 9);
        Esp32Flasher f = new Esp32Flasher(dev, silent());
        f.sync();
        assertEquals(Esp32Chip.ESP32S3, f.detectChip());
    }

    @Test public void detectsEsp32C3AndC6BySecurityInfo() throws Exception {
        FakeEsp32 c3 = new FakeEsp32(0x12345678, 5);
        Esp32Flasher f3 = new Esp32Flasher(c3, silent());
        f3.sync();
        assertEquals(Esp32Chip.ESP32C3, f3.detectChip());
        FakeEsp32 c6 = new FakeEsp32(0x12345678, 13);
        Esp32Flasher f6 = new Esp32Flasher(c6, silent());
        f6.sync();
        assertEquals(Esp32Chip.ESP32C6, f6.detectChip());
    }

    @Test public void detectsS2WhenSecurityInfoHasNoChipId() throws Exception {
        FakeEsp32 s2 = new FakeEsp32(0x11111111, -1);
        Esp32Flasher f = new Esp32Flasher(s2, silent());
        f.sync();
        assertEquals(Esp32Chip.ESP32S2, f.detectChip());
    }

    @Test public void flashesMultipleImagesAtOffsetsWithMd5() throws Exception {
        FakeEsp32 dev = new FakeEsp32(0x00F01D83, 0);
        Esp32Flasher f = new Esp32Flasher(dev, silent());
        f.sync();
        byte[] boot = new byte[0x120];   // 跨 1 个块（0x400）以内
        for (int i = 0; i < boot.length; i++) boot[i] = (byte) (i * 7);
        byte[] app = new byte[0x450];    // 跨 2 个块
        for (int i = 0; i < app.length; i++) app[i] = (byte) (0xFF - i * 3);
        List<Esp32Flasher.Image> imgs = Esp32Flasher.images(
                new Esp32Flasher.Image(0x1000, boot, "bl.bin"),
                new Esp32Flasher.Image(0x10000, app, "app.bin"));

        f.flashAll(imgs, Esp32Chip.ESP32, silent());

        for (int i = 0; i < boot.length; i++) assertEquals(boot[i], (byte) dev.flash.get(0x1000 + i));
        for (int i = 0; i < app.length; i++) assertEquals(app[i], (byte) dev.flash.get(0x10000 + i));
    }

    @Test public void rejectsWrongChipBeforeErasing() throws Exception {
        FakeEsp32 dev = new FakeEsp32(0x12345678, 9); // 实际是 S3
        Esp32Flasher f = new Esp32Flasher(dev, silent());
        f.sync();
        byte[] data = new byte[16];
        try {
            f.flashAll(Esp32Flasher.images(new Esp32Flasher.Image(0x10000, data, "app.bin")), Esp32Chip.ESP32, silent());
            fail("应因芯片不匹配而中止");
        } catch (FlashException e) {
            assertTrue(e.getMessage() != null && e.getMessage().contains("ESP32"));
        }
        assertTrue("芯片不匹配时不应写任何 Flash", dev.flash.isEmpty());
    }
}