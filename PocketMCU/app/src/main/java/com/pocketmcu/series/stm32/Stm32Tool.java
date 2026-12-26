package com.pocketmcu.series.stm32;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.flash.Esp32Flasher;
import com.pocketmcu.flash.Transport;
import com.pocketmcu.series.SeriesTool;
import com.pocketmcu.swd.Stm32Catalog;
import com.pocketmcu.swd.Stm32Flasher;
import com.pocketmcu.toolchain.ProotCompiler;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * STM32 系列工具包（通用，不含蓝桥杯专用 FLM 路径）：
 *   读板 —— CMSIS-DAP SWD 读 DBGMCU_IDCODE + Flash 容量寄存器，对照 Stm32Catalog 识别型号
 *   编译 —— 按芯片选 ST 核心通用板 FQBN（如 F103C8 → BLUEPILL_F103CB、F407VG → BLACK_F407VG）
 *   烧录 —— SWD 寄存器级擦写 + 读回校验（F0/F1/F3/F4/G0/G4/L0/L1），不依赖 FLM
 */
public final class Stm32Tool implements SeriesTool {

    @Override public String id() { return "stm32"; }

    @Override public String title() { return I18n.t("STM32 系列工具"); }

    @Override public String compiler() { return I18n.t("arduino-cli + STM32 核心 2.12.0（arm-none-eabi-gcc）"); }

    @Override public boolean usesSerial() { return false; }

    @Override public boolean handles(BoardTarget board) { return board == BoardTarget.STM32; }

    @Override
    public ProbeResult probe(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, Log log) {
        ProbeResult r = new ProbeResult();
        Stm32Flasher.Probe sp = Stm32Flasher.probe(ctx, um, dev, new Stm32Flasher.Listener() {
            @Override public void log(String line) { if (log != null) log.log(line); }
        });
        if (!sp.ok) {
            r.ok = false;
            r.error = sp.error == null ? I18n.t("SWD 探测失败") : sp.error;
            return r;
        }
        r.detected = true;
        r.devId = sp.devId;
        r.chip = sp.chipName == null ? String.format("STM32 (DEV_ID=0x%03X)", sp.devId) : sp.chipName;
        r.flashKb = sp.flashKb;
        r.fqbn = sp.devId == 0x468 ? BoardTarget.CT117E.fqbn : sp.fqbn;
        if (log != null) {
            log.log(String.format(I18n.t("✓ 芯片 DEV_ID=0x%03X %s"), sp.devId, r.chip));
            if (sp.flashKb > 0) log.log(I18n.t("Flash 容量: ") + sp.flashKb + " KB");
        }
        if (r.fqbn == null && sp.family == Stm32Catalog.Family.UNSUPPORTED) {
            r.ok = false;
            r.unsupported = true;
            r.error = I18n.t("检测未通过：识别到 ") + r.chip + String.format(I18n.t("（DEV_ID=0x%03X）"), sp.devId)
                    + I18n.t("，不在当前支持的 STM32 范围（F0/F1/F3/F4/G0/G4/L0/L1 常见型号）");
            if (log != null) log.log("✗ " + r.error);
            return r;
        }
        if (!sp.flashable) {
            r.ok = false;
            r.notFlashable = true;
            r.error = I18n.t("检测未通过：") + r.chip + I18n.t(" 目前只支持识别（读型号/容量），暂不支持烧录");
            if (log != null) log.log("✗ " + r.error);
            return r;
        }
        r.ok = true;
        if (sp.devId == 0x468) {
            r.suggestBoardKey = "ct117e";
            if (log != null) log.log(I18n.t("提示：这颗芯片是 STM32G431；若这是蓝桥杯 CT117E 板，建议把开发板切换为「蓝桥杯 CT117E-M4」"));
        }
        if (log != null) log.log(I18n.t("✓ 型号识别通过：") + r.chip + I18n.t(" · 编译目标 ") + (r.fqbn == null ? I18n.t("无（可烧 .bin）") : r.fqbn));
        return r;
    }

    @Override
    public ProotCompiler.Result compile(ProotCompiler proot, String base, File sketchDir, boolean wholeFolder,
                                        String mainInoName, String fqbn, BoardTarget board,
                                        ProotCompiler.Callback cb, AtomicBoolean cancel) {
        return proot.compile(base, sketchDir, wholeFolder, mainInoName, fqbn, board, cb, cancel);
    }

    @Override
    public void flashSwd(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, byte[] image, Log log) throws Exception {
        Stm32Flasher.flash(ctx, um, dev, image, new Stm32Flasher.Listener() {
            @Override public void log(String line) { if (log != null) log.log(line); }
            @Override public void stage(String name, int done, int total) { if (log != null) log.stage(name, done, total); }
            @Override public boolean cancelled() { return log != null && log.cancelled(); }
        });
    }

    @Override
    public void flashSerial(Transport t, BoardTarget board, List<Esp32Flasher.Image> images, Log log) throws Exception {
        throw new UnsupportedOperationException(I18n.t("STM32 系列走 CMSIS-DAP SWD 烧录，不使用串口 ROM 协议"));
    }
}