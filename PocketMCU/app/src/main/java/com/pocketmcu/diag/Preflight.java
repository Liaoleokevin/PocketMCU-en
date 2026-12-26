package com.pocketmcu.diag;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.StatFs;

import com.pocketmcu.flash.BoardTarget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 烧录/编译前的自检。
 *
 * <p>分两段：
 * <ul>
 *   <li>{@link #checkEnv} —— 编译环境自检（本地、同步、很快）：存储空间、proot、rootfs、
 *       arduino-cli、arm-none-eabi-gcc、STM32 core 是否齐备。缺什么就直接说清，
 *       能自动安装的（首次下载环境包）标为 warn 并继续，关键文件损坏才是 fatal。</li>
 *   <li>{@link #ChipIds} —— 芯片 ID 名称表，用 SWD 读到的 DEV_ID 判断“板子是不是这台”、
 *       “是不是太老”。探测本身在 {@code G431Flasher.probe} 里做。</li>
 * </ul>
 */
public class Preflight {

    /** 首次安装环境包大约需要的空间（rootfs 500MB + 工具链 100MB，留余量）。 */
    private static final long NEED_BYTES = 900L * 1024 * 1024;

    public static class Item {
        public final boolean ok;      // 该项是否通过
        public final int level;       // 0=ok 1=warn 2=err
        public final String label;
        public final String detail;

        Item(boolean ok, int level, String label, String detail) {
            this.ok = ok; this.level = level; this.label = label; this.detail = detail;
        }
    }

    public static class Report {
        public final List<Item> items = new ArrayList<>();
        public boolean fatal;         // 有 err 级问题 → 不能继续
        public String fatalReason;

        void add(Item it) {
            items.add(it);
            if (it.level >= 2) {
                fatal = true;
                if (fatalReason == null) fatalReason = it.label + (it.detail.isEmpty() ? "" : I18n.t("：") + it.detail);
            }
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("ok", true);
                o.put("fatal", fatal);
                o.put("reason", fatalReason == null ? "" : fatalReason);
                JSONArray arr = new JSONArray();
                for (Item it : items) {
                    JSONObject x = new JSONObject();
                    x.put("ok", it.ok);
                    x.put("level", it.level);
                    x.put("label", it.label);
                    x.put("detail", it.detail);
                    arr.put(x);
                }
                o.put("items", arr);
            } catch (Exception ignored) {}
            return o;
        }
    }

    public static Report checkEnv(Context ctx, BoardTarget board) {
        Report r = new Report();
        File files = ctx.getFilesDir();
        final boolean esp = board != null && board.isEsp();

        // 1) USB Host（OTG）能力：所有板型都要
        boolean usbHost = ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST);
        r.add(new Item(usbHost, usbHost ? 0 : 2, I18n.t("USB Host / OTG 支持"),
                usbHost ? I18n.t("手机支持 OTG 连接") : I18n.t("这台手机不支持 USB Host，无法连接开发板")));

        // 2) 存储空间
        long free = 0;
        try {
            StatFs sf = new StatFs(files.getAbsolutePath());
            free = sf.getAvailableBytes();
        } catch (Exception ignored) {}
        String freeText = (free / 1024 / 1024) + I18n.t(" MB 可用");

        File rootfs = new File(files, "rootfs");
        File home = new File(files, "home");
        File a15 = new File(home, ".arduino15");
        boolean rootfsReady = new File(rootfs, ".ready").exists();
        boolean a15Ready = new File(a15, ".ready").exists();

        if (esp) {
            boolean pyOk = new File(home, "py3/python/bin/python3").exists();
            boolean coreOk = new File(a15, "packages/esp32/hardware/esp32/3.3.13/platform.txt").exists();
            boolean envReady = rootfsReady && a15Ready && pyOk && coreOk;
            long need = envReady ? 200L * 1024 * 1024 : 4200L * 1024 * 1024;
            boolean enough = free > need;
            r.add(new Item(enough, enough ? 0 : 2, I18n.t("存储空间"),
                    enough ? freeText : freeText + I18n.t("，ESP32 编译环境（rootfs + Python + esp32 核心/工具链，内置离线包解压）首次约需 3.5 GB 空闲")));
            addProotItems(r, files, rootfs, rootfsReady);
            // 便携 Python
            if (pyOk) {
                r.add(new Item(true, 0, I18n.t("Python 3.11（便携版）"), I18n.t("已就位（/root/py3）")));
            } else {
                r.add(new Item(false, 1, I18n.t("Python 3.11（便携版）"), I18n.t("安装包内置，首次使用自动解压（约 100 MB）")));
            }
            // esp32 核心
            if (coreOk) {
                r.add(new Item(true, 0, I18n.t("ESP32 核心 (3.3.13)"), I18n.t("esp32:esp32 3.3.13 + 工具链已就位")));
            } else {
                r.add(new Item(false, 1, I18n.t("ESP32 核心 (3.3.13)"),
                        I18n.t("安装包内置离线环境（arduino-esp32 3.3.13），首次使用自动解压，无需联网下载")));
            }
            r.add(new Item(board != null && board.isEsp(), 0, I18n.t("目标板型"),
                    board.label + " · FQBN " + board.fqbn + I18n.t(" · 串口 ROM Bootloader 烧录（") + board.baudRate + I18n.t(" bps）")));
            return r;
        }

        // ---- 以下为 STM32 系列 / 蓝桥杯 CT117E（共用 STM32 工具链） ----
        boolean enough = free > NEED_BYTES;
        r.add(new Item(enough, enough ? 0 : 2, I18n.t("存储空间"),
                enough ? freeText : freeText + I18n.t("，编译环境需要约 900 MB 空闲")));
        addProotItems(r, files, rootfs, rootfsReady);

        // 5) 工具链：arm-none-eabi-gcc
        File gccBin = findGcc(a15);
        if (a15Ready) {
            boolean ok = gccBin != null;
            r.add(new Item(ok, ok ? 0 : 2, I18n.t("arm-none-eabi 工具链"),
                    ok ? I18n.t("xpack GCC 14.2.1（arm64）已就位") : I18n.t("工具链目录缺失或不完整，环境包损坏")));
        } else {
            r.add(new Item(false, 1, I18n.t("arm-none-eabi 工具链"),
                    I18n.t("首次使用，编译前会自动下载 79 MB 工具链 + STM32 核心")));
        }

        // 6) STM32 Arduino 核心
        File coreTxt = new File(a15, "packages/STMicroelectronics/hardware/stm32/2.12.0/platform.txt");
        if (a15Ready) {
            boolean ok = coreTxt.exists();
            r.add(new Item(ok, ok ? 0 : 2, I18n.t("STM32 核心 (2.12.0)"),
                    ok ? I18n.t("STMicroelectronics:stm32 2.12.0 已安装") : I18n.t("STM32 核心缺失，环境包损坏")));
        } else {
            r.add(new Item(false, 1, I18n.t("STM32 核心 (2.12.0)"), I18n.t("随工具链一起安装")));
        }

        // 7) 板型与编译目标
        if (board == BoardTarget.CT117E) {
            r.add(new Item(true, 0, I18n.t("目标板型"),
                    board.label + I18n.t(" · FQBN 已内置（G431RB / 24MHz HSE / 128KB）")));
        } else {
            r.add(new Item(true, 0, I18n.t("目标板型"),
                    board.label + I18n.t(" · 编译目标(FQBN)按检测到的芯片自动选择；SWD 寄存器级烧录")));
        }
        return r;
    }

    private static void addProotItems(Report r, File files, File rootfs, boolean rootfsReady) {
        // proot 四件套（随 APK 打包，缺失可自动解出）
        File prootDir = new File(files, "proot");
        boolean prootOk = new File(prootDir, "proot").exists()
                && new File(prootDir, "proot_loader").exists()
                && new File(prootDir, "libtalloc.so.2").exists()
                && new File(prootDir, "libandroid-shmem.so").exists();
        r.add(new Item(prootOk, prootOk ? 0 : 1, I18n.t("proot 运行时"),
                prootOk ? I18n.t("已就位") : I18n.t("尚未解出，开始编译时自动从安装包释放")));

        // rootfs（Ubuntu arm64 用户态）
        if (rootfsReady) {
            boolean cli = new File(rootfs, "usr/local/bin/arduino-cli").exists();
            r.add(new Item(cli, cli ? 0 : 2, I18n.t("Linux 运行环境 (rootfs)"),
                    cli ? I18n.t("Ubuntu 22.04 arm64，arduino-cli 已就位")
                        : I18n.t("标记存在但 arduino-cli 缺失，环境包不完整")));
        } else {
            r.add(new Item(false, 1, I18n.t("Linux 运行环境 (rootfs)"),
                    I18n.t("首次使用，编译前会自动下载 33.7 MB 并解压（约 1 分钟）")));
        }
    }

    /** 在 arduino15 里找 arm-none-eabi-g++（不同版本目录名不同，做一次扫描）。 */
    private static File findGcc(File a15) {
        File tools = new File(a15, "packages/STMicroelectronics/tools");
        File[] kids = tools.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (!k.getName().toLowerCase().contains("gcc")) continue;
            File[] vers = k.listFiles();
            if (vers == null) continue;
            for (File v : vers) {
                File g = new File(v, "bin/arm-none-eabi-g++");
                if (g.exists()) return g;
            }
        }
        return null;
    }

    // ====================== 芯片 ID ======================

    /** STM32 DBGMCU_IDCODE 的 DEV_ID（低 12 位）→ 型号名。只列常见/确定的部分。 */
    public static class ChipIds {
        public static final int G431 = 0x468;

        public static String name(int devId) {
            switch (devId) {
                case 0x468: return "STM32G431 / G441";
                case 0x469: return "STM32G47x / G48x";
                case 0x479: return "STM32G491 / G4A1";
                case 0x460: return "STM32G071 / G081";
                case 0x466: return "STM32G03x / G04x";
                case 0x410: return I18n.t("STM32F10x 中容量（如 F103C8）");
                case 0x412: return I18n.t("STM32F10x 小容量");
                case 0x414: return I18n.t("STM32F10x 高容量（如 F103ZE）");
                case 0x418: return "STM32F105 / F107";
                case 0x413: return "STM32F405 / F407";
                case 0x415: return "STM32F415 / F417";
                case 0x431: return "STM32F411";
                case 0x440: return "STM32F030 / F05x";
                default: return null;
            }
        }

        /** 这颗芯片能否用当前 G431 环境烧录。 */
        public static boolean isG4(int devId) {
            return devId == 0x468 || devId == 0x469 || devId == 0x479
                    || devId == 0x460 || devId == 0x466;
        }

        /** 给用户的判断语。 */
        public static String verdict(int devId) {
            String n = name(devId);
            if (devId == G431) return I18n.t("型号匹配，可以烧录");
            if (n == null) return I18n.t("无法识别的芯片（DEV_ID=0x") + Integer.toHexString(devId) + I18n.t("）");
            if (isG4(devId)) return I18n.t("同为 STM32G4 系列，但不是 G431（Flash 算法/链接脚本按 G431 编译，不能直接烧）");
            return I18n.t("不是 STM32G4 系列（老款或其它板子），当前 STM32 环境不支持");
        }
    }
}