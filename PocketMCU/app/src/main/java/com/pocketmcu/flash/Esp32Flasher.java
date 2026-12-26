package com.pocketmcu.flash;


import com.pocketmcu.i18n.I18n;
import com.pocketmcu.flash.BoardTarget.Esp32Chip;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * ESP32 系列（ESP32 / S2 / S3 / C3 / C6）串口烧录器，协议对齐 esptool (v5.x) 的 ROM Bootloader：
 *
 * <pre>
 *   复位：DTR/RTS 组合（经典开发板）或 USB-Serial/JTAG 专用序列（VID=0x303A）
 *   同步：SYNC(0x08) + 0x55 引导帧
 *   认芯片：READ_REG(0x40001000) 的 magic（ESP32/S2）；GET_SECURITY_INFO(0x14) 的 chip_id（S3/C3/C6）
 *   烧录：FLASH_BEGIN(0x02) → FLASH_DATA(0x03, 0x400 字节/块, XOR 0xEF 校验) → SPI_FLASH_MD5(0x13) → FLASH_END(0x04)
 *   多镜像：按 arduino-esp32 生成的 flash_args 逐个偏移写入（bootloader / partitions / boot_app0 / app）
 * </pre>
 *
 * 参考：espressif/esptool loader.py、esp-pylib serial_reset.py、7wp81x/Termux-ESP-Flasher(nrflash)。
 */
public final class Esp32Flasher {

    // esptool ESP_CMDS
    public static final int OP_FLASH_BEGIN = 0x02;
    public static final int OP_FLASH_DATA = 0x03;
    public static final int OP_FLASH_END = 0x04;
    public static final int OP_SYNC = 0x08;
    public static final int OP_READ_REG = 0x0A;
    public static final int OP_CHANGE_BAUDRATE = 0x0F;
    public static final int OP_SPI_FLASH_MD5 = 0x13;
    public static final int OP_GET_SECURITY_INFO = 0x14;

    public static final int BLOCK = 0x400;
    /** 烧录前尝试切换的高速波特率（esptool 默认 921600；失败自动保持 115200）。 */
    public static final int HIGH_BAUD = 921600;
    public static final int CHIP_DETECT_MAGIC_REG = 0x40001000;

    private static final int DEFAULT_TIMEOUT = 3000;
    private static final int CHECKSUM_MAGIC = 0xEF;

    /** 要写入的一个镜像段。 */
    public static final class Image {
        public final int offset;
        public final byte[] data;
        public final String name;

        public Image(int offset, byte[] data, String name) {
            this.offset = offset;
            this.data = data;
            this.name = name == null ? "image" : name;
        }
    }

    /** 烧录/探测回调。 */
    public interface Listener {
        default void log(String line) {}
        default void stage(String name, int done, int total) {}
        default boolean cancelled() { return false; }
    }

    private final Transport t;
    private final Listener l;
    private int curBaud = 115200;

    public Esp32Flasher(Transport t, Listener l) {
        this.t = t;
        this.l = l;
    }

    /**
     * 烧录前提速：CHANGE_BAUDRATE(0x0F) → 切换主机串口波特率 → 读一次寄存器验证链路。
     * 任何一步失败都自动回退，保证仍能按原波特率烧录。
     */
    private void switchToHighBaud(int newBaud) throws Exception {
        if (!(t instanceof BaudChangeable)) return;
        int oldBaud = curBaud;
        try {
            byte[] p = new byte[8];
            putLe32(p, 0, newBaud);
            putLe32(p, 4, oldBaud);
            command(OP_CHANGE_BAUDRATE, p, 0, 0, 3000, "CHANGE_BAUDRATE");
        } catch (Exception e) {
            if (l != null) l.log(I18n.t("高速波特率命令失败，保持 ") + oldBaud + I18n.t("：") + e.getMessage());
            return;
        }
        sleep(60);
        try {
            ((BaudChangeable) t).setBaudRate(newBaud);
            sleep(30);
            int magic = readReg(CHIP_DETECT_MAGIC_REG);
            curBaud = newBaud;
            if (l != null) l.log(String.format(Locale.US,
                    I18n.t("串口已提速到 %d 波特率（校验 magic=0x%08X）"), newBaud, magic));
            return;
        } catch (Exception e) {
            if (l != null) l.log(I18n.t("切换到 ") + newBaud + I18n.t(" 后校验失败，回退：") + e.getMessage());
        }
        // 回退：先按旧波特率恢复；若设备其实已经切到新波特率，再试新波特率；都不行就复位重进下载模式
        try {
            ((BaudChangeable) t).setBaudRate(oldBaud);
            sleep(30);
            sync();
            curBaud = oldBaud;
            if (l != null) l.log(I18n.t("已回退到 ") + oldBaud + I18n.t(" 波特率"));
            return;
        } catch (Exception ignored) {}
        try {
            ((BaudChangeable) t).setBaudRate(newBaud);
            sleep(30);
            sync();
            curBaud = newBaud;
            if (l != null) l.log(I18n.t("已在 ") + newBaud + I18n.t(" 波特率恢复同步"));
            return;
        } catch (Exception ignored) {}
        curBaud = oldBaud;
        try { ((BaudChangeable) t).setBaudRate(oldBaud); } catch (Exception ignored) {}
        try {
            enterBootloader();
            curBaud = oldBaud;
            if (l != null) l.log(I18n.t("已复位重新进入下载模式，保持 ") + oldBaud + I18n.t(" 波特率"));
        } catch (Exception e) {
            throw new FlashException(I18n.t("切换波特率失败后无法重新进入下载模式：") + e.getMessage());
        }
    }

    // ====================== 探测 ======================

    /**
     * 打开串口 → 进入下载模式 → 同步 → 读芯片型号。不擦写任何 Flash。
     * 调用者负责打开/关闭 transport。
     */
    public static Esp32Chip probe(Transport t, Listener l) throws Exception {
        Esp32Flasher f = new Esp32Flasher(t, l);
        f.enterBootloader();
        return f.detectChip();
    }

    /** 复位进入 ROM 下载模式（先尝试复位，再尝试不复位直接同步）。 */
    public void enterBootloader() throws Exception {
        boolean resetOk = false;
        if (t instanceof Resettable) {
            try {
                ((Resettable) t).bootloaderReset();
                resetOk = true;
                if (l != null) l.log(((Resettable) t).isUsbJtag()
                        ? I18n.t("已发 USB-Serial/JTAG 下载模式复位序列")
                        : I18n.t("已发 DTR/RTS 复位序列（IO0 拉低进入下载模式）"));
            } catch (Exception e) {
                if (l != null) l.log(I18n.t("DTR/RTS 复位失败（继续尝试直接同步）：") + e.getMessage());
            }
        }
        if (resetOk) sleep(120);
        if (syncQuiet()) return;
        if (l != null) l.log(I18n.t("首次同步无应答，再试一次复位后同步…"));
        if (t instanceof Resettable) {
            try {
                ((Resettable) t).bootloaderReset();
                sleep(150);
            } catch (Exception ignored) {}
        }
        if (syncQuiet()) return;
        throw new FlashException(I18n.t("ESP32 同步失败：芯片没有进入 ROM 下载模式。\n")
                + I18n.t("请确认：\n")
                + I18n.t("1) 用能传数据的 OTG 线接开发板 USB 口（ESP32 老板通常要 CP2102/CH340 串口芯片）；\n")
                + I18n.t("2) 部分板子需要按住 BOOT 再点一下 RESET 手动进入下载模式；\n")
                + I18n.t("3) 串口号选对，且没有被串口监视器占用。"));
    }

    /** 尝试同步（多次 SYNC），成功返回 true，不抛异常。 */
    private boolean syncQuiet() {
        try {
            sync();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 同步 ROM Bootloader：最多发 8 次 SYNC，收到同 op 应答即成功。 */
    public void sync() throws Exception {
        Io.drain(t);
        byte[] payload = new byte[36];
        payload[0] = 0x07; payload[1] = 0x07; payload[2] = 0x12; payload[3] = 0x20;
        for (int i = 4; i < payload.length; i++) payload[i] = 0x55;
        for (int attempt = 0; attempt < 8; attempt++) {
            sendPacket(OP_SYNC, payload, 0);
            long deadline = System.currentTimeMillis() + 500;
            while (System.currentTimeMillis() < deadline) {
                Response r = readResponse((int) Math.max(20, deadline - System.currentTimeMillis()));
                if (r == null) break;
                if (r.op == OP_SYNC) {
                    // 清掉其余同步应答，直到安静
                    long quiet = System.currentTimeMillis() + 120;
                    while (System.currentTimeMillis() < quiet) {
                        Response junk = readResponse(60);
                        if (junk == null) break;
                    }
                    return;
                }
            }
            sleep(40);
        }
        throw new FlashException(I18n.t("ESP32 SYNC 无应答（尝试 8 次）"));
    }

    /**
     * 识别芯片型号（对齐 esptool deteck_chip）：
     * 1) READ_REG(0x40001000) 读 magic：ESP32=0x00F01D83，ESP32-S2=0x000007C6；
     * 2) 其他型号读 GET_SECURITY_INFO 的 chip_id（ESP32-C3=5, S3=9, C6=13）。
     */
    public Esp32Chip detectChip() throws Exception {
        int magic = 0;
        boolean magicOk = false;
        try {
            magic = readReg(CHIP_DETECT_MAGIC_REG);
            magicOk = true;
        } catch (Exception e) {
            if (l != null) l.log(I18n.t("READ_REG magic 失败（继续用 GET_SECURITY_INFO 识别）：") + e.getMessage());
        }
        if (magicOk) {
            Esp32Chip c = Esp32Chip.byMagic(magic);
            if (c != null) {
                if (l != null) l.log(String.format(Locale.US, I18n.t("芯片识别：%s（magic=0x%08X）"), c.label, magic));
                return c;
            }
        }
        int chipId = readSecurityInfoChipId();
        if (chipId == -1) {
            if (l != null) l.log(I18n.t("芯片识别：ESP32-S2（GET_SECURITY_INFO 无 chip_id 字段，按 esptool 规则判定）"));
            return Esp32Chip.ESP32S2;
        }
        Esp32Chip c = Esp32Chip.byImageChipId(chipId);
        if (c != null) {
            if (l != null) l.log(String.format(Locale.US, I18n.t("芯片识别：%s（GET_SECURITY_INFO chip_id=%d, magic=0x%08X）"),
                    c.label, chipId, magic));
            return c;
        }
        throw new FlashException(String.format(Locale.US,
                I18n.t("无法识别的 ESP32 芯片（magic=0x%08X, chip_id=%d），不在支持列表（ESP32 / S2 / S3 / C3 / C6）"),
                magic, chipId));
    }

    /** GET_SECURITY_INFO(0x14) 读取 chip_id；ESP32-S2 返回 -1。 */
    private int readSecurityInfoChipId() throws Exception {
        Response r;
        try {
            r = command(OP_GET_SECURITY_INFO, new byte[0], 0, 20, DEFAULT_TIMEOUT, I18n.t("读取安全信息"));
            int id = u32(r.body, 12);
            return id;
        } catch (FlashException e) {
            // ESP32-S2 只返回 12 字节（无 chip_id）：额外用 12 字节再读一次确认
            Response r2 = command(OP_GET_SECURITY_INFO, new byte[0], 0, 12, DEFAULT_TIMEOUT, I18n.t("读取安全信息(12B)"));
            if (r2.body.length == 12) return -1;
            throw e;
        }
    }

    // ====================== 烧录 ======================

    /**
     * 依次烧录多个镜像（按 offset 写入），每段写完做 MD5 校验，最后重启运行。
     * 全程只写各镜像覆盖的扇区，不做整片擦除（与 esptool write-flash 一致）。
     */
    public void flashAll(List<Image> images, Esp32Chip expected, Listener progress) throws Exception {
        if (images == null || images.isEmpty()) throw new FlashException(I18n.t("没有可烧录的镜像"));
        Esp32Chip chip = detectChip();
        if (expected != null && chip != expected) {
            throw new FlashException(I18n.t("检测到的芯片是 ") + chip.label + I18n.t("，但当前选择的是 ") + expected.label
                    + I18n.t("。请把开发板切换为「") + chip.boardTarget().label + I18n.t("」后重试（已停止，未擦写）"));
        }
        switchToHighBaud(HIGH_BAUD);
        long totalBytes = 0;
        for (Image im : images) totalBytes += im.data.length;
        int doneBase = 0;
        for (Image im : images) {
            if (progress != null && progress.cancelled()) throw new FlashException(I18n.t("已取消烧录"));
            if (l != null) {
                l.log(String.format(Locale.US, I18n.t("写入 %s：%d 字节 @ 0x%X"), im.name, im.data.length, im.offset));
            }
            writeImage(im, doneBase, (int) totalBytes, progress);
            doneBase += im.data.length;
            verifyMd5(im);
        }
        finishAndReset();
        if (progress != null) progress.stage(I18n.t("烧录完成"), (int) totalBytes, (int) totalBytes);
    }

    private void writeImage(Image im, int doneBase, int total, Listener progress) throws Exception {
        byte[] data = im.data;
        int numBlocks = (data.length + BLOCK - 1) / BLOCK;
        // 擦除在前，耗时跟镜像大小相关：30ms/KB + 20s 余量（esptool: ERASE_REGION_TIMEOUT_PER_MB=30s/MB）
        int eraseTimeout = Math.min(180_000, 20_000 + data.length / 1024 * 30);
        if (progress != null) progress.stage(I18n.t("擦除并写入 ") + im.name, doneBase, total);
        flashBegin(data.length, im.offset, eraseTimeout);

        for (int seq = 0; seq < numBlocks; seq++) {
            if (progress != null && progress.cancelled()) throw new FlashException(I18n.t("已取消烧录"));
            int off = seq * BLOCK;
            int n = Math.min(BLOCK, data.length - off);
            byte[] block = Arrays.copyOfRange(data, off, off + n);
            byte[] pkt = new byte[16 + n];
            putLe32(pkt, 0, n);
            putLe32(pkt, 4, seq);
            putLe32(pkt, 8, 0);
            putLe32(pkt, 12, 0);
            System.arraycopy(block, 0, pkt, 16, n);
            int chk = checksum(block);
            Exception last = null;
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    command(OP_FLASH_DATA, pkt, chk, 0, 5000, I18n.t("写入数据块 ") + seq);
                    last = null;
                    break;
                } catch (Exception e) {
                    last = e;
                    if (l != null) l.log(I18n.t("数据块 ") + seq + I18n.t(" 第 ") + attempt + I18n.t(" 次写入失败：") + e.getMessage());
                    sleep(60);
                    if (attempt < 3) {
                        // 重新同步后再重发该块（ROM 在出错后状态可能不同步）
                        try { sync(); } catch (Exception ignored) {}
                    }
                }
            }
            if (last != null) throw new FlashException(I18n.t("写入数据块失败（seq=") + seq + I18n.t("）：") + last.getMessage());
            if (progress != null) progress.stage(I18n.t("写入 ") + im.name, doneBase + Math.min(off + n, data.length), total);
        }
    }

    private void flashBegin(int size, int offset, int timeoutMs) throws Exception {
        int numBlocks = (size + BLOCK - 1) / BLOCK;
        byte[] p = new byte[16];
        putLe32(p, 0, size);       // erase_size：ROM 会擦除 [offset, offset+size)
        putLe32(p, 4, numBlocks);
        putLe32(p, 8, BLOCK);
        putLe32(p, 12, offset);
        command(OP_FLASH_BEGIN, p, 0, 0, timeoutMs, I18n.t("FLASH_BEGIN 擦除 @ 0x") + Integer.toHexString(offset));
    }

    /** MD5 校验；ROM 不支持时只打日志不失败（esptool 同样容忍 stub/ROM 差异）。 */
    private void verifyMd5(Image im) throws Exception {
        if (im.data.length == 0) return;
        try {
            byte[] p = new byte[8];
            putLe32(p, 0, im.offset);
            putLe32(p, 4, im.data.length);
            Response r = command(OP_SPI_FLASH_MD5, p, 0, 32, Math.max(3000, im.data.length / 1024 * 10),
                    I18n.t("MD5 校验 ") + im.name);
            String got = new String(r.body, java.nio.charset.StandardCharsets.US_ASCII)
                    .replace("\0", "").trim().toLowerCase(Locale.ROOT);
            String want = md5Hex(im.data);
            if (!want.equals(got)) {
                throw new FlashException(I18n.t("MD5 校验不一致：") + im.name + I18n.t("\n  设备返回 ") + got + I18n.t("\n  本地计算 ") + want);
            }
            if (l != null) l.log(I18n.t("✓ MD5 校验通过：") + im.name);
        } catch (FlashException e) {
            if (e.getMessage() != null && e.getMessage().startsWith(I18n.t("MD5 校验不一致"))) throw e;
            if (l != null) l.log(I18n.t("该芯片 ROM 不支持 MD5 校验，跳过（写入流程已完成）：") + e.getMessage());
        }
    }

    /** 结束烧录并复位运行：FLASH_BEGIN(0,0) → FLASH_END(reboot=1) → 硬复位。 */
    private void finishAndReset() throws Exception {
        try {
            flashBegin(0, 0, 5000);
            command(OP_FLASH_END, le32(0), 0, 0, 3000, I18n.t("FLASH_END 重启"));
        } catch (Exception e) {
            if (l != null) l.log(I18n.t("FLASH_END 应答异常（不影响已写入内容）：") + e.getMessage());
        }
        if (t instanceof Resettable) {
            try {
                sleep(100);
                ((Resettable) t).hardReset();
                if (l != null) l.log(I18n.t("已复位开发板，运行新固件"));
            } catch (Exception e) {
                if (l != null) l.log(I18n.t("复位失败，请手动按一下板子 RESET：") + e.getMessage());
            }
        }
    }

    /** 读寄存器（READ_REG 0x0A）。 */
    public int readReg(int addr) throws Exception {
        Response r = command(OP_READ_REG, le32(addr), 0, 0, DEFAULT_TIMEOUT,
                String.format(Locale.US, "READ_REG 0x%08X", addr));
        return r.value;
    }

    // ====================== 帧编解码（esptool 兼容） ======================

    static byte[] slipEncode(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 8);
        out.write(0xC0);
        for (byte b : data) {
            int v = b & 0xFF;
            if (v == 0xC0) { out.write(0xDB); out.write(0xDC); }
            else if (v == 0xDB) { out.write(0xDB); out.write(0xDD); }
            else out.write(v);
        }
        out.write(0xC0);
        return out.toByteArray();
    }

    static byte[] slipDecode(byte[] raw) throws FlashException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length);
        for (int i = 0; i < raw.length; i++) {
            int v = raw[i] & 0xFF;
            if (v == 0xDB) {
                if (i + 1 >= raw.length) throw new FlashException(I18n.t("SLIP 转义序列不完整"));
                int n = raw[++i] & 0xFF;
                if (n == 0xDC) out.write(0xC0);
                else if (n == 0xDD) out.write(0xDB);
                else throw new FlashException(I18n.t("SLIP 非法转义字节 0x") + Integer.toHexString(n));
            } else {
                out.write(v);
            }
        }
        return out.toByteArray();
    }

    private static final class Response {
        int op;
        int value;
        byte[] body = new byte[0];
        int status;        // 0 = 成功（只取状态首字节）
        boolean tooShort;  // 响应体不足期望长度（例如 S2 的 12 字节 security info）
        byte[] rawPayload; // 帧头之后的全部字节（诊断用）
    }

    private void sendPacket(int op, byte[] data, int chk) throws Exception {
        byte[] pkt = new byte[8 + data.length];
        pkt[0] = 0x00;
        pkt[1] = (byte) op;
        pkt[2] = (byte) (data.length & 0xFF);
        pkt[3] = (byte) ((data.length >> 8) & 0xFF);
        System.arraycopy(le32(chk), 0, pkt, 4, 4);
        System.arraycopy(data, 0, pkt, 8, data.length);
        t.write(slipEncode(pkt));
    }

    /**
     * 读一个 SLIP 应答帧。
     * 应答结构： [0x01, op, len(LE16), value(LE32)] + body(len) + status(2) [+ 2 保留字节]
     * 注意：不同 ROM 的 len 字段含义略有差异（有的不含 status），因此以 payload 实际长度为准确认状态字节位置。
     */
    private Response readResponse(int timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        boolean started = false;
        while (System.currentTimeMillis() < deadline) {
            int b = Io.readByte(t, (int) Math.max(1, Math.min(100, deadline - System.currentTimeMillis())));
            if (b < 0) continue;
            if (b == 0xC0) {
                if (!started) { started = true; continue; }
                if (raw.size() == 0) continue;    // 连续两个 0xC0
                byte[] p = slipDecode(raw.toByteArray());
                raw.reset();
                started = false;
                if (p.length < 8) continue;       // 太短的帧丢弃，继续等
                if ((p[0] & 0xFF) != 0x01) continue;
                Response r = new Response();
                r.op = p[1] & 0xFF;
                r.value = u32(p, 4);
                r.rawPayload = Arrays.copyOfRange(p, 8, p.length);
                return r;
            } else if (started) {
                raw.write(b);
            }
        }
        return null;
    }

    /** 发送命令并等待 op 相同的应答；不校验状态。 */
    private Response commandRaw(int op, byte[] data, int chk, int respLen, int timeoutMs) throws Exception {
        sendPacket(op, data, chk == 0 ? 0 : chk);
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            Response r = readResponse((int) Math.max(30, Math.min(1000, deadline - System.currentTimeMillis())));
            if (r == null) break;
            if (r.op != op) continue;
            parseStatus(r, respLen);
            return r;
        }
        throw new FlashException(I18n.t("ESP 设备响应超时"));
    }

    /** 根据期望 body 长度拆出 status 与 body（status 在 body 之后 2 字节，或 body 不足时在帧外）。 */
    private void parseStatus(Response r, int respLen) throws Exception {
        byte[] pl = r.rawPayload;
        if (respLen == 0) {
            // body 为空：status 在 payload 最前面（ROM 可能再跟 2 个保留字节）
            r.body = new byte[0];
            r.status = pl.length > 0 ? (pl[0] & 0xFF) : 0;
            return;
        }
        if (pl.length >= respLen + 2) {
            r.body = Arrays.copyOfRange(pl, 0, respLen);
            r.status = pl[respLen] & 0xFF;
        } else if (pl.length == respLen) {
            r.body = Arrays.copyOfRange(pl, 0, respLen);
            byte[] st = Io.readFully(t, 2, 200);
            r.status = st[0] & 0xFF;
        } else {
            // 帧内数据不足：可能是 12 字节的 security info（S2）或错误应答
            r.tooShort = true;
            r.body = pl;
            r.status = pl.length > 0 ? (pl[0] & 0xFF) : 0;
        }
    }

    private Response command(int op, byte[] data, int chk, int respLen, int timeoutMs, String what) throws Exception {
        Response r;
        try {
            r = commandRaw(op, data, chk, respLen, timeoutMs);
        } catch (FlashException e) {
            throw new FlashException(what + I18n.t(" 失败：") + e.getMessage());
        }
        if (r.tooShort) {
            // 对 GET_SECURITY_INFO：ESP32-S2 只会回 12 字节且 status 合法 → 交给上层按 12 字节重试
            if (op == OP_GET_SECURITY_INFO && r.rawPayload.length >= 12 && (r.rawPayload[0] & 0xFF) == 0) {
                throw new FlashException(I18n.t("响应长度不足（S2 12 字节格式）"));
            }
            throw new FlashException(what + I18n.t(" 失败：响应长度不足（") + r.rawPayload.length + " < " + respLen + I18n.t("）"));
        }
        if (r.status != 0) {
            String reason = "";
            if (r.rawPayload != null && op != OP_GET_SECURITY_INFO && respLen == 0 && r.rawPayload.length >= 2) {
                reason = I18n.t("，原因 0x") + Integer.toHexString(r.rawPayload[1] & 0xFF);
            }
            throw new FlashException(I18n.t("ESP 命令失败：") + what + I18n.t("（状态 ") + r.status + reason + I18n.t("）"));
        }
        return r;
    }

    // ====================== 工具 ======================

    private static int checksum(byte[] data) {
        int c = CHECKSUM_MAGIC;
        for (byte b : data) c ^= (b & 0xFF);
        return c;
    }

    static String md5Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        return sb.toString();
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static void putLe32(byte[] b, int off, int v) {
        b[off] = (byte) v; b[off + 1] = (byte) (v >> 8); b[off + 2] = (byte) (v >> 16); b[off + 3] = (byte) (v >> 24);
    }

    private static int u32(byte[] b, int off) {
        return (b[off] & 0xFF) | (b[off + 1] & 0xFF) << 8 | (b[off + 2] & 0xFF) << 16 | (b[off + 3] & 0xFF) << 24;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    /** 合并多个镜像为列表（方便测试/调用）。 */
    public static List<Image> images(Image... imgs) {
        return new ArrayList<>(Arrays.asList(imgs));
    }
}