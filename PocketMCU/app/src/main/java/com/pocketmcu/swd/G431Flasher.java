package com.pocketmcu.swd;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * STM32G431RBT6（蓝桥杯 CT117E-M4）SWD 烧录器：
 *   1. CMSIS-DAP 连接 SWD，读 DPIDR，给调试域上电；
 *   2. 暂停内核（DHCSR），把 Keil FLM 算法（STM32G4xx_128.FLM 的平铺镜像）写入 SRAM；
 *   3. 依次调用算法 Init → EraseSector(2KB 扇区) → ProgramPage(2KB 页) → 读回校验 → UnInit；
 *   4. 复位内核运行新固件。
 *
 * 算法参数由 STM32G4xx_128.FLM 推导（与 pyOCD get_pyocd_flash_algo 一致）：
 *   RAM 0x20000000..0x20008000；载荷 0x12A8 字节 + 4 字节头 bkpt/b 共 4780 字节
 *   load_address = 0x20006D54，buffer1 = 0x20006550，栈顶 = 0x20005D50，static_base = 0x20006F54
 *   符号偏移：Init 0x01, UnInit 0x59, EraseSector 0xCB, ProgramPage 0x16F
 */
public class G431Flasher {

    private static final String TAG = "PocketMCU";

    public static final int FLASH_BASE = 0x08000000;
    public static final int FLASH_SIZE = 0x20000;   // 128 KB
    public static final int SECTOR_SIZE = 0x800;    // 2 KB / 页（扇区）
    public static final int PROGRAM_CHUNK = 0x800;  // 每次 ProgramPage 2048 字节

    private static final int ALGO_LOAD = 0x20006D54;
    private static final int BUF1 = 0x20006550;
    private static final int STACK_TOP = 0x20005D50;
    // 注意：FLM 的 EraseSector 用 `r0 = r9 + 4; r0 = [r0]` 读「第二 Bank 起始地址」(0x08040000) 做比较，
    // 该值就存在 0x20006F54，所以 r9(sb) 必须是 0x20006F50。以前写成 0x20006F54 会读到 0，
    // 地址 0x08000000 被误判为 Bank2 → 置 BKER 位擦除 → 硬件报错 → 返回码 1。
    private static final int STATIC_BASE = 0x20006F50;

    private static final int PC_INIT = 0x20006D59;
    private static final int PC_UNINIT = 0x20006DB1;
    private static final int PC_ERASE_SECTOR = 0x20006E23;
    private static final int PC_PROGRAM_PAGE = 0x20006EC7;

    private static final int ALGO_MAGIC_HEADER = 0xE7FDBE00; // bkpt #0; b .-2

    public interface Listener {
        void log(String line);
        void stage(String name, int done, int total);
        boolean cancelled();
    }

    private final Context ctx;
    private final SwdTarget t;
    private final Listener l;
    private long lastDpidr;

    private G431Flasher(Context ctx, SwdTarget t, Listener l) {
        this.ctx = ctx;
        this.t = t;
        this.l = l;
    }

    private void checkCancel() throws IOException {
        if (l.cancelled()) throw new IOException(I18n.t("已取消"));
    }

    /**
     * 烧录 image（从 0x08000000 开始的连续二进制）到 STM32G431。
     */
    public static void flash(Context ctx, UsbManager um, UsbDevice dev, byte[] image, Listener l) throws Exception {
        if (image == null || image.length == 0) throw new IOException(I18n.t("镜像为空"));
        if (image.length > FLASH_SIZE) throw new IOException(I18n.t("镜像 ") + image.length + I18n.t(" 字节超过芯片 Flash 容量 128 KB"));
        l.log(I18n.t("打开 CMSIS-DAP 设备: ") + safeName(dev));
        CmsisDap dap = CmsisDap.open(um, dev);
        try {
            dap.disconnect();
            String fw = safeInfo(dap, 0x04);
            String prod = safeInfo(dap, 0x02);
            int caps = -1;
            try { caps = dap.infoInt(0xF0); } catch (Exception ignored) {}
            l.log(I18n.t("调试器: ") + (prod.isEmpty() ? I18n.t("(未知)") : prod) + I18n.t("  固件: ") + (fw.isEmpty() ? I18n.t("(未知)") : fw)
                    + (caps >= 0 ? String.format("  capabilities=0x%02X", caps) : ""));
            if (caps >= 0 && (caps & 0x01) == 0) {
                l.log(I18n.t("警告: 调试器未声明支持 SWD，仍尝试连接"));
            }

            SwdTarget t = new SwdTarget(dap);
            G431Flasher f = new G431Flasher(ctx, t, l);
            f.connectSwd(true);
            try {
                f.program(image);
            } catch (IOException se) {
                String msg = se.getMessage() == null ? "" : se.getMessage();
                if (!msg.contains("LOCKUP")) throw se;
                l.log(I18n.t("检测到内核 LOCKUP，硬件复位并重建 SWD 会话后重试一次…"));
                f.resetAndReconnect();
                f.program(image);
            } finally {
                try { dap.disconnect(); } catch (Exception ignored) {}
            }
        } finally {
            dap.close();
        }
    }

    /** 只读探测的结果：不改芯片状态、不擦写。 */
    public static final class Probe {
        public boolean ok;          // 探测流程本身是否成功
        public String error;
        public String dapName = "";
        public long dpidr;
        public int devId = -1;      // DBGMCU_IDCODE 低 12 位
        public String chipName;     // 型号名，未知为 null
        public int flashKb = -1;    // Flash 容量（KB），读不到为 -1
        public boolean match;       // 是否就是 G431
        public boolean hseTested;   // 是否做了外部晶振起振检测
        public boolean hseOk;       // 外部 24MHz 晶振能否起振（HSERDY 是否在超时内变 1）
        public int hseMs = -1;      // 起振耗时（ms）
    }

    /**
     * 只连接、读芯片 ID，不 halt、不擦写。用于烧录前的“检测板子”环节。
     * 探测失败（接线/权限/驱动问题）时 {@code ok=false}，由调用方决定是否继续。
     */
    public static Probe probe(Context ctx, UsbManager um, UsbDevice dev, Listener l) {
        Probe p = new Probe();
        p.dapName = safeName(dev);
        CmsisDap dap = null;
        try {
            dap = CmsisDap.open(um, dev);
            dap.disconnect();
            SwdTarget t = new SwdTarget(dap);
            G431Flasher f = new G431Flasher(ctx, t, l);
            f.connectSwd(false);
            p.dpidr = f.lastDpidr;

            // DBGMCU_IDCODE：0xE0042000，低 12 位 = DEV_ID
            int idcode = readIdcodeTrying(t, f, 0);

            // PPB 里的 CPUID 走的是内核总线，与 DBGMCU（APB）是两条路，用来区分“总线全不通”还是“外设时钟没开”
            try {
                l.log(String.format(I18n.t("CPUID=0x%08X（Cortex-M4 应为 0x410FC241）"), t.readMem32(0xE000ED00)));
            } catch (Throwable e2) {
                l.log(I18n.t("读 CPUID 也失败：") + e2.getMessage());
            }
            p.devId = idcode & 0x0FFF;
            p.chipName = com.pocketmcu.diag.Preflight.ChipIds.name(p.devId);
            p.match = (p.devId == com.pocketmcu.diag.Preflight.ChipIds.G431);
            l.log(String.format("IDCODE=0x%08X → DEV_ID=0x%03X %s",
                    idcode, p.devId, p.chipName == null ? I18n.t("(未知型号)") : p.chipName));

            // Flash 容量寄存器（G4：0x1FFF75E0，单位 KB）
            try {
                int fs = t.readMem32(0x1FFF75E0) & 0xFFFF;
                if (fs > 0 && fs <= 2048) p.flashKb = fs;
            } catch (Exception ignored) {}
            if (p.flashKb > 0) l.log(I18n.t("Flash 容量寄存器：") + p.flashKb + " KB");

            // 外部晶振检测：核心默认时钟用的是内部 HSI16，HSE 从未打开，直接读 RCC_CR 说明不了问题。
            // 这里通过 SWD 直接置 HSEON=1（HSEBYP=0，板上是无源 24MHz 晶振），轮询 HSERDY（bit17）看是否起振，
            // 测完把 RCC_CR 写回原值（随后还会复位一次，芯片状态不受影响）。
            try {
                final int RCC_CR = 0x40021000;
                final int RCC_CFGR = 0x40021008;
                final int RCC_PLLCFGR = 0x4002100C;
                int orig = t.readMem32(RCC_CR);

                // 顺便报告一下当前固件用的时钟源（SWS: 0=HSI16 1=HSE 2=PLL）
                try {
                    int cfgr = t.readMem32(RCC_CFGR);
                    int sws = (cfgr >> 2) & 0x3;
                    String cur;
                    if (sws == 0) cur = "HSI16";
                    else if (sws == 1) cur = "HSE";
                    else if (sws == 2) cur = ((t.readMem32(RCC_PLLCFGR) & 0x1) != 0) ? "PLL(HSE)" : "PLL(HSI16)";
                    else cur = I18n.t("未知");
                    l.log(I18n.t("当前固件时钟源：") + cur);
                } catch (Throwable ignored) {}

                t.writeMem32(RCC_CR, (orig | (1 << 16)) & ~(1 << 18)); // HSEON=1, HSEBYP=0
                long t0 = System.nanoTime();
                boolean ready = false;
                for (int i = 0; i < 80; i++) {            // 最多约 160ms（每次读 + 2ms）
                    int cr = t.readMem32(RCC_CR);
                    if ((cr & (1 << 17)) != 0) { ready = true; break; }
                    try { Thread.sleep(2); } catch (InterruptedException ignored) {}
                }
                p.hseMs = (int) ((System.nanoTime() - t0) / 1_000_000L);
                p.hseTested = true;
                p.hseOk = ready;
                try { t.writeMem32(RCC_CR, orig); } catch (Throwable ignored) {} // 恢复
                if (ready) {
                    l.log(String.format(I18n.t("✓ 外部晶振 24MHz：已起振（HSERDY=1，约 %d ms）"), p.hseMs));
                } else {
                    l.log(String.format(I18n.t("✗ 外部晶振 24MHz：%d ms 内未起振（HSERDY 一直为 0，可能板上无外部晶振或晶振故障）"), p.hseMs));
                }
            } catch (Throwable e) {
                l.log(I18n.t("外部晶振检测失败（不影响识别）: ") + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
            p.ok = true;
            // 探测期间内核是「复位向量处暂停」的；探测完撤掉调试使能并复位，让芯片照常跑
            try { f.releaseDebug(); t.systemReset(); } catch (Throwable ignored) {}
        } catch (Throwable e) {
            p.ok = false;
            p.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            if (dap != null) {
                // 一定先 DAP_Disconnect 再关：否则固件会停在「SWD 已连接」，下次连 DAP_Info 都不回
                try { dap.disconnect(); } catch (Throwable ignored) {}
                try { dap.close(); } catch (Throwable ignored) {}
            }
        }
        return p;
    }

    /**
     * 读 DBGMCU_IDCODE，逐级换策略：
     * 1) 换 CSW 组合（有的 DAPLink 只认其中一种）；
     * 2) 复位目标 + 100kHz 重连后再试一轮。
     */
    private static int readIdcodeTrying(SwdTarget t, G431Flasher f, int startClockHint) throws IOException {
        long[] cswList = {0x23000052L, 0x03000012L, 0x00000012L, 0x23000012L};
        IOException last = null;
        for (long csw : cswList) {
            try {
                t.setCsw(csw);
                int v = t.readMem32(0xE0042000);
                if (v != 0 && v != -1) {
                    f.l.log(String.format(I18n.t("CSW=0x%08X 可用，IDCODE=0x%08X"), csw, v));
                    return v;
                }
                last = new IOException(I18n.t("读到无效值 0x") + Integer.toHexString(v));
            } catch (IOException e) {
                last = e;
                f.l.log(String.format(I18n.t("CSW=0x%08X 读取失败：%s"), csw, e.getMessage()));
            }
        }
        f.l.log(I18n.t("几种 CSW 都读不到，尝试复位目标并用 100kHz 重连…"));
        try {
            f.resetAndReconnect();
        } catch (IOException re) {
            throw new IOException(I18n.t("复位后仍无法访问（") + re.getMessage() + I18n.t("），原因：") + (last == null ? I18n.t("未知") : last.getMessage()));
        }
        for (long csw : cswList) {
            try {
                t.setCsw(csw);
                int v = t.readMem32(0xE0042000);
                if (v != 0 && v != -1) {
                    f.l.log(String.format(I18n.t("复位后 CSW=0x%08X 可用，IDCODE=0x%08X"), csw, v));
                    return v;
                }
            } catch (IOException ignored) {}
        }
        throw new IOException(last == null ? I18n.t("SWD 传输持续 WAIT") : last.getMessage());
    }

    private static String safeName(UsbDevice d) {
        String n = null;
        try { n = d.getProductName(); } catch (Exception ignored) {}
        return n != null ? n : String.format("VID=%04X PID=%04X", d.getVendorId(), d.getProductId());
    }

    private static String safeInfo(CmsisDap dap, int id) {
        try { return dap.infoString(id); } catch (Exception e) { return ""; }
    }

    // ====================== 连接与初始化 ======================

    private void connectSwd(boolean haltCore) throws IOException {
        try {
            connectSwdInner(haltCore);
        } catch (IOException e) {
            try { t.getDap().disconnect(); } catch (Throwable ignored) {}
            throw e;
        }
    }


    /** 建立 SWD 会话：连接 → 时钟 → 拉低 NRST → 线复位序列 → power-up → AP 检查 → CSW → 置 DHCSR.C_DEBUGEN → 释放 NRST。 */
    private void establish(int clockHz) throws IOException {
        t.getDap().connect(1); // SWD
        // 廉价 DAPLink 在 1MHz 下访问 AP 常出 WAIT，连接阶段用低速，进了内核再提速
        t.getDap().swjClock(clockHz);
        t.getDap().transferConfigure(4, 800, 20);

        // 关键：先用 DAP_SWJ_Pins 把目标 NRST 拉低（复位保持），在复位状态下访问调试口。
        // 该板载 DAPLink + STM32G431 组合实测：若不在「复位保持」时先置 DHCSR.C_DEBUGEN，
        // 之后所有内存/总线访问（读 IDCODE、写 Flash…）都会一直返回 WAIT。
        boolean resetHeld = false;
        try {
            try {
                t.getDap().holdReset(true);
                resetHeld = true;
                l.log(I18n.t("已拉低 NRST（复位保持），开始建立 SWD 会话…"));
            } catch (IOException e) {
                l.log(I18n.t("警告: 拉低 NRST 失败（继续尝试）：") + e.getMessage());
            }

            // 线复位 + JTAG-to-SWD 切换序列（与 pyOCD 一致）
            byte[] ones = new byte[7];
            java.util.Arrays.fill(ones, (byte) 0xFF);
            t.getDap().swjSequence(51, ones);
            t.getDap().swjSequence(16, new byte[]{(byte) 0x9E, (byte) 0xE7});
            t.getDap().swjSequence(51, ones);
            t.getDap().swjSequence(8, new byte[]{0x00});

            long dpidr = 0;
            for (int i = 0; i < 3; i++) {
                try {
                    dpidr = t.dpRead(SwdTarget.DP_IDR);
                } catch (IOException e) {
                    dpidr = 0;
                }
                if (dpidr != 0 && dpidr != 0xFFFFFFFFL) break;
                try { Thread.sleep(30); } catch (InterruptedException ignored) {}
                t.getDap().swjSequence(51, ones);
                t.getDap().swjSequence(16, new byte[]{(byte) 0x9E, (byte) 0xE7});
                t.getDap().swjSequence(51, ones);
                t.getDap().swjSequence(8, new byte[]{0x00});
            }
            if (dpidr == 0 || dpidr == 0xFFFFFFFFL) {
                throw new IOException(I18n.t("SWD 无应答（DPIDR=") + Long.toHexString(dpidr) + I18n.t("）。请检查：\n")
                        + I18n.t("1) 用 CN2（USB Type-B）口连接手机 OTG；\n")
                        + I18n.t("2) 板上 J6/J7/J8 跳线接通（NRST/SWCLK/SWDIO 直连）；\n")
                        + I18n.t("3) 开发板已上电、芯片未处于复位或读保护状态。"));
            }
            lastDpidr = dpidr;
            l.log(String.format(I18n.t("SWD 已连接，DPIDR=0x%08X"), dpidr));

            t.dpWrite(SwdTarget.DP_ABORT, 0x1EL);       // 清 sticky error
            t.dpWrite(SwdTarget.DP_CTRL_STAT, 0x50000000L); // CSYSPWRUPREQ | CDBGPWRUPREQ
            long cs = 0;
            for (int i = 0; i < 50; i++) {
                cs = t.dpRead(SwdTarget.DP_CTRL_STAT);
                if ((cs & 0x80000000L) != 0 && (cs & 0x20000000L) != 0) break;
                try { Thread.sleep(5); } catch (InterruptedException ignored) {}
            }
            if ((cs & 0x80000000L) == 0 || (cs & 0x20000000L) == 0) {
                if ((cs & 0x20) != 0) { // STICKYERR
                    t.clearErrors();
                    throw new IOException(I18n.t("调试域上电被拒绝 (CTRL/STAT=0x") + Long.toHexString(cs) + I18n.t(")，芯片可能启用了读保护 (RDP)"));
                }
                l.log(I18n.t("警告: CTRL/STAT 上电应答位未全部置位: 0x") + Long.toHexString(cs));
            }

            // MEM-AP 检查
            t.selectAp(0, SwdTarget.AP_IDR);
            long apIdr = t.apRead(SwdTarget.AP_IDR);
            l.log(String.format("MEM-AP IDR=0x%08X", apIdr));
            if (apIdr == 0 || apIdr == 0xFFFFFFFFL) {
                // 某些适配器 AP 读是 posted，读 RDBUFF 重试
                long rdb = t.dpRead(SwdTarget.DP_RDBUFF);
                l.log(String.format(I18n.t("重试读取 AP（RDBUFF=0x%08X）"), rdb));
                apIdr = t.apRead(SwdTarget.AP_IDR);
                if (apIdr == 0 || apIdr == 0xFFFFFFFFL) throw new IOException(I18n.t("无法访问 MEM-AP（AP IDR 无效）"));
            }
            t.selectAp(0, SwdTarget.AP_CSW);
            t.apWrite(SwdTarget.AP_CSW, SwdTarget.CSW_VALUE);
            long csw = t.apRead(SwdTarget.AP_CSW);
            l.log(String.format("CSW=0x%08X", csw));

            // 关键一步：复位保持期间写 DHCSR = 0xA05F0003（DBGKEY | C_DEBUGEN | C_HALT）。
            if (resetHeld) {
                try {
                    t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
                    long dh = t.readDhcsr();
                    l.log(String.format(I18n.t("复位保持中写 DHCSR=0xA05F0003 → 0x%08X"), dh));
                } catch (IOException e) {
                    l.log(I18n.t("警告: 复位保持中写 DHCSR 失败：") + e.getMessage());
                }
                // 仅靠上面的 C_HALT 不够：复位保持期间 C_HALT 会被内核复位清掉（读回 0x02010001 的 bit1=0），
                // 释放 NRST 后内核会先跑 150ms 的旧 Flash 程序，旧程序若跑飞/LOCKUP，后面一 resume 就是
                // 「CPU 进入 LOCKUP 状态」。这里置 DEMCR.VC_CORERESET（bit0）：复位一释放，
                // 内核在取第一条指令之前就被向量捕获停住 —— 和 Keil/pyOCD 的 "reset and halt" 一个原理。
                try {
                    t.writeMem32(SwdTarget.DEMCR, 0x00000001);
                    l.log(I18n.t("已置 DEMCR.VC_CORERESET（复位释放后停在内核复位向量，不执行 Flash 里的旧程序）"));
                } catch (IOException e) {
                    l.log(I18n.t("警告: 置 VC_CORERESET 失败：") + e.getMessage());
                }
            }
        } finally {
            if (resetHeld) {
                try {
                    t.getDap().holdReset(false);
                    l.log(I18n.t("已释放 NRST"));
                } catch (Throwable e) {
                    l.log(I18n.t("释放 NRST 失败：") + e.getMessage());
                }
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                // 确认内核确实被向量捕获停住，然后撤掉 VC_CORERESET、清 DFSR.VCATCH，转入正常 halt 状态
                try {
                    long dh = t.readDhcsr();
                    boolean halted = (dh & (1L << 17)) != 0;
                    l.log(String.format(I18n.t("复位释放后 DHCSR=0x%08X（S_HALT=%d, S_LOCKUP=%d）"),
                            dh, halted ? 1 : 0, (dh & (1L << 19)) != 0 ? 1 : 0));
                    t.writeMem32(SwdTarget.DEMCR, 0x00000000);
                    t.writeMem32(SwdTarget.DFSR, 0x0000001F);
                    t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
                } catch (Throwable e) {
                    l.log(I18n.t("清理 VC_CORERESET 失败：") + e.getMessage());
                }
            }
        }
    }

    /**
     * 目标可能停在低功耗/异常状态（AP 访问一直 WAIT）：复位目标并用 100kHz 重建会话。
     */
    public void resetAndReconnect() throws IOException {
        try { t.getDap().disconnect(); } catch (Throwable ignored) {}
        try { t.getDap().resetTarget(); } catch (Throwable e) { l.log(I18n.t("复位目标失败：") + e.getMessage()); }
        try { Thread.sleep(200); } catch (InterruptedException ignored) {}
        establish(100_000);
        try { t.getDap().swjClock(1_000_000); } catch (Exception ignored) {}
    }

    /** 退出调试：清 C_DEBUGEN/C_HALT，让内核正常跑。 */
    private void releaseDebug() {
        try { t.writeMem32(SwdTarget.DHCSR, 0xA05F0000); } catch (Throwable ignored) {}
    }

    private void connectSwdInner(boolean haltCore) throws IOException {
        l.log(I18n.t("连接 SWD 目标…"));
        l.stage(I18n.t("连接目标"), 0, 0);
        establish(300_000);

        try { t.getDap().swjClock(1_000_000); } catch (Exception ignored) {}
        if (!haltCore) {
            // 只探测不改状态：读一下 CPUID 就够判断芯片了
            try {
                long cpuid = t.readMem32(0xE000ED00) & 0xFFFFFFFFL;
                l.log(String.format("CPUID=0x%08X", cpuid));
            } catch (Exception ignored) {}
            return;
        }

        // 让内核暂停
        try {
            t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
        } catch (IOException e) {
            throw new IOException(I18n.t("无法写内核调试寄存器（DHCSR）：") + e.getMessage()
                    + I18n.t("。请确认芯片型号为 STM32G431 且未开启读保护。"));
        }
        boolean halted = false;
        for (int i = 0; i < 50; i++) {
            long v = t.readDhcsr();
            if ((v & (1L << 17)) != 0) { halted = true; break; } // S_HALT
            try { Thread.sleep(2); } catch (InterruptedException ignored) {}
        }
        if (!halted) throw new IOException(I18n.t("内核未能进入暂停状态 DHCSR=0x") + Long.toHexString(t.readDhcsr()));
        l.log(String.format(I18n.t("内核已暂停，DHCSR=0x%08X"), t.readDhcsr()));
        // 读 CPUID 确认是 Cortex-M4
        try {
            long cpuid = t.readMem32(0xE000ED00) & 0xFFFFFFFFL;
            l.log(String.format(I18n.t("CPUID=0x%08X（Cortex-M4 应为 0x410FC241）"), cpuid));
        } catch (Exception ignored) {}

        // 内核已暂停，尝试把 SWD 时钟从 1 MHz 提到 4 MHz（失败自动退回 1 MHz）
        long hz = t.boostClock();
        l.log(I18n.t("SWD 时钟: ") + (hz / 1_000_000) + " MHz");
    }

    // ====================== 烧录主流程 ======================

    private void program(byte[] image) throws IOException {
        checkCancel();
        loadAlgorithm();

        // Init：给内核寄存器铺好静态参数（与 pyOCD _call_function(init=True) 对应）
        t.writeCoreReg(SwdTarget.REG_SP, STACK_TOP);
        t.writeCoreReg(SwdTarget.REG_XPSR, 0x01000000L);
        t.writeCoreReg(SwdTarget.REG_R9, STATIC_BASE);

        l.log(I18n.t("初始化 Flash 算法…"));
        int r = callAlgo(true, PC_INIT, FLASH_BASE, 0, 1 /* ERASE */, 0, 5000);
        if (r != 0) throw new IOException(I18n.t("Flash 算法 Init 失败，返回码 ") + r);
        l.log(I18n.t("Flash 算法 Init 成功"));

        // 扇区大小 2KB；只擦除镜像覆盖的扇区
        int imgLen = image.length;
        int sectors = (imgLen + SECTOR_SIZE - 1) / SECTOR_SIZE;
        l.log(I18n.t("擦除 Flash（") + sectors + I18n.t(" 个扇区，") + (sectors * SECTOR_SIZE / 1024) + I18n.t(" KB）…"));
        for (int i = 0; i < sectors; i++) {
            checkCancel();
            int addr = FLASH_BASE + i * SECTOR_SIZE;
            r = callAlgo(false, PC_ERASE_SECTOR, addr, 0, 1, 0, 8000);
            if (r != 0) {
                try {
                    l.log(String.format(I18n.t("诊断: FLASH_SR=0x%08X FLASH_CR=0x%08X FLASH_OPTR=0x%08X"),
                            t.readMem32(0x40022010), t.readMem32(0x40022014), t.readMem32(0x40022020)));
                } catch (Exception ignored) {}
                throw new IOException(String.format(I18n.t("擦除扇区 0x%08X 失败，返回码 %d"), addr, r));
            }
            l.stage(I18n.t("擦除 Flash"), (i + 1) * SECTOR_SIZE, sectors * SECTOR_SIZE);
        }

        // 逐页写入（每页 2KB，尾部补 0xFF）
        byte[] page = new byte[PROGRAM_CHUNK];
        int pages = sectors;
        l.log(I18n.t("写入 Flash（") + pages + I18n.t(" 页）…"));
        for (int i = 0; i < pages; i++) {
            checkCancel();
            int off = i * PROGRAM_CHUNK;
            int len = Math.min(PROGRAM_CHUNK, imgLen - off);
            java.util.Arrays.fill(page, (byte) 0xFF);
            System.arraycopy(image, off, page, 0, len);
            t.writeMemBytes(BUF1, page, 0, PROGRAM_CHUNK);
            r = callAlgo(false, PC_PROGRAM_PAGE, FLASH_BASE + off, PROGRAM_CHUNK, BUF1, 0, 15000);
            if (r != 0) {
                try {
                    l.log(String.format(I18n.t("诊断: FLASH_SR=0x%08X FLASH_CR=0x%08X FLASH_OPTR=0x%08X"),
                            t.readMem32(0x40022010), t.readMem32(0x40022014), t.readMem32(0x40022020)));
                } catch (Exception ignored) {}
                throw new IOException(String.format(I18n.t("写入页 0x%08X 失败，返回码 %d"), FLASH_BASE + off, r));
            }
            l.stage(I18n.t("写入 Flash"), (i + 1) * PROGRAM_CHUNK, pages * PROGRAM_CHUNK);
        }

        // 读回校验
        l.log(I18n.t("读回校验…"));
        int words = (imgLen + 3) / 4;
        int done = 0;
        for (int w = 0; w < words; w += 1024) {
            checkCancel();
            int n = Math.min(1024, words - w);
            int[] got = t.readMem32(FLASH_BASE + w * 4, n);
            for (int k = 0; k < n; k++) {
                int idx = (w + k) * 4;
                int expect = 0xFFFFFFFF;
                if (idx + 4 <= imgLen) {
                    expect = (image[idx] & 0xFF) | ((image[idx + 1] & 0xFF) << 8)
                            | ((image[idx + 2] & 0xFF) << 16) | ((image[idx + 3] & 0xFF) << 24);
                } else {
                    expect = 0xFFFFFFFF;
                    for (int b = 0; b < 4; b++) {
                        if (idx + b < imgLen) {
                            expect &= ~(0xFF << (b * 8));
                            expect |= (image[idx + b] & 0xFF) << (b * 8);
                        }
                    }
                }
                if (got[k] != expect) {
                    throw new IOException(String.format(I18n.t("校验失败 @0x%08X：期望 0x%08X 读到 0x%08X"),
                            FLASH_BASE + idx, expect, got[k]));
                }
            }
            done += n * 4;
            l.stage(I18n.t("校验"), Math.min(done, imgLen), imgLen);
        }
        l.log(I18n.t("校验通过（") + imgLen + I18n.t(" 字节一致）"));

        // UnInit
        try {
            callAlgo(false, PC_UNINIT, FLASH_BASE, 0, 1, 0, 5000);
        } catch (IOException e) {
            l.log(I18n.t("UnInit 警告: ") + e.getMessage());
        }

        // 复位运行：先撤掉调试使能（C_DEBUGEN/C_HALT=0），再做硬件复位，
        // 这样内核从复位向量开始「自由运行」新固件，不会停在调试状态里不动。
        l.log(I18n.t("复位芯片，运行新程序…"));
        releaseDebug();
        try {
            t.systemReset();
        } catch (IOException e) {
            l.log(I18n.t("SYSRESETREQ 警告: ") + e.getMessage());
        }
        try { Thread.sleep(150); } catch (InterruptedException ignored) {}
        try {
            long dh = t.readDhcsr();
            l.log(String.format(I18n.t("复位后 DHCSR=0x%08X（C_DEBUGEN=%d, S_HALT=%d, S_LOCKUP=%d）"),
                    dh, (int) (dh & 1), (dh & (1L << 17)) != 0 ? 1 : 0, (dh & (1L << 19)) != 0 ? 1 : 0));
        } catch (Throwable ignored) {}
        l.log(I18n.t("烧录完成"));
    }

    /** 把 FLM 镜像写入内核 SRAM 并校验。 */
    private void loadAlgorithm() throws IOException {
        byte[] flm;
        try (InputStream in = ctx.getAssets().open("flm/stm32g4xx_128.bin");
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            flm = bos.toByteArray();
        }
        if ((flm.length & 3) != 0) throw new IOException(I18n.t("FLM 镜像长度异常"));
        int total = 4 + flm.length;
        int words = total / 4;
        int[] data = new int[words];
        data[0] = ALGO_MAGIC_HEADER;
        for (int i = 0; i < flm.length / 4; i++) {
            int o = i * 4;
            data[i + 1] = (flm[o] & 0xFF) | ((flm[o + 1] & 0xFF) << 8)
                    | ((flm[o + 2] & 0xFF) << 16) | ((flm[o + 3] & 0xFF) << 24);
        }
        l.log(String.format(I18n.t("下载 Flash 算法到 SRAM 0x%08X（%d 字节）…"), ALGO_LOAD, total));

        // —— SRAM 读写方式自校准：读要不要补 RDBUFF、一次能批量写几个字 ——
        try {
            l.log(I18n.t("SRAM 自校准: ") + t.calibrate(ALGO_LOAD));
        } catch (IOException e) {
            l.log(I18n.t("SRAM 自校准失败（按默认方式继续）：") + e.getMessage());
        }

        t.writeMem32(ALGO_LOAD, data, words);
        int[] back = t.readMem32(ALGO_LOAD, 2);
        if (back[0] != data[0] || back[1] != data[1]) {
            l.log(String.format(I18n.t("批量写入校验不一致: 读 0x%08X 0x%08X / 期望 0x%08X 0x%08X，改为逐字重写…"),
                    back[0], back[1], data[0], data[1]));
            int saved = t.writeBatch;
            t.writeBatch = 1;
            for (int i = 0; i < words; i++) t.writeMem32(ALGO_LOAD + i * 4, data[i]);
            t.writeBatch = saved;
            back = t.readMem32(ALGO_LOAD, 2);
            if (back[0] != data[0] || back[1] != data[1]) {
                throw new IOException(String.format(I18n.t("SRAM 算法写入校验失败: 0x%08X 0x%08X"), back[0], back[1]));
            }
        }
        int[] tail = t.readMem32(ALGO_LOAD + total - 4, 1);
        if (tail[0] != data[words - 1]) throw new IOException(I18n.t("SRAM 算法尾部校验失败"));
    }

    /**
     * 调用 Flash 算法中的函数：设置 PC/r0..r3/LR → 恢复运行 → 等 bkpt → 读 r0。
     * @param init true 时保留已设置的 SP/xPSR/r9（Init 调用）
     */
    private int callAlgo(boolean init, int pc, int r0, int r1, int r2, int r3, int timeoutMs) throws IOException {
        t.writeCoreReg(SwdTarget.REG_PC, pc & 0xFFFFFFFFL);
        t.writeCoreReg(SwdTarget.REG_R0, r0 & 0xFFFFFFFFL);
        t.writeCoreReg(SwdTarget.REG_R1, r1 & 0xFFFFFFFFL);
        t.writeCoreReg(SwdTarget.REG_R2, r2 & 0xFFFFFFFFL);
        t.writeCoreReg(SwdTarget.REG_R3, r3 & 0xFFFFFFFFL);
        t.writeCoreReg(SwdTarget.REG_LR, (ALGO_LOAD + 1) & 0xFFFFFFFFL);
        t.clearDfsr();
        t.resume();
        t.waitHalted(timeoutMs);
        long dfsr = t.readDfsr();
        if ((dfsr & 0x1FL) != 0 && (dfsr & 0x2L) == 0) {
            // 不是 BKPT 引起的暂停：HardFault 等异常
            l.log(String.format(I18n.t("警告: 算法暂停原因 DFSR=0x%08X（非断点）"), dfsr));
        }
        long result = t.readCoreReg(SwdTarget.REG_R0);
        return (int) result;
    }
}