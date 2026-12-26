package com.pocketmcu.series.ct117e;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import com.pocketmcu.diag.Preflight;
import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.flash.Esp32Flasher;
import com.pocketmcu.flash.Transport;
import com.pocketmcu.series.SeriesTool;
import com.pocketmcu.swd.G431Flasher;
import com.pocketmcu.toolchain.ProotCompiler;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 蓝桥杯 CT117E-M4 工具包（STM32G431RBT6，沿用此前真机验证过的流程）：
 *   读板 —— CMSIS-DAP SWD 读 DBGMCU_IDCODE，必须是 G431（0x468）
 *   编译 —— ST 核心 Nucleo_64:NUCLEO_G431RB（G431RB / 24MHz HSE / 128KB）
 *   烧录 —— SWD + ST 官方 FLM 算法（G431Flasher，已验证）
 */
public final class Ct117eTool implements SeriesTool {

    @Override public String id() { return "ct117e"; }

    @Override public String title() { return I18n.t("蓝桥杯 CT117E 工具"); }

    @Override public String compiler() { return I18n.t("arduino-cli + STM32 核心 2.12.0（G431RB）"); }

    @Override public boolean usesSerial() { return false; }

    @Override public boolean handles(BoardTarget board) { return board == BoardTarget.CT117E; }

    @Override
    public ProbeResult probe(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, Log log) {
        ProbeResult r = new ProbeResult();
        G431Flasher.Probe p = G431Flasher.probe(ctx, um, dev, new G431Flasher.Listener() {
            @Override public void log(String line) { if (log != null) log.log(line); }
            @Override public void stage(String name, int done, int total) {}
            @Override public boolean cancelled() { return false; }
        });
        if (!p.ok) {
            r.ok = false;
            r.error = p.error == null ? I18n.t("SWD 探测失败") : p.error;
            return r;
        }
        r.detected = true;
        r.devId = p.devId;
        r.chip = p.chipName == null ? String.format("STM32 (DEV_ID=0x%03X)", p.devId) : p.chipName;
        r.flashKb = p.flashKb;
        r.fqbn = BoardTarget.CT117E.fqbn;
        r.hseTested = p.hseTested;
        r.hseOk = p.hseOk;
        if (log != null) {
            log.log(String.format(I18n.t("✓ 芯片 DEV_ID=0x%03X %s"), p.devId, r.chip));
            if (p.flashKb > 0) log.log(I18n.t("Flash 容量: ") + p.flashKb + " KB");
        }
        if (p.match) {
            r.ok = true;
            if (log != null) log.log(I18n.t("✓ 型号匹配 STM32G431，通过"));
            return r;
        }
        r.ok = false;
        String verdict = Preflight.ChipIds.verdict(p.devId);
        r.error = I18n.t("检测未通过：") + verdict + String.format(I18n.t("（读到 DEV_ID=0x%03X）"), p.devId)
                + I18n.t("。如果不是蓝桥杯板，请把开发板切换为「STM32 系列」后重试");
        if (p.devId > 0) r.suggestBoardKey = "stm32";
        if (log != null) log.log("✗ " + r.error);
        return r;
    }

    @Override
    public ProotCompiler.Result compile(ProotCompiler proot, String base, File sketchDir, boolean wholeFolder,
                                        String mainInoName, String fqbn, BoardTarget board,
                                        ProotCompiler.Callback cb, AtomicBoolean cancel) {
        String useFqbn = (fqbn != null && !fqbn.isEmpty()) ? fqbn : BoardTarget.CT117E.fqbn;
        return proot.compile(base, sketchDir, wholeFolder, mainInoName, useFqbn, BoardTarget.CT117E, cb, cancel);
    }

    @Override
    public void flashSwd(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, byte[] image, Log log) throws Exception {
        G431Flasher.flash(ctx, um, dev, image, new G431Flasher.Listener() {
            @Override public void log(String line) { if (log != null) log.log(line); }
            @Override public void stage(String name, int done, int total) { if (log != null) log.stage(name, done, total); }
            @Override public boolean cancelled() { return log != null && log.cancelled(); }
        });
    }

    @Override
    public void flashSerial(Transport t, BoardTarget board, List<Esp32Flasher.Image> images, Log log) throws Exception {
        throw new UnsupportedOperationException(I18n.t("蓝桥杯 CT117E 走 CMSIS-DAP SWD 烧录，不使用串口 ROM 协议"));
    }
}