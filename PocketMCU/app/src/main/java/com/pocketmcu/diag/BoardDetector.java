package com.pocketmcu.diag;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.series.SeriesTool;
import com.pocketmcu.series.SeriesTools;
import com.pocketmcu.swd.Stm32Catalog;

import java.util.ArrayList;
import java.util.List;

/**
 * 插上板子自动识别开发板与芯片（只识别、不改 Flash）。
 * 4.0.0 起按系列工具包路由：
 * <ul>
 *   <li>CMSIS-DAP（SWD）→ 先问「蓝桥杯 CT117E 工具」是不是 G431；不是则交给「STM32 系列工具」识别通用 STM32</li>
 *   <li>USB 串口 → 交给「ESP32 系列工具」按 esptool 协议读芯片（ESP32 / S2 / S3 / C3 / C6）</li>
 * </ul>
 */
public class BoardDetector {

    /** 申请 USB 权限（由 Activity 实现，会弹系统授权框）。 */
    public interface Permitter {
        boolean request(UsbDevice dev) throws Exception;
    }

    /** 日志回调。 */
    public interface LogSink {
        void log(String line);
    }

    public static class Result {
        public boolean found;          // 找到可用的开发板
        public boolean supported;      // 当前 App 是否支持选中/编译
        public String boardKey;        // 对应 BoardTarget.key
        public String chip = "";       // 芯片名，例如 "STM32G431RBT6" / "ESP32-S3"
        public String kind = "";       // "SWD" / "ESP" / ""
        public String detail = "";
        /** 探测时总线上看到的设备清单（VID:PID;...），用于排查「没枚举出来」。 */
        public String usbList = "";
        public String device = "";     // 调试器/串口设备名
        // 附加信息（STM32）
        public int devId = -1;
        public int flashKb = -1;
        public String fqbn;            // 该芯片可用的编译 FQBN；null = 暂无编译目标
        public boolean hseTested;      // CT117E：是否检测过外部晶振
        public boolean hseOk;          // CT117E：外部 24MHz 晶振能否起振
    }

    public static Result detect(Context ctx, UsbManager um, Permitter perm, LogSink log) {
        Result r = new Result();
        dumpUsbBus(um, log, r);

        // ---------- 1) CMSIS-DAP / SWD → 蓝桥杯 CT117E 工具 / STM32 系列工具 ----------
        List<UsbDevice> daps = findDapDevices(um);
        if (!daps.isEmpty()) {
            log.log(I18n.t("发现调试器: ") + safeName(daps.get(0)));
            String lastErr = null;
            for (UsbDevice dev : daps) {
                try {
                    if (perm != null && !perm.request(dev)) {
                        log.log(I18n.t("USB 权限被拒绝，无法读取芯片"));
                        continue;
                    }
                } catch (Exception e) {
                    log.log(I18n.t("USB 权限申请失败: ") + e.getMessage());
                    continue;
                }
                SeriesTool.Log lg = line -> log.log(line);

                // 1a) 蓝桥杯 CT117E 工具包（G431 已验证路径）
                SeriesTool.ProbeResult ct = SeriesTools.ct117e().probe(ctx, um, dev, BoardTarget.CT117E, lg);
                if (ct.ok) {
                    r.kind = "SWD";
                    r.device = safeName(dev);
                    r.found = true;
                    r.supported = true;
                    r.devId = ct.devId;
                    r.flashKb = ct.flashKb;
                    r.chip = ct.flashKb == 128 ? "STM32G431RBT6" : "STM32G431/G441";
                    r.boardKey = BoardTarget.CT117E.key;
                    r.fqbn = ct.fqbn;
                    r.hseTested = ct.hseTested;
                    r.hseOk = ct.hseOk;
                    r.detail = I18n.t("STM32G431 系列") + (ct.flashKb == 128 ? I18n.t("（128KB）") : "")
                            + I18n.t("，已匹配「蓝桥杯 CT117E-M4」");
                    return r;
                }
                lastErr = ct.error;

                // 1b) STM32 系列工具包（F0/F1/F3/F4/G0/G4/L0/L1…）
                SeriesTool.ProbeResult sp = SeriesTools.stm32().probe(ctx, um, dev, BoardTarget.STM32, lg);
                if (!sp.ok) {
                    lastErr = sp.error != null ? sp.error : lastErr;
                    log.log(I18n.t("调试器已连接，但读不到芯片: ") + lastErr);
                    continue;
                }
                r.kind = "SWD";
                r.device = safeName(dev);
                r.found = true;
                r.devId = sp.devId;
                r.flashKb = sp.flashKb;
                r.fqbn = sp.fqbn;
                r.chip = sp.chip;
                r.boardKey = BoardTarget.STM32.key;
                if (sp.unsupported) {
                    r.supported = false;
                    r.detail = I18n.t("识别到 ") + r.chip + I18n.t("，但该系列暂不支持编译/烧录，未做任何擦写");
                } else if (sp.notFlashable) {
                    r.supported = true;
                    r.detail = I18n.t("识别到 ") + r.chip + (sp.flashKb > 0 ? I18n.t("（Flash ") + sp.flashKb + I18n.t(" KB）") : "")
                            + I18n.t("；该系列目前只支持识别，暂不支持烧录");
                } else {
                    r.supported = true;
                    r.detail = I18n.t("识别到 ") + r.chip + (sp.flashKb > 0 ? I18n.t("（Flash ") + sp.flashKb + I18n.t(" KB）") : "")
                            + (sp.fqbn == null ? I18n.t("；暂无对应编译目标") : I18n.t("；SWD 寄存器级烧录"));
                }
                return r;
            }
            r.detail = I18n.t("检测到 CMSIS-DAP 调试器，但读不到芯片型号（检查 SWCLK/SWDIO/NRST 接线、板子供电）")
                    + (lastErr == null ? "" : I18n.t("\n最近一次错误：") + lastErr);
            return r;
        }

        // ---------- 2) USB 串口 → ESP32 系列工具 ----------
        List<UsbSerialDriver> drivers;
        try {
            drivers = UsbSerialProber.getDefaultProber().findAllDrivers(um);
        } catch (Exception e) {
            drivers = new ArrayList<>();
        }
        if (drivers.isEmpty()) {
            r.detail = I18n.t("没有检测到开发板（既没有 CMSIS-DAP 调试器，也没有 USB 串口设备）")
                    + (r.usbList.isEmpty() ? I18n.t("；USB 总线上没有任何设备：先换数据线 / 确认插的是板子的 USB 口 / 开 OTG")
                    : I18n.t("；总线上只有 ") + r.usbList + I18n.t("，都不是调试器或串口"));
            return r;
        }

        String lastErr = null;
        for (UsbSerialDriver drv : drivers) {
            UsbDevice dev = drv.getDevice();
            String name = safeName(dev);
            log.log(I18n.t("发现串口设备: ") + name);
            try {
                if (perm != null && !perm.request(dev)) {
                    r.detail = I18n.t("USB 权限被拒绝");
                    continue;
                }
            } catch (Exception e) {
                r.detail = I18n.t("USB 权限申请失败: ") + e.getMessage();
                continue;
            }
            SeriesTool.ProbeResult esp = SeriesTools.esp32().probe(ctx, um, dev, null, line -> log.log(line));
            if (!esp.ok) {
                lastErr = esp.error;
                log.log(I18n.t("串口设备不是可识别的 ESP32：") + lastErr);
                continue;
            }
            BoardTarget target = BoardTarget.fromKey(esp.suggestBoardKey);
            r.kind = "ESP";
            r.device = name;
            r.found = true;
            r.supported = true;
            r.boardKey = target.key;
            r.chip = esp.chip;
            r.fqbn = target.fqbn;
            r.detail = I18n.t("ESP32 系列 → ") + target.label + I18n.t("（ROM Bootloader 串口烧录）");
            return r;
        }
        r.found = false;
        r.detail = I18n.t("串口设备已连接，但既不是 CMSIS-DAP 调试器，也没能识别成 ESP32")
                + (lastErr == null ? "" : I18n.t("（") + lastErr + I18n.t("）"))
                + I18n.t("。若板子是 STM32，请接板载 DAPLink/CMSIS-DAP 调试口");
        return r;
    }

    /** 把 USB 总线上看到的所有设备打出来，用于判断「手机到底有没有看到板子」。 */
    private static void dumpUsbBus(UsbManager um, LogSink log, Result r) {
        StringBuilder sb = new StringBuilder();
        try {
            java.util.Collection<UsbDevice> all = um.getDeviceList().values();
            if (all.isEmpty()) {
                log.log(I18n.t("USB 总线：现在一个 USB 设备都没有"));
                r.detail = I18n.t("手机这边完全没有看到一个 USB 设备（不是 App 认错板子，是压根没枚举出来）");
                return;
            }
            log.log(I18n.t("USB 总线：共 ") + all.size() + I18n.t(" 个设备"));
            for (UsbDevice d : all) {
                int vid = d.getVendorId(), pid = d.getProductId();
                StringBuilder line = new StringBuilder();
                line.append(String.format("USB %04X:%04X", vid, pid));
                try {
                    String n = d.getProductName();
                    if (n != null && !n.isEmpty()) line.append(" \"").append(n).append("\"");
                } catch (Exception ignored) {}
                line.append(String.format(I18n.t(" 接口%d"), d.getInterfaceCount()));
                for (int i = 0; i < d.getInterfaceCount(); i++) {
                    android.hardware.usb.UsbInterface itf = d.getInterface(i);
                    line.append(String.format("[%02X/%02X/%02X ep%d]",
                            itf.getInterfaceClass(), itf.getInterfaceSubclass(),
                            itf.getInterfaceProtocol(), itf.getEndpointCount()));
                }
                if (vid == 0x0483) line.append(I18n.t(" ← ST-Link（ST 专用协议，不是 CMSIS-DAP）"));
                log.log(line.toString());
                if (sb.length() > 0) sb.append("; ");
                sb.append(String.format("%04X:%04X", vid, pid));
            }
        } catch (Exception e) {
            log.log(I18n.t("读 USB 设备列表失败: ") + e.getMessage());
        }
        r.usbList = sb.toString();
    }

    /** 带 HID/厂商接口且有 IN 端点的设备，疑似 DAPLink 的排前面。 */
    public static List<UsbDevice> findDapDevices(UsbManager um) {
        List<UsbDevice> first = new ArrayList<>();
        List<UsbDevice> rest = new ArrayList<>();
        for (UsbDevice d : um.getDeviceList().values()) {
            boolean ok = false;
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                int cls = d.getInterface(i).getInterfaceClass();
                if (cls != UsbConstants.USB_CLASS_HID && cls != 0xFF && cls != 0x00) continue;
                for (int e = 0; e < d.getInterface(i).getEndpointCount(); e++) {
                    if (d.getInterface(i).getEndpoint(e).getDirection() == UsbConstants.USB_DIR_IN) {
                        ok = true;
                        break;
                    }
                }
                if (ok) break;
            }
            if (!ok) continue;
            String name = "";
            try { name = d.getProductName() == null ? "" : d.getProductName().toUpperCase(); } catch (Exception ignored) {}
            boolean looksSerial = false;
            try { looksSerial = UsbSerialProber.getDefaultProber().probeDevice(d) != null; } catch (Exception ignored) {}
            if (looksSerial) continue; // 串口芯片（CH340/CP2102 等）归串口分支
            if (d.getVendorId() == 0x0D28 || name.contains("DAP") || name.contains("CMSIS") || name.contains("LINK")) {
                first.add(d);
            } else {
                rest.add(d);
            }
        }
        first.addAll(rest);
        return first;
    }

    private static String safeName(UsbDevice d) {
        try {
            String n = d.getProductName();
            if (n != null && !n.isEmpty()) {
                return n + String.format(" (VID:%04X PID:%04X)", d.getVendorId(), d.getProductId());
            }
        } catch (Exception ignored) {}
        return String.format("VID:%04X PID:%04X", d.getVendorId(), d.getProductId());
    }

    /** 把识别结果映射成一句给用户的话（便于日志统一输出）。 */
    public static String describe(Result r) {
        if (r == null) return I18n.t("未识别");
        if (!r.found) return I18n.t("未识别到开发板：") + r.detail;
        return (r.supported ? "✓ " : "⚠ ") + r.chip + " — " + r.detail;
    }
}