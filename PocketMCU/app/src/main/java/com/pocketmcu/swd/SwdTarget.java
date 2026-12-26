package com.pocketmcu.swd;


import com.pocketmcu.i18n.I18n;
import java.io.IOException;

/**
 * 基于 CMSIS-DAP 的 SWD 调试访问：DP / MEM-AP / Cortex-M 核心寄存器。
 * 参考 ARM ADIv5 协议与 pyOCD 的实现（DAPLink 固件已处理 AP posted read）。
 */
public class SwdTarget {

    // DP 寄存器
    public static final int DP_IDR = 0x00;
    public static final int DP_ABORT = 0x00;       // 写
    public static final int DP_CTRL_STAT = 0x04;
    public static final int DP_SELECT = 0x08;
    public static final int DP_RDBUFF = 0x0C;

    // MEM-AP 寄存器
    public static final int AP_CSW = 0x00;
    public static final int AP_TAR = 0x04;
    public static final int AP_DRW = 0x0C;
    public static final int AP_BASE = 0xF8;
    public static final int AP_IDR = 0xFC;

    public static final long CSW_VALUE = 0x23000052L; // HPROT=0x23, DeviceEn, SAddrInc, 32-bit

    // Cortex-M 调试寄存器
    public static final int DHCSR = 0xE000EDF0;
    public static final int DCRSR = 0xE000EDF4;
    public static final int DCRDR = 0xE000EDF8;
    public static final int DFSR = 0xE000ED30;
    public static final int AIRCR = 0xE000ED0C;
    public static final int DEMCR = 0xE000EDFC;

    public static final int REG_R0 = 0, REG_R1 = 1, REG_R2 = 2, REG_R3 = 3, REG_R9 = 9, REG_SP = 13, REG_LR = 14, REG_PC = 15, REG_XPSR = 16;

    private final CmsisDap dap;
    private int currentSelect = -1;

    public SwdTarget(CmsisDap dap) {
        this.dap = dap;
    }

    public CmsisDap getDap() { return dap; }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8) | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private static void putLe32(byte[] b, int off, long v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
        b[off + 2] = (byte) (v >> 16);
        b[off + 3] = (byte) (v >> 24);
    }

    /** 发送一批 DAP_Transfer，返回响应包（resp[2]=status，数据从 resp[3] 开始）。 */
    private byte[] rawTransfer(byte[] items, int count, boolean expectRead) throws IOException {
        byte[] req = new byte[3 + items.length];
        req[0] = (byte) CmsisDap.CMD_TRANSFER;
        req[1] = 0x00; // DAP index
        req[2] = (byte) count;
        System.arraycopy(items, 0, req, 3, items.length);
        for (int attempt = 0; attempt < 10; attempt++) {
            byte[] resp = dap.command(req, 4000);
            int done = resp[1] & 0xFF;
            int status = resp[2] & 0xFF;
            if (status == 0x01 && done == count) return resp;
            if ((status & 0x02) != 0) {
                android.util.Log.w("PocketMCU", "SWD WAIT req=" + hex(req) + " resp=" + hex(resp));
                try { Thread.sleep(5); } catch (InterruptedException ignored) {}
                continue; // WAIT：重试
            }
            if ((status & 0x04) != 0) {
                throw new IOException(I18n.t("SWD FAULT（总线访问错误，status=0x") + Integer.toHexString(status) + I18n.t("）"));
            }
            if ((status & 0x08) != 0) {
                throw new IOException(I18n.t("SWD NO_ACK（目标芯片未应答，检查供电/接线/芯片是否被锁）"));
            }
            if ((status & 0x10) != 0) {
                throw new IOException(I18n.t("SWD 协议错误（status=0x") + Integer.toHexString(status) + I18n.t("）"));
            }
            throw new IOException(I18n.t("SWD 传输失败 status=0x") + Integer.toHexString(status) + " done=" + done + "/" + count);
        }
        throw new IOException(I18n.t("SWD 传输持续 WAIT"));
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i++) sb.append(String.format("%02X ", b[i] & 0xFF));
        return sb.toString().trim();
    }

    public void dpWrite(int addr, long val) throws IOException {
        byte[] items = new byte[5];
        items[0] = (byte) (0x00 | (addr & 0x0C));
        putLe32(items, 1, val);
        rawTransfer(items, 1, false);
    }

    public long dpRead(int addr) throws IOException {
        byte[] items = new byte[1];
        items[0] = (byte) (0x02 | (addr & 0x0C));
        byte[] resp = rawTransfer(items, 1, true);
        return le32(resp, 3) & 0xFFFFFFFFL;
    }

    public void apWrite(int addr, long val) throws IOException {
        byte[] items = new byte[5];
        items[0] = (byte) (0x01 | (addr & 0x0C));
        putLe32(items, 1, val);
        rawTransfer(items, 1, false);
    }

    public long apRead(int addr) throws IOException {
        byte[] items = new byte[1];
        items[0] = (byte) (0x03 | (addr & 0x0C));
        byte[] resp = rawTransfer(items, 1, true);
        return le32(resp, 3) & 0xFFFFFFFFL;
    }

    /** 选择 MEM-AP 与寄存器 bank。 */
    public void selectAp(int apSel, int regAddr) throws IOException {
        int sel = (apSel << 24) | (regAddr & 0xF0);
        if (sel != currentSelect) {
            dpWrite(DP_SELECT, sel);
            currentSelect = sel;
        }
    }

    /** 换一套 CSW 配置（HPROT/DeviceEn/AddrInc 不同），部分 DAPLink 认其中某一种。 */
    public void setCsw(long value) throws IOException {
        selectAp(0, AP_CSW);
        apWrite(AP_CSW, value);
        currentSelect = (0 << 24) | (AP_CSW & 0xF0);
    }

    public void clearErrors() throws IOException {
        dpWrite(DP_ABORT, 0x0000001EL);
    }

    /** 读回 MEM-AP 的某个寄存器（诊断用，比如 TAR/CSW 到底写进去没有）。 */
    public long readApReg(int regAddr) throws IOException {
        selectAp(0, regAddr);
        return apRead(regAddr);
    }

    // ===== 传输方式自校准 =====
    // 不同 DAPLink 固件 / AHB-AP 配置下，「读是否 posted（慢一拍）」和「一次 Transfer 最多带几个写」不一样，
    // 之前写死 posted 读 + 12 字批量，结果在这块板子上读回错位、批量写不落地。这里开机就实测一遍。

    /** 0 = 立即返回（每个条目即本地址数据）；1 = 标准 posted（慢一拍，需 RDBUFF 补）。 */
    public int readSkew = 1;
    /** 一次 DAP_Transfer 携带的写字数。 */
    public int writeBatch = 1;

    private byte[] rawRead(int addr, int count) throws IOException {
        selectAp(0, AP_TAR);
        apWrite(AP_TAR, addr & 0xFFFFFFFFL);
        byte[] items = new byte[count];
        for (int i = 0; i < count; i++) items[i] = (byte) (0x03 | (AP_DRW & 0x0C));
        return rawTransfer(items, count, true);
    }

    private void rawWrite(int addr, int[] words, int count) throws IOException {
        // 单包 64 字节 → 最多 (64-3)/5 = 12 个字；count 不能超过实际数组长度
        count = Math.min(Math.min(count, words.length), 12);
        if (count <= 0) return;
        selectAp(0, AP_TAR);
        apWrite(AP_TAR, addr & 0xFFFFFFFFL);
        byte[] items = new byte[5 * count];
        for (int i = 0; i < count; i++) {
            items[i * 5] = (byte) (0x01 | (AP_DRW & 0x0C));
            putLe32(items, i * 5 + 1, words[i] & 0xFFFFFFFFL);
        }
        rawTransfer(items, count, false);
    }

    /**
     * 在 scratch 处实测：读是否需要 RDBUFF 补偿、一次能批量写几个字。
     * 返回一句可打印的诊断结论。
     */
    public String calibrate(int scratch) throws IOException {
        int[] pat = {0x12345678, 0x0BADF00D, 0x5A5A5A5A, 0xC001D00D};
        StringBuilder sb = new StringBuilder();

        // 1) 单个字写 4 个，再一次读 8 个，看数据落在第几个条目
        for (int i = 0; i < 4; i++) {
            writeBatch = 1;
            rawWrite(scratch + i * 4, new int[]{pat[i]}, 1);
        }
        byte[] resp = rawRead(scratch, 8);
        int v0 = le32(resp, 3);          // 立即返回型 → pat[0]
        int v1 = le32(resp, 7);          // posted 型 → pat[0]
        if (v0 == pat[0]) readSkew = 0;
        else if (v1 == pat[0]) readSkew = 1;
        else readSkew = 1;               // 认不出来就先按标准 posted 走
        sb.append(String.format(I18n.t("读偏移=%d(条目1=0x%08X, 条目2=0x%08X)"), readSkew, v0, v1));

        // 2) 试批量写：12 → 8 → 4 → 1（先按 12 准备数据，避免数组比批量小越界）
        final int MAX_BATCH = 12;
        int[] p = new int[MAX_BATCH];
        for (int i = 0; i < MAX_BATCH; i++) p[i] = 0xA5A50000 + i;
        int chosen = -1;
        for (int batch : new int[]{12, 8, 4, 1}) {
            writeBatch = batch;
            rawWrite(scratch, p, batch);       // 只写前 batch 个字
            int[] back = readMem32(scratch, batch);
            boolean ok = true;
            for (int i = 0; i < batch; i++) if (back[i] != p[i]) { ok = false; break; }
            if (ok) { chosen = batch; break; }
        }
        writeBatch = chosen > 0 ? chosen : 1;
        sb.append(I18n.t("，写批量=")).append(writeBatch);
        return sb.toString();
    }

    /**
     * 进内核后把 SWD 时钟从 1 MHz 提到 4 MHz（不行退 2 MHz，再不行保持 1 MHz）。
     * 用 CPUID/DHCSR 连续读数与提速前一致作为判据；返回最终生效的频率（Hz）。
     */
    public long boostClock() {
        long baseCpuid, baseDhcsr;
        try {
            baseCpuid = readMem32(0xE000ED00) & 0xFFFFFFFFL;
            baseDhcsr = readMem32(DHCSR) & 0xFFFFFFFFL;
        } catch (Exception e) {
            return 1_000_000L;
        }
        for (long hz : new long[]{4_000_000L, 2_000_000L}) {
            try {
                dap.swjClock(hz);
                boolean ok = true;
                for (int i = 0; i < 3; i++) {
                    if ((readMem32(0xE000ED00) & 0xFFFFFFFFL) != baseCpuid
                            || (readMem32(DHCSR) & 0xFFFFFFFFL) != baseDhcsr) {
                        ok = false;
                        break;
                    }
                }
                if (ok) return hz;
            } catch (Exception ignored) {
            }
            try { dap.swjClock(1_000_000); } catch (Exception ignored) {}
        }
        try { dap.swjClock(1_000_000); } catch (Exception ignored) {}
        return 1_000_000L;
    }

    /** MEM-AP：写入 addr 起始的 count 个 32 位字。 */
    public void writeMem32(int addr, int[] words, int count) throws IOException {
        int off = 0;
        while (off < count) {
            int n = Math.min(Math.max(1, writeBatch), count - off);
            int[] chunk = new int[n];
            System.arraycopy(words, off, chunk, 0, n);
            rawWrite(addr + off * 4, chunk, n);
            off += n;
        }
    }

    /**
     * MEM-AP：按 16 位（半字）写入单个半字，地址必须 2 字节对齐。
     * 用于 STM32F0/F1/F3 的 Flash 编程接口（其要求按半字写入），写完自动恢复 32 位 CSW。
     */
    public void writeMem16(int addr, int value) throws IOException {
        setCsw((CSW_VALUE & ~0x7L) | 0x1L); // Size = 16-bit
        try {
            selectAp(0, AP_TAR);
            apWrite(AP_TAR, addr & 0xFFFFFFFFL);
            byte[] items = new byte[5];
            items[0] = (byte) (0x01 | (AP_DRW & 0x0C));
            items[1] = (byte) value;
            items[2] = (byte) (value >> 8);
            items[3] = 0;
            items[4] = 0;
            rawTransfer(items, 1, false);
        } finally {
            setCsw(CSW_VALUE);
        }
    }

    public void writeMem32(int addr, int val) throws IOException {
        writeMem32(addr, new int[]{val}, 1);
    }

    /** MEM-AP：读取 addr 起始的 count 个 32 位字。 */
    public int[] readMem32(int addr, int count) throws IOException {
        int[] out = new int[count];
        int off = 0;
        while (off < count) {
            int n = Math.min(15, count - off);
            byte[] resp = rawRead(addr + off * 4, n);
            if (readSkew == 0) {
                // 立即返回型 AP：每个条目就是自己地址的数据
                for (int i = 0; i < n; i++) out[off + i] = le32(resp, 3 + i * 4);
            } else {
                // 标准 posted 读：第 1 个条目是上一次读的残留，最后一个字靠 DP RDBUFF 补齐
                for (int i = 1; i < n; i++) out[off + i - 1] = le32(resp, 3 + i * 4);
                out[off + n - 1] = (int) dpRead(DP_RDBUFF);
            }
            off += n;
        }
        return out;
    }

    public int readMem32(int addr) throws IOException {
        return readMem32(addr, 1)[0];
    }

    public void writeMemBytes(int addr, byte[] data, int off, int len) throws IOException {
        int nWords = (len + 3) / 4;
        int[] words = new int[nWords];
        for (int i = 0; i < len; i++) {
            words[i >> 2] |= (data[off + i] & 0xFF) << ((i & 3) * 8);
        }
        for (int i = len; i < nWords * 4; i++) {
            words[i >> 2] |= 0xFF << ((i & 3) * 8);
        }
        writeMem32(addr, words, nWords);
    }

    public byte[] readMemBytes(int addr, int len) throws IOException {
        int nWords = (len + 3) / 4;
        int[] words = readMem32(addr, nWords);
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            out[i] = (byte) (words[i >> 2] >> ((i & 3) * 8));
        }
        return out;
    }

    // ====================== Cortex-M 核心 ======================

    public long readDhcsr() throws IOException {
        return readMem32(DHCSR) & 0xFFFFFFFFL;
    }

    public void halt() throws IOException {
        writeMem32(DHCSR, 0xA05F0003);
        for (int i = 0; i < 50; i++) {
            long v = readDhcsr();
            if ((v & (1L << 17)) != 0) return; // S_HALT
            try { Thread.sleep(2); } catch (InterruptedException ignored) {}
        }
        throw new IOException(I18n.t("无法让 CPU 进入暂停状态 (DHCSR=0x") + Long.toHexString(readDhcsr()) + ")");
    }

    public void resume() throws IOException {
        writeMem32(DHCSR, 0xA05F0001);
    }

    public void waitHalted(int timeoutMs) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long v = readDhcsr();
            if ((v & (1L << 17)) != 0) return;
            if ((v & (1L << 19)) != 0) {
                long cfsr = 0, hfsr = 0, dfsr = 0, bfar = 0;
                try { cfsr = readMem32(0xE000ED28) & 0xFFFFFFFFL; } catch (Exception ignored) {}
                try { hfsr = readMem32(0xE000ED2C) & 0xFFFFFFFFL; } catch (Exception ignored) {}
                try { dfsr = readDfsr(); } catch (Exception ignored) {}
                try { bfar = readMem32(0xE000ED38) & 0xFFFFFFFFL; } catch (Exception ignored) {}
                throw new IOException(String.format(
                        I18n.t("CPU 进入 LOCKUP 状态 (DHCSR=0x%08X CFSR=0x%08X HFSR=0x%08X DFSR=0x%08X BFAR=0x%08X)"),
                        v, cfsr, hfsr, dfsr, bfar));
            }
            try { Thread.sleep(1); } catch (InterruptedException ignored) {}
        }
        throw new IOException(I18n.t("等待算法执行超时 (") + timeoutMs + " ms)");
    }

    private void waitRegReady() throws IOException {
        for (int i = 0; i < 100; i++) {
            long v = readDhcsr();
            if ((v & (1L << 16)) != 0) return; // S_REGRDY
            try { Thread.sleep(1); } catch (InterruptedException ignored) {}
        }
        throw new IOException(I18n.t("核心寄存器传输未就绪"));
    }

    public long readCoreReg(int sel) throws IOException {
        writeMem32(DCRSR, sel & 0x1F);
        waitRegReady();
        return readMem32(DCRDR) & 0xFFFFFFFFL;
    }

    public void writeCoreReg(int sel, long value) throws IOException {
        writeMem32(DCRDR, (int) value);
        writeMem32(DCRSR, (sel & 0x1F) | 0x00010000); // REGWnR = 1 写
        waitRegReady();
    }

    public void systemReset() throws IOException {
        writeMem32(AIRCR, 0x05FA0004); // VECTKEY | SYSRESETREQ
    }

    public long readDfsr() throws IOException {
        return readMem32(DFSR) & 0xFFFFFFFFL;
    }

    public void clearDfsr() throws IOException {
        writeMem32(DFSR, 0x0000001F);
    }
}