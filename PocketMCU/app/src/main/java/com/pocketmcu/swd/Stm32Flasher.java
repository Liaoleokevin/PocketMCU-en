package com.pocketmcu.swd;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 通用 STM32 烧录器（CMSIS-DAP SWD，寄存器级直接操作 Flash，不依赖 FLM 算法）。
 * 覆盖 F0 / F1 / F3 / F4 / G0 / G4 / L0 / L1 家族（F7 只识别不烧录）。
 * 参考：Emirfs/mobile-stm32-programmer（Stm32FlashController / Stm32FlashProfile）与 ST 参考手册。
 * SWD 会话建立流程与 G431Flasher 保持一致（CT117E 实测有效的「复位保持 + VC_CORERESET」方案）。
 */
public final class Stm32Flasher {

    private static final String TAG = "PocketMCU";
    public static final int FLASH_BASE = 0x08000000;

    public interface Listener {
        void log(String line);
        default void stage(String name, int done, int total) {}
        default boolean cancelled() { return false; }
    }

    /** 只读探测结果：不改芯片状态、不擦写。 */
    public static final class Probe {
        public boolean ok;
        public String error;
        public String dapName = "";
        public long dpidr;
        public long cpuid;
        public int devId = -1;
        public String chipName;
        public Stm32Catalog.Family family;
        public int flashKb = -1;
        public String fqbn;
        public boolean flashable;
    }

    // ---------- F0/F1/F3 寄存器（FLASH_R_BASE=0x40022000） ----------
    private static final int F_BASE = 0x40022000;
    private static final int F_KEYR = F_BASE + 0x04, F_SR = F_BASE + 0x0C, F_CR = F_BASE + 0x10, F_AR = F_BASE + 0x14;
    private static final int F_CR_PG = 0x01, F_CR_PER = 0x02, F_CR_STRT = 0x40;
    private static final int F_SR_BSY = 0x01, F_SR_ERR = 0x14, F_SR_EOP = 0x20;

    // ---------- F4 寄存器（FLASH_R_BASE=0x40023C00） ----------
    private static final int S_BASE = 0x40023C00;
    private static final int S_KEYR = S_BASE + 0x04, S_SR = S_BASE + 0x0C, S_CR = S_BASE + 0x10;
    private static final int S_CR_PG = 0x01, S_CR_SER = 0x02, S_CR_PSIZE_X32 = 0x200, S_CR_STRT = 0x10000;
    private static final int S_SR_BSY = 0x10000, S_SR_ERR = 0xF2, S_SR_EOP = 0x01;

    // ---------- G0/G4 寄存器（FLASH_R_BASE=0x40022000） ----------
    private static final int G_KEYR = F_BASE + 0x08, G_SR = F_BASE + 0x10, G_CR = F_BASE + 0x14;
    private static final int G_CR_PG = 0x01, G_CR_PER = 0x02, G_CR_STRT = 0x10000;
    private static final int G_SR_EOP = 0x01, G_SR_ERR = 0x3FA, G_SR_BSY = 0x10000;

    // ---------- L0/L1 寄存器（FLASH_R_BASE=0x40023C00） ----------
    private static final int L_PECR = S_BASE + 0x04, L_PEKEYR = S_BASE + 0x0C, L_PRGKEYR = S_BASE + 0x10, L_SR = S_BASE + 0x18;
    private static final int L_PECR_PELOCK = 0x01, L_PECR_PRGLOCK = 0x02, L_PECR_PROG = 0x08, L_PECR_ERASE = 0x200;
    private static final int L_SR_BSY = 0x01, L_SR_EOP = 0x02, L_SR_ERR = 0x33F00;

    private static final int KEY1 = 0x45670123, KEY2 = 0xCDEF89AB;

    private final SwdTarget t;
    private final Listener l;
    public long lastDpidr;

    private Stm32Flasher(SwdTarget t, Listener l) {
        this.t = t;
        this.l = l;
    }

    private void checkCancel() throws IOException {
        if (l != null && l.cancelled()) throw new IOException(I18n.t("已取消"));
    }

    private static String safeName(UsbDevice d) {
        String n = null;
        try { n = d.getProductName(); } catch (Exception ignored) {}
        return n != null ? n : String.format("VID=%04X PID=%04X", d.getVendorId(), d.getProductId());
    }

    private static String safeInfo(CmsisDap dap, int id) {
        try { return dap.infoString(id); } catch (Exception e) { return ""; }
    }

    // ====================== 探测 ======================

    public static Probe probe(Context ctx, UsbManager um, UsbDevice dev, Listener l) {
        Probe p = new Probe();
        p.dapName = safeName(dev);
        CmsisDap dap = null;
        try {
            dap = CmsisDap.open(um, dev);
            dap.disconnect();
            SwdTarget t = new SwdTarget(dap);
            Stm32Flasher f = new Stm32Flasher(t, l);
            f.connectSwd(false);
            p.dpidr = f.lastDpidr;

            try {
                p.cpuid = t.readMem32(0xE000ED00) & 0xFFFFFFFFL;
                l.log(String.format("CPUID=0x%08X", p.cpuid));
            } catch (Throwable e) {
                l.log(I18n.t("读 CPUID 失败：") + e.getMessage());
            }
            int idcode = f.readIdcode();
            p.devId = idcode & 0x0FFF;
            Stm32Catalog.Profile prof = Stm32Catalog.find(p.devId);
            if (prof != null) {
                p.chipName = prof.name; p.family = prof.family;
                p.fqbn = prof.fqbn; p.flashable = prof.flashable;
            } else {
                String n = Stm32Catalog.name(p.devId);
                p.chipName = n != null ? n : String.format(I18n.t("未知芯片（DEV_ID=0x%03X）"), p.devId);
                p.family = Stm32Catalog.Family.UNSUPPORTED;
            }
            l.log(String.format("IDCODE=0x%08X → DEV_ID=0x%03X %s", idcode, p.devId, p.chipName));
            if (prof != null) {
                p.flashKb = f.readFlashKb(prof);
                if (p.flashKb > 0) l.log(I18n.t("Flash 容量寄存器：") + p.flashKb + " KB");
            }
            p.ok = true;
            try { f.releaseDebug(); t.systemReset(); } catch (Throwable ignored) {}
        } catch (Throwable e) {
            p.ok = false;
            p.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            if (dap != null) {
                try { dap.disconnect(); } catch (Throwable ignored) {}
                try { dap.close(); } catch (Throwable ignored) {}
            }
        }
        return p;
    }

    private int readIdcode() throws IOException {
        // F1/F3/F4/G0/G4: DBGMCU_IDCODE @ 0xE0042000；F0/L0/L1: DBGMCU_IDCODE @ 0x40015800
        IOException last = null;
        for (int addr : new int[]{0xE0042000, 0x40015800}) {
            try {
                t.clearErrors();
                int v = t.readMem32(addr);
                int devId = v & 0xFFF;
                if (v != 0 && v != -1 && devId != 0 && devId != 0xFFF) {
                    return v;
                }
            } catch (IOException e) {
                last = e;
                try { t.clearErrors(); } catch (Exception ignored) {}
            }
        }
        throw new IOException(I18n.t("读不到 DBGMCU_IDCODE") + (last != null ? I18n.t("（") + last.getMessage() + I18n.t("）") : ""));
    }

    private int readFlashKb(Stm32Catalog.Profile prof) {
        if (prof.flashSizeReg == 0) return -1;
        try {
            int base = prof.flashSizeReg & ~3;
            int shift = (prof.flashSizeReg & 3) * 8;
            int v = (t.readMem32(base) >>> shift) & 0xFFFF;
            if (v >= 4 && v <= 4096) return v;
        } catch (Exception ignored) {}
        return -1;
    }

    // ====================== SWD 会话（与 G431Flasher 同流程） ======================

    private void connectSwd(boolean haltCore) throws IOException {
        try {
            establish(300_000);
            try { t.getDap().swjClock(1_000_000); } catch (Exception ignored) {}
            if (!haltCore) return;
            t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
            boolean halted = false;
            for (int i = 0; i < 50; i++) {
                long v = t.readDhcsr();
                if ((v & (1L << 17)) != 0) { halted = true; break; }
                try { Thread.sleep(2); } catch (InterruptedException ignored) {}
            }
            if (!halted) throw new IOException(I18n.t("内核未能进入暂停状态 DHCSR=0x") + Long.toHexString(t.readDhcsr()));
            l.log(String.format(I18n.t("内核已暂停，DHCSR=0x%08X"), t.readDhcsr()));
            long hz = t.boostClock();
            l.log(I18n.t("SWD 时钟: ") + (hz / 1_000_000) + " MHz");
        } catch (IOException e) {
            try { t.getDap().disconnect(); } catch (Throwable ignored) {}
            throw e;
        }
    }

    private void establish(int clockHz) throws IOException {
        t.getDap().connect(1);
        t.getDap().swjClock(clockHz);
        t.getDap().transferConfigure(4, 800, 20);
        boolean resetHeld = false;
        try {
            try {
                t.getDap().holdReset(true);
                resetHeld = true;
                l.log(I18n.t("已拉低 NRST（复位保持），开始建立 SWD 会话…"));
            } catch (IOException e) {
                l.log(I18n.t("警告: 拉低 NRST 失败（继续尝试）：") + e.getMessage());
            }
            byte[] ones = new byte[7];
            Arrays.fill(ones, (byte) 0xFF);
            t.getDap().swjSequence(51, ones);
            t.getDap().swjSequence(16, new byte[]{(byte) 0x9E, (byte) 0xE7});
            t.getDap().swjSequence(51, ones);
            t.getDap().swjSequence(8, new byte[]{0x00});

            long dpidr = 0;
            for (int i = 0; i < 3; i++) {
                try { dpidr = t.dpRead(SwdTarget.DP_IDR); } catch (IOException e) { dpidr = 0; }
                if (dpidr != 0 && dpidr != 0xFFFFFFFFL) break;
                try { Thread.sleep(30); } catch (InterruptedException ignored) {}
                t.getDap().swjSequence(51, ones);
                t.getDap().swjSequence(16, new byte[]{(byte) 0x9E, (byte) 0xE7});
                t.getDap().swjSequence(51, ones);
                t.getDap().swjSequence(8, new byte[]{0x00});
            }
            if (dpidr == 0 || dpidr == 0xFFFFFFFFL) {
                throw new IOException(I18n.t("SWD 无应答（DPIDR=") + Long.toHexString(dpidr) + I18n.t("）。请检查：\n")
                        + I18n.t("1) 调试器（CMSIS-DAP/DAPLink）已通过 OTG 连上手机；\n")
                        + I18n.t("2) SWCLK/SWDIO/GND/NRST 接线可靠；\n")
                        + I18n.t("3) 目标板已上电、芯片未被读保护。"));
            }
            lastDpidr = dpidr;
            l.log(String.format(I18n.t("SWD 已连接，DPIDR=0x%08X"), dpidr));

            t.dpWrite(SwdTarget.DP_ABORT, 0x1EL);
            t.dpWrite(SwdTarget.DP_CTRL_STAT, 0x50000000L);
            long cs = 0;
            for (int i = 0; i < 50; i++) {
                cs = t.dpRead(SwdTarget.DP_CTRL_STAT);
                if ((cs & 0x80000000L) != 0 && (cs & 0x20000000L) != 0) break;
                try { Thread.sleep(5); } catch (InterruptedException ignored) {}
            }
            if ((cs & 0x20) != 0) {
                t.clearErrors();
                throw new IOException(I18n.t("调试域上电被拒绝 (CTRL/STAT=0x") + Long.toHexString(cs) + I18n.t(")，芯片可能启用了读保护 (RDP)"));
            }

            t.selectAp(0, SwdTarget.AP_IDR);
            long apIdr = t.apRead(SwdTarget.AP_IDR);
            if (apIdr == 0 || apIdr == 0xFFFFFFFFL) {
                t.dpRead(SwdTarget.DP_RDBUFF);
                apIdr = t.apRead(SwdTarget.AP_IDR);
                if (apIdr == 0 || apIdr == 0xFFFFFFFFL) throw new IOException(I18n.t("无法访问 MEM-AP（AP IDR 无效）"));
            }
            t.selectAp(0, SwdTarget.AP_CSW);
            t.apWrite(SwdTarget.AP_CSW, SwdTarget.CSW_VALUE);

            if (resetHeld) {
                try {
                    t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
                    long dh = t.readDhcsr();
                    l.log(String.format(I18n.t("复位保持中写 DHCSR=0xA05F0003 → 0x%08X"), dh));
                } catch (IOException e) {
                    l.log(I18n.t("警告: 复位保持中写 DHCSR 失败：") + e.getMessage());
                }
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
                try {
                    t.writeMem32(SwdTarget.DEMCR, 0x00000000);
                    t.writeMem32(SwdTarget.DFSR, 0x0000001F);
                    t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
                } catch (Throwable e) {
                    l.log(I18n.t("清理 VC_CORERESET 失败：") + e.getMessage());
                }
            }
        }
    }

    private void releaseDebug() {
        try { t.writeMem32(SwdTarget.DHCSR, 0xA05F0000); } catch (Throwable ignored) {}
    }

    // ====================== 烧录入口 ======================

    public static void flash(Context ctx, UsbManager um, UsbDevice dev, byte[] image, Listener l) throws Exception {
        if (image == null || image.length == 0) throw new IOException(I18n.t("镜像为空"));
        l.log(I18n.t("打开 CMSIS-DAP 设备: ") + safeName(dev));
        CmsisDap dap = CmsisDap.open(um, dev);
        try {
            dap.disconnect();
            String fw = safeInfo(dap, 0x04);
            String prod = safeInfo(dap, 0x02);
            l.log(I18n.t("调试器: ") + (prod.isEmpty() ? I18n.t("(未知)") : prod) + I18n.t("  固件: ") + (fw.isEmpty() ? I18n.t("(未知)") : fw));
            SwdTarget t = new SwdTarget(dap);
            Stm32Flasher f = new Stm32Flasher(t, l);
            f.connectSwd(true);
            try {
                f.programGeneric(image);
            } catch (IOException se) {
                String msg = se.getMessage() == null ? "" : se.getMessage();
                if (!msg.contains("LOCKUP")) throw se;
                l.log(I18n.t("检测到内核 LOCKUP，硬件复位并重建 SWD 会话后重试一次…"));
                try { t.getDap().disconnect(); } catch (Throwable ignored) {}
                try { t.getDap().resetTarget(); } catch (Throwable ignored) {}
                try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                f.establish(100_000);
                try { t.getDap().swjClock(1_000_000); } catch (Exception ignored) {}
                t.writeMem32(SwdTarget.DHCSR, 0xA05F0003);
                f.programGeneric(image);
            }
        } finally {
            try { dap.disconnect(); } catch (Throwable ignored) {}
            dap.close();
        }
    }

    private void programGeneric(byte[] image) throws IOException {
        checkCancel();
        int idcode = readIdcode();
        int devId = idcode & 0x0FFF;
        Stm32Catalog.Profile prof = Stm32Catalog.find(devId);
        l.log(String.format(I18n.t("目标芯片: IDCODE=0x%08X → DEV_ID=0x%03X %s"), idcode, devId,
                prof != null ? prof.name : String.valueOf(Stm32Catalog.name(devId))));
        if (prof == null) throw new IOException(String.format(I18n.t("不支持的 STM32（DEV_ID=0x%03X），未执行擦写"), devId));
        if (!prof.flashable) throw new IOException(prof.name + I18n.t(" 目前只支持识别，暂不支持烧录，未执行擦写"));
        int flashKb = readFlashKb(prof);
        if (flashKb <= 0) throw new IOException(I18n.t("读不到 Flash 容量寄存器，无法确认容量，未执行擦写"));
        if (image.length > flashKb * 1024) {
            throw new IOException(I18n.t("镜像 ") + image.length + I18n.t(" 字节超过芯片 Flash 容量 ") + flashKb + I18n.t(" KB，未执行擦写"));
        }
        l.log(I18n.t("芯片: ") + prof.name + I18n.t("  家族: ") + prof.family + "  Flash: " + flashKb + I18n.t(" KB  镜像: ") + image.length + I18n.t(" 字节"));

        // 擦除
        List<Integer> eraseAddrs = sectorAddresses(prof, image.length);
        l.log(I18n.t("擦除 Flash（") + eraseAddrs.size() + I18n.t(" 个") + (prof.family == Stm32Catalog.Family.F4 ? I18n.t("扇区") : I18n.t("页")) + I18n.t("）…"));
        unlockFamily(prof);
        try {
            for (int i = 0; i < eraseAddrs.size(); i++) {
                checkCancel();
                eraseOne(prof, eraseAddrs.get(i));
                l.stage(I18n.t("擦除"), i + 1, eraseAddrs.size());
            }
            l.log(I18n.t("擦除完成"));

            // 写入
            int align = (prof.family == Stm32Catalog.Family.G0 || prof.family == Stm32Catalog.Family.G4) ? 8
                    : (prof.family == Stm32Catalog.Family.F0 || prof.family == Stm32Catalog.Family.F1 || prof.family == Stm32Catalog.Family.F3) ? 2 : 4;
            image = padTo(image, align, true);
            programImage(prof, image);

            // 校验
            verifyImage(prof, image);
            l.log(I18n.t("写入并校验通过（") + image.length + I18n.t(" 字节）"));
        } finally {
            lockFamily(prof);
            releaseDebug();
            try { t.systemReset(); } catch (Throwable ignored) {}
        }
    }

    // 补位用 0xFF
    private static byte[] padTo(byte[] data, int align, boolean ff) {
        int rem = data.length % align;
        if (rem == 0) return data;
        byte[] out = Arrays.copyOf(data, data.length + (align - rem));
        Arrays.fill(out, data.length, out.length, (byte) 0xFF);
        return out;
    }

    private List<Integer> sectorAddresses(Stm32Catalog.Profile prof, int len) {
        List<Integer> out = new ArrayList<>();
        switch (prof.family) {
            case F4: {
                int addr = 0;
                int idx = 0;
                while (addr < len) {
                    out.add(FLASH_BASE + addr);
                    int size;
                    if (idx < 4) size = 0x4000;
                    else if (idx == 4) size = 0x10000;
                    else size = 0x20000;
                    addr += size;
                    idx++;
                }
                break;
            }
            default: {
                int page = prof.pageSize;
                for (int addr = 0; addr < len; addr += page) out.add(FLASH_BASE + addr);
            }
        }
        return out;
    }

    // ====================== 家族差异：解锁 / 擦除 / 写入 / 校验 / 上锁 ======================

    private void waitBitClear(int addr, int mask, int timeoutMs) throws IOException {
        waitBitClearAndRead(addr, mask, timeoutMs);
    }

    /** 等 BSY 清零，并返回最后一次读到的状态寄存器值（省掉再读一次 SR 的 2 个 USB 往返）。 */
    private int waitBitClearAndRead(int addr, int mask, int timeoutMs) throws IOException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            int v = t.readMem32(addr);
            if ((v & mask) == 0) return v;
            try { Thread.sleep(1); } catch (InterruptedException ignored) {}
        }
        throw new IOException(String.format(I18n.t("等待 Flash 控制器超时（0x%08X 的 BSY 位未清零）"), addr));
    }

    private void unlockFamily(Stm32Catalog.Profile prof) throws IOException {
        switch (prof.family) {
            case F0: case F1: case F3:
                t.writeMem32(F_KEYR, KEY1);
                t.writeMem32(F_KEYR, KEY2);
                if ((t.readMem32(F_CR) & 0x80) != 0) throw new IOException(I18n.t("Flash 解锁失败（CR.LOCK 仍为 1）"));
                break;
            case F4:
                t.writeMem32(S_KEYR, KEY1);
                t.writeMem32(S_KEYR, KEY2);
                if ((t.readMem32(S_CR) & 0x80000000) != 0) throw new IOException(I18n.t("Flash 解锁失败（CR.LOCK 仍为 1）"));
                break;
            case G0: case G4:
                t.writeMem32(G_KEYR, KEY1);
                t.writeMem32(G_KEYR, KEY2);
                if ((t.readMem32(G_CR) & 0x80000000) != 0) throw new IOException(I18n.t("Flash 解锁失败（CR.LOCK 仍为 1）"));
                break;
            case L0: case L1:
                t.writeMem32(L_PEKEYR, 0x89ABCDEF);
                t.writeMem32(L_PEKEYR, 0x02030405);
                t.writeMem32(L_PRGKEYR, 0x8C9DAEBF);
                t.writeMem32(L_PRGKEYR, 0x13141516);
                int pecr = t.readMem32(L_PECR);
                if ((pecr & (L_PECR_PELOCK | L_PECR_PRGLOCK)) != 0)
                    throw new IOException(I18n.t("Flash 解锁失败（PECR=0x") + Integer.toHexString(pecr) + I18n.t("）"));
                break;
            default:
                throw new IOException(I18n.t("该家族不支持烧录：") + prof.family);
        }
        l.log(I18n.t("Flash 已解锁"));
    }

    private void lockFamily(Stm32Catalog.Profile prof) {
        try {
            switch (prof.family) {
                case F0: case F1: case F3: t.writeMem32(F_CR, t.readMem32(F_CR) | 0x80); break;
                case F4: t.writeMem32(S_CR, t.readMem32(S_CR) | 0x80000000); break;
                case G0: case G4: t.writeMem32(G_CR, t.readMem32(G_CR) | 0x80000000); break;
                case L0: case L1: t.writeMem32(L_PECR, t.readMem32(L_PECR) | (L_PECR_PELOCK | L_PECR_PRGLOCK)); break;
                default: break;
            }
        } catch (Throwable ignored) {}
    }

    private void eraseOne(Stm32Catalog.Profile prof, int addr) throws IOException {
        int off = addr - FLASH_BASE;
        switch (prof.family) {
            case F0: case F1: case F3: {
                t.writeMem32(F_SR, F_SR_EOP | F_SR_ERR);
                t.writeMem32(F_CR, F_CR_PER);
                t.writeMem32(F_AR, addr);
                t.writeMem32(F_CR, F_CR_PER | F_CR_STRT);
                int sr = waitBitClearAndRead(F_SR, F_SR_BSY, 5000);
                t.writeMem32(F_CR, 0);
                t.writeMem32(F_SR, F_SR_EOP | F_SR_ERR);
                if ((sr & F_SR_ERR) != 0) throw new IOException(String.format(I18n.t("擦除失败 @0x%08X（SR=0x%X）"), addr, sr));
                break;
            }
            case F4: {
                int snb = sectorNumberF4(off);
                t.writeMem32(S_SR, S_SR_EOP | S_SR_ERR);
                t.writeMem32(S_CR, S_CR_SER | ((snb << 3) & 0xF8));
                t.writeMem32(S_CR, S_CR_SER | ((snb << 3) & 0xF8) | S_CR_STRT);
                int sr = waitBitClearAndRead(S_SR, S_SR_BSY, 5000);
                t.writeMem32(S_CR, 0);
                t.writeMem32(S_SR, S_SR_EOP | S_SR_ERR);
                if ((sr & S_SR_ERR) != 0) throw new IOException(String.format(I18n.t("擦除扇区 %d 失败 @0x%08X（SR=0x%X）"), snb, addr, sr));
                break;
            }
            case G0: case G4: {
                int pageSize = prof.pageSize;
                int pnb = off / pageSize;
                int mask = prof.family == Stm32Catalog.Family.G0 ? 0x1FF8 : 0x3FF8;
                t.writeMem32(G_SR, G_SR_EOP | G_SR_ERR);
                int cr = G_CR_PER | ((pnb << 3) & mask);
                t.writeMem32(G_CR, cr);
                t.writeMem32(G_CR, cr | G_CR_STRT);
                int sr = waitBitClearAndRead(G_SR, G_SR_BSY, 5000);
                t.writeMem32(G_CR, 0);
                t.writeMem32(G_SR, G_SR_EOP | G_SR_ERR);
                if ((sr & G_SR_ERR) != 0) throw new IOException(String.format(I18n.t("擦除页 %d 失败 @0x%08X（SR=0x%X）"), pnb, addr, sr));
                break;
            }
            case L0: case L1: {
                t.writeMem32(L_SR, L_SR_EOP | L_SR_ERR);
                int pecr = t.readMem32(L_PECR);
                pecr = (pecr & ~(L_PECR_PELOCK | L_PECR_PRGLOCK | L_PECR_ERASE | L_PECR_PROG)) | L_PECR_ERASE | L_PECR_PROG;
                t.writeMem32(L_PECR, pecr);
                t.writeMem32(addr, 0);
                int sr = waitBitClearAndRead(L_SR, L_SR_BSY, 5000);
                int p2 = t.readMem32(L_PECR);
                t.writeMem32(L_PECR, p2 & ~(L_PECR_ERASE | L_PECR_PROG));
                t.writeMem32(L_SR, L_SR_EOP | L_SR_ERR);
                if ((sr & L_SR_ERR) != 0) throw new IOException(String.format(I18n.t("擦除页失败 @0x%08X（SR=0x%X）"), addr, sr));
                break;
            }
            default:
                throw new IOException(I18n.t("该家族不支持擦除：") + prof.family);
        }
    }

    private static int sectorNumberF4(int off) {
        if (off < 0x4000) return 0;
        if (off < 0x8000) return 1;
        if (off < 0xC000) return 2;
        if (off < 0x10000) return 3;
        if (off < 0x20000) return 4;
        return 5 + (off - 0x20000) / 0x20000;
    }

    private void programImage(Stm32Catalog.Profile prof, byte[] image) throws IOException {
        int len = image.length;
        switch (prof.family) {
            case F0: case F1: case F3: {
                l.log(I18n.t("写入 Flash（按半字，") + len + I18n.t(" 字节）…"));
                t.writeMem32(F_CR, F_CR_PG);
                try {
                    for (int off = 0; off < len; off += 2) {
                        checkCancel();
                        int hw = (image[off] & 0xFF) | ((off + 1 < len ? image[off + 1] & 0xFF : 0xFF) << 8);
                        t.writeMem16(FLASH_BASE + off, hw);
                        int sr = waitBitClearAndRead(F_SR, F_SR_BSY, 1000);
                        if ((sr & F_SR_ERR) != 0) {
                            throw new IOException(String.format(I18n.t("写入失败 @0x%08X（SR=0x%X）"), FLASH_BASE + off, sr));
                        }
                        l.stage(I18n.t("写入"), off / 2, (len + 1) / 2);
                    }
                } finally {
                    t.writeMem32(F_CR, 0);
                    t.writeMem32(F_SR, F_SR_EOP | F_SR_ERR);
                }
                break;
            }
            case F4: {
                l.log(I18n.t("写入 Flash（按 32 位字，") + len + I18n.t(" 字节）…"));
                t.writeMem32(S_CR, S_CR_PG | S_CR_PSIZE_X32);
                try {
                    for (int off = 0; off < len; off += 4) {
                        checkCancel();
                        int w = (image[off] & 0xFF) | ((off + 1 < len ? image[off + 1] & 0xFF : 0xFF) << 8)
                                | ((off + 2 < len ? image[off + 2] & 0xFF : 0xFF) << 16)
                                | ((off + 3 < len ? image[off + 3] & 0xFF : 0xFF) << 24);
                        t.writeMem32(FLASH_BASE + off, w);
                        int sr = waitBitClearAndRead(S_SR, S_SR_BSY, 1000);
                        if ((sr & S_SR_ERR) != 0) {
                            t.writeMem32(S_CR, 0);
                            throw new IOException(String.format(I18n.t("写入失败 @0x%08X（SR=0x%X）"), FLASH_BASE + off, sr));
                        }
                        l.stage(I18n.t("写入"), off / 4, (len + 3) / 4);
                    }
                } finally {
                    t.writeMem32(S_CR, 0);
                    t.writeMem32(S_SR, S_SR_EOP | S_SR_ERR);
                }
                break;
            }
            case G0: case G4: {
                l.log(I18n.t("写入 Flash（按 64 位双字，") + len + I18n.t(" 字节）…"));
                t.writeMem32(G_CR, G_CR_PG);
                try {
                    for (int off = 0; off < len; off += 8) {
                        checkCancel();
                        int w0 = word(image, off);
                        int w1 = word(image, off + 4);
                        t.writeMem32(FLASH_BASE + off, w0);
                        t.writeMem32(FLASH_BASE + off + 4, w1);
                        int sr = waitBitClearAndRead(G_SR, G_SR_BSY, 1000);
                        if ((sr & G_SR_ERR) != 0) {
                            t.writeMem32(G_CR, 0);
                            throw new IOException(String.format(I18n.t("写入失败 @0x%08X（SR=0x%X）"), FLASH_BASE + off, sr));
                        }
                        l.stage(I18n.t("写入"), off / 8, (len + 7) / 8);
                    }
                } finally {
                    t.writeMem32(G_CR, 0);
                    t.writeMem32(G_SR, G_SR_EOP | G_SR_ERR);
                }
                break;
            }
            case L0: case L1: {
                l.log(I18n.t("写入 Flash（按 32 位字，") + len + I18n.t(" 字节）…"));
                int pecr = t.readMem32(L_PECR);
                t.writeMem32(L_PECR, (pecr & ~(L_PECR_PELOCK | L_PECR_PRGLOCK)) | L_PECR_PROG);
                try {
                    for (int off = 0; off < len; off += 4) {
                        checkCancel();
                        t.writeMem32(FLASH_BASE + off, word(image, off));
                        int sr = waitBitClearAndRead(L_SR, L_SR_BSY, 1000);
                        if ((sr & L_SR_ERR) != 0) {
                            throw new IOException(String.format(I18n.t("写入失败 @0x%08X（SR=0x%X）"), FLASH_BASE + off, sr));
                        }
                        l.stage(I18n.t("写入"), off / 4, (len + 3) / 4);
                    }
                } finally {
                    int p2 = t.readMem32(L_PECR);
                    t.writeMem32(L_PECR, p2 & ~(L_PECR_PROG | L_PECR_ERASE));
                    t.writeMem32(L_SR, L_SR_EOP | L_SR_ERR);
                }
                break;
            }
            default:
                throw new IOException(I18n.t("该家族不支持写入：") + prof.family);
        }
    }

    private static int word(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((off + 1 < b.length ? b[off + 1] & 0xFF : 0xFF) << 8)
                | ((off + 2 < b.length ? b[off + 2] & 0xFF : 0xFF) << 16)
                | ((off + 3 < b.length ? b[off + 3] & 0xFF : 0xFF) << 24);
    }

    /** 读回校验：按 1024 字一批批量读回（一次 DAP 传输 15 个字），和镜像比对。 */
    private void verifyImage(Stm32Catalog.Profile prof, byte[] image) throws IOException {
        l.log(I18n.t("读回校验…"));
        int nWords = (image.length + 3) / 4;
        int done = 0;
        for (int w = 0; w < nWords; w += 1024) {
            checkCancel();
            int n = Math.min(1024, nWords - w);
            int[] got = t.readMem32(FLASH_BASE + w * 4, n);
            for (int k = 0; k < n; k++) {
                int i = w + k;
                int expect = word(image, i * 4);
                int actual = got[k];
                if (actual != expect) {
                    for (int b = 0; b < 4; b++) {
                        int idx = i * 4 + b;
                        byte exp = idx < image.length ? image[idx] : (byte) 0xFF;
                        if (((actual >> (b * 8)) & 0xFF) != (exp & 0xFF)) {
                            throw new IOException(String.format(I18n.t("校验失败 @0x%08X：写入 0x%02X，读回 0x%02X"),
                                    FLASH_BASE + idx, exp & 0xFF, (actual >> (b * 8)) & 0xFF));
                        }
                    }
                }
            }
            done += n;
            l.stage(I18n.t("校验"), done, nWords);
        }
        l.stage(I18n.t("校验"), nWords, nWords);
    }
}