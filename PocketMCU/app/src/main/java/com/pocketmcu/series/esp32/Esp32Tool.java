package com.pocketmcu.series.esp32;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.flash.Esp32Flasher;
import com.pocketmcu.flash.Transport;
import com.pocketmcu.series.SeriesTool;
import com.pocketmcu.toolchain.ProotCompiler;
import com.pocketmcu.usb.UsbSerialTransport;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ESP32 系列工具包：
 *   编译 —— 路线 B（proot + arduino-cli + arduino-esp32 核心，首次自动装 Python/核心）
 *   读板 —— USB 串口复位进 ROM 下载模式，按 esptool 协议读芯片（ESP32/S2/S3/C3/C6）
 *   烧录 —— 串口 ROM Bootloader：FLASH_BEGIN/DATA/MD5/END，按 flash_args 偏移写多镜像
 */
public final class Esp32Tool implements SeriesTool {

    @Override public String id() { return "esp32"; }

    @Override public String title() { return I18n.t("ESP32 系列工具"); }

    @Override public String compiler() { return "arduino-cli + arduino-esp32 " + ProotCompiler.ESP32_CORE_VERSION; }

    @Override public boolean usesSerial() { return true; }

    @Override public boolean handles(BoardTarget board) { return board != null && board.isEsp(); }

    @Override
    public ProbeResult probe(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, Log log) {
        ProbeResult r = new ProbeResult();
        UsbSerialTransport tr = null;
        try {
            tr = new UsbSerialTransport(um, dev, board != null ? board.baudRate : BoardTarget.ESP32.baudRate,
                    UsbSerialTransport.ResetMode.NONE, 0);
            tr.open();
            BoardTarget.Esp32Chip chip = Esp32Flasher.probe(tr, new Esp32Flasher.Listener() {
                @Override public void log(String line) { if (log != null) log.log(line); }
            });
            r.detected = true;
            r.chip = chip.label;
            r.suggestBoardKey = chip.boardTarget().key;
            r.fqbn = chip.boardTarget().fqbn;
            if (board == null) {
                r.ok = true;
                return r;
            }
            if (chip != board.espChip()) {
                r.ok = false;
                r.error = I18n.t("检测未通过：实际连的是 ") + chip.label + I18n.t("，与所选板型「") + board.label + I18n.t("」不一致。\n")
                        + I18n.t("请把开发板切换为「") + chip.boardTarget().label + I18n.t("」后重试");
                if (log != null) log.log("✗ " + r.error);
                return r;
            }
            r.ok = true;
            if (log != null) log.log(I18n.t("✓ 芯片识别通过：") + chip.label + I18n.t("（与所选板型一致）"));
            return r;
        } catch (Exception e) {
            r.ok = false;
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            r.error = I18n.t("检测失败：串口没有响应 ESP32 ROM Bootloader（") + msg + I18n.t("）");
            if (log != null) log.log("✗ " + r.error);
            return r;
        } finally {
            if (tr != null) { try { tr.close(); } catch (Exception ignored) {} }
        }
    }

    @Override
    public ProotCompiler.Result compile(ProotCompiler proot, String base, File sketchDir, boolean wholeFolder,
                                        String mainInoName, String fqbn, BoardTarget board,
                                        ProotCompiler.Callback cb, AtomicBoolean cancel) {
        String useFqbn = (fqbn != null && !fqbn.isEmpty()) ? fqbn : (board != null ? board.fqbn : BoardTarget.ESP32.fqbn);
        return proot.compile(base, sketchDir, wholeFolder, mainInoName, useFqbn, board, cb, cancel);
    }

    @Override
    public void flashSwd(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, byte[] image, Log log) throws Exception {
        throw new UnsupportedOperationException(I18n.t("ESP32 系列走 USB 串口烧录，不使用 SWD"));
    }

    @Override
    public void flashSerial(Transport t, BoardTarget board, List<Esp32Flasher.Image> images, Log log) throws Exception {
        Esp32Flasher.Listener l = new Esp32Flasher.Listener() {
            @Override public void log(String line) { if (log != null) log.log(line); }
            @Override public void stage(String name, int done, int total) { if (log != null) log.stage(name, done, total); }
            @Override public boolean cancelled() { return log != null && log.cancelled(); }
        };
        Esp32Flasher f = new Esp32Flasher(t, l);
        f.enterBootloader();
        f.flashAll(images, board != null ? board.espChip() : null, l);
    }
}