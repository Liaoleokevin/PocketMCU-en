package com.pocketmcu.swd;


import com.pocketmcu.i18n.I18n;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * STM32 系列 → 芯片型号 / 家族 / Flash 参数 / 编译 FQBN 的对照表。
 * 数据来源：ST 参考手册 + 开源实现 Emirfs/mobile-stm32-programmer 的 Stm32FlashProfile，
 * 编译 FQBN 取自 ST 核心 2.12.0 boards.txt 的通用板（Generic/BluePill/Nucleo）。
 */
public final class Stm32Catalog {

    public enum Family { F0, F1, F3, F4, G0, G4, L0, L1, UNSUPPORTED }

    public static final class Profile {
        public final int devId;
        public final String name;
        public final Family family;
        public final int flashSizeReg;     // 出厂 Flash 容量寄存器（16 位，单位 KB）
        public final int pageSize;         // 页大小（F4 为扇区制，用 0）
        public final String fqbn;          // arduino-cli FQBN；null = 暂无编译目标
        public final boolean flashable;    // 能否用通用 SWD 寄存器烧录

        Profile(int devId, String name, Family family, int flashSizeReg, int pageSize,
                String fqbn, boolean flashable) {
            this.devId = devId; this.name = name; this.family = family;
            this.flashSizeReg = flashSizeReg; this.pageSize = pageSize;
            this.fqbn = fqbn; this.flashable = flashable;
        }
    }

    private static final int FLASH_SIZE_F0 = 0x1FFFF7CC;
    private static final int FLASH_SIZE_F1 = 0x1FFFF7E0;
    private static final int FLASH_SIZE_F3 = 0x1FFFF7CC;
    private static final int FLASH_SIZE_F4 = 0x1FFF7A22;
    private static final int FLASH_SIZE_L0 = 0x1FF8007C;
    private static final int FLASH_SIZE_L1 = 0x1FF8004C;
    private static final int FLASH_SIZE_G0 = 0x1FFF75E0;
    private static final int FLASH_SIZE_G4 = 0x1FFF75E0;

    private static final String ST = "STMicroelectronics:stm32:";

    private static final Map<Integer, Profile> PROFILES = new LinkedHashMap<>();

    private static void put(int devId, String name, Family fam, int sizeReg, int pageSize, String fqbn, boolean flashable) {
        PROFILES.put(devId, new Profile(devId, name, fam, sizeReg, pageSize, fqbn, flashable));
    }

    static {
        // ---- STM32F0 ----
        put(0x444, "STM32F03x", Family.F0, FLASH_SIZE_F0, 1024, ST + "GenF0:pnum=GENERIC_F030C6TX", true);
        put(0x445, "STM32F04x", Family.F0, FLASH_SIZE_F0, 1024, ST + "GenF0:pnum=GENERIC_F048G6UX", true);
        put(0x440, "STM32F05x / F030x8", Family.F0, FLASH_SIZE_F0, 1024, ST + "GenF0:pnum=GENERIC_F030C8TX", true);
        put(0x448, "STM32F07x", Family.F0, FLASH_SIZE_F0, 2048, ST + "GenF0:pnum=GENERIC_F072RBTX", true);
        put(0x442, "STM32F09x / F030xC", Family.F0, FLASH_SIZE_F0, 2048, ST + "GenF0:pnum=GENERIC_F091RCTX", true);
        // ---- STM32F1 ----
        put(0x412, I18n.t("STM32F1 小容量（如 F103C6）"), Family.F1, FLASH_SIZE_F1, 1024, ST + "GenF1:pnum=BLUEPILL_F103C6", true);
        put(0x410, I18n.t("STM32F1 中容量（如 F103C8/RB）"), Family.F1, FLASH_SIZE_F1, 1024, ST + "GenF1:pnum=BLUEPILL_F103CB", true);
        put(0x414, I18n.t("STM32F1 大容量（如 F103RC/ZE）"), Family.F1, FLASH_SIZE_F1, 2048, ST + "GenF1:pnum=GENERIC_F103ZETX", true);
        put(0x418, "STM32F105 / F107", Family.F1, FLASH_SIZE_F1, 2048, null, false);
        put(0x420, I18n.t("STM32F100 中容量"), Family.F1, FLASH_SIZE_F1, 1024, null, false);
        put(0x428, I18n.t("STM32F100 大容量"), Family.F1, FLASH_SIZE_F1, 2048, null, false);
        put(0x430, I18n.t("STM32F1 超大容量（F103xF/G）"), Family.F1, FLASH_SIZE_F1, 2048, null, false);
        // ---- STM32F3 ----
        put(0x422, "STM32F303xB/C", Family.F3, FLASH_SIZE_F3, 2048, ST + "GenF3:pnum=GENERIC_F303CBTX", true);
        put(0x432, "STM32F37x", Family.F3, FLASH_SIZE_F3, 2048, null, false);
        put(0x438, "STM32F303x6/8", Family.F3, FLASH_SIZE_F3, 2048, ST + "GenF3:pnum=GENERIC_F303CBTX", true);
        put(0x439, "STM32F302x6/8", Family.F3, FLASH_SIZE_F3, 2048, ST + "GenF3:pnum=GENERIC_F302R8TX", true);
        put(0x446, "STM32F303xD/E", Family.F3, FLASH_SIZE_F3, 2048, ST + "GenF3:pnum=GENERIC_F303RETX", true);
        // ---- STM32F4（扇区制：4×16K + 1×64K + 128K×N）----
        put(0x413, "STM32F405 / F407 / F415 / F417", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=BLACK_F407VG", true);
        put(0x419, "STM32F42x / F43x", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=GENERIC_F439ZGTX", true);
        put(0x423, "STM32F401xB/C", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=BLACKPILL_F401CC", true);
        put(0x431, "STM32F411", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=BLACKPILL_F411CE", true);
        put(0x433, "STM32F401xD/E", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=BLACKPILL_F401CE", true);
        put(0x441, "STM32F412", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=GENERIC_F412CEUX", true);
        put(0x458, "STM32F410", Family.F4, FLASH_SIZE_F4, 0, null, true);
        put(0x463, "STM32F413 / F423", Family.F4, FLASH_SIZE_F4, 0, ST + "GenF4:pnum=GENERIC_F413CGUX", true);
        // ---- STM32F7：能识别、能读容量；扇区布局不同，暂不做烧录 ----
        put(0x449, "STM32F74x / F75x", Family.UNSUPPORTED, 0x1FF0F442, 0, null, false);
        put(0x451, "STM32F76x / F77x", Family.UNSUPPORTED, 0x1FF0F442, 0, null, false);
        put(0x452, "STM32F72x / F73x", Family.UNSUPPORTED, 0x1FF0F442, 0, null, false);
        // ---- STM32L0 ----
        put(0x457, "STM32L01x / L02x", Family.L0, FLASH_SIZE_L0, 128, ST + "GenL0:pnum=GENERIC_L010RBTX", true);
        put(0x425, "STM32L031 / L041", Family.L0, FLASH_SIZE_L0, 128, ST + "GenL0:pnum=GENERIC_L031C4TX", true);
        put(0x417, "STM32L05x / L06x", Family.L0, FLASH_SIZE_L0, 128, ST + "GenL0:pnum=GENERIC_L052C6TX", true);
        put(0x447, "STM32L07x / L08x", Family.L0, FLASH_SIZE_L0, 128, ST + "GenL0:pnum=GENERIC_L073CBTX", true);
        // ---- STM32L1 ----
        put(0x416, I18n.t("STM32L1 中容量"), Family.L1, FLASH_SIZE_L1, 256, ST + "GenL1:pnum=GENERIC_L151CBTX", true);
        put(0x429, I18n.t("STM32L1 中容量+"), Family.L1, FLASH_SIZE_L1, 256, ST + "GenL1:pnum=GENERIC_L152CBTX", true);
        put(0x427, I18n.t("STM32L1 大容量"), Family.L1, FLASH_SIZE_L1, 256, null, true);
        put(0x436, I18n.t("STM32L1 大容量+"), Family.L1, FLASH_SIZE_L1, 256, null, true);
        put(0x437, I18n.t("STM32L1 超大容量"), Family.L1, FLASH_SIZE_L1, 256, null, true);
        // ---- STM32G0 ----
        put(0x466, "STM32G03x / G04x", Family.G0, FLASH_SIZE_G0, 2048, ST + "GenG0:pnum=GENERIC_G031C8TX", true);
        put(0x460, "STM32G07x / G08x", Family.G0, FLASH_SIZE_G0, 2048, ST + "GenG0:pnum=GENERIC_G071CBTX", true);
        put(0x456, "STM32G0B1 / G0C1", Family.G0, FLASH_SIZE_G0, 2048, ST + "GenG0:pnum=GENERIC_G0B1CBTX", true);
        // ---- STM32G4 ----
        put(0x468, "STM32G431 / G441", Family.G4, FLASH_SIZE_G4, 2048, ST + "Nucleo_64:pnum=NUCLEO_G431RB", true);
        put(0x469, "STM32G47x / G48x", Family.G4, FLASH_SIZE_G4, 2048, ST + "Nucleo_64:pnum=NUCLEO_G474RE", true);
        put(0x479, "STM32G491 / G4A1", Family.G4, FLASH_SIZE_G4, 2048, ST + "GenG4:pnum=GENERIC_G491CCTX", true);
    }

    private Stm32Catalog() {}

    public static Profile find(int devId) {
        return PROFILES.get(devId & 0x0FFF);
    }

    public static String name(int devId) {
        Profile p = find(devId);
        if (p != null) return p.name;
        switch (devId & 0x0FFF) {
            case 0x415: return "STM32F415 / F417";
            case 0x421: return "STM32F446";
            case 0x434: return "STM32F469 / F479";
            default: return null;
        }
    }

    /** 芯片的编译 FQBN；null 表示当前环境没有对应编译目标，需要用户先选蓝桥杯或换芯片。 */
    public static String fqbnFor(int devId) {
        Profile p = find(devId);
        return p == null ? null : p.fqbn;
    }

    public static List<Profile> all() {
        return new ArrayList<>(PROFILES.values());
    }

    public static String describe(int devId) {
        Profile p = find(devId);
        if (p == null) return String.format(Locale.US, I18n.t("未知 STM32（DEV_ID=0x%03X）"), devId & 0xFFF);
        return String.format(Locale.US, I18n.t("%s（DEV_ID=0x%03X，%s）"), p.name, p.devId, p.family);
    }
}