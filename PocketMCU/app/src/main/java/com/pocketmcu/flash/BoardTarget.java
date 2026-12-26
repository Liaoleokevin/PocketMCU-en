package com.pocketmcu.flash;


import com.pocketmcu.i18n.I18n;
/**
 * 支持的开发板 / 烧录目标（4.0.0 起整个 App 只内置三个系列）：
 *   - 蓝桥杯 CT117E-M4（STM32G431RBT6，CMSIS-DAP SWD + FLM，原有的成熟流程）
 *   - STM32 系列（CMSIS-DAP SWD，自动识别芯片，寄存器级通用烧录）
 *   - ESP32 系列（ESP32 / S2 / S3 / C3 / C6，USB 串口 ROM Bootloader，esptool 兼容协议）
 * 旧的 AVR（Uno/Nano/Mega/Leonardo）、ESP8266、PocketC 编译器和 STK500/AVR109/ESP8266 烧录器已从 App 中整体删除。
 */
public enum BoardTarget {
    CT117E("ct117e", I18n.t("蓝桥杯 CT117E-M4（STM32G431RBT6）"), Group.CT117E, Protocol.SWD,
            115200, 0x800, 0x08000000, "NONE", 200, 131072,
            "STMicroelectronics:stm32:Nucleo_64:pnum=NUCLEO_G431RB", 0, 0, 0),
    STM32("stm32", I18n.t("STM32 系列（CMSIS-DAP 自动识别芯片）"), Group.STM32, Protocol.SWD,
            115200, 0x800, 0x08000000, "NONE", 200, 2 * 1024 * 1024,
            null, 0, 0, 0),
    ESP32("esp32", I18n.t("ESP32 系列 · ESP32"), Group.ESP32, Protocol.ESP,
            115200, 0x400, 0x0000, "ESP_RESET", 100, 4 * 1024 * 1024,
            "esp32:esp32:esp32", 0, 0x00F01D83, 0x1000),
    ESP32S2("esp32s2", I18n.t("ESP32 系列 · ESP32-S2"), Group.ESP32, Protocol.ESP,
            115200, 0x400, 0x0000, "ESP_RESET", 100, 4 * 1024 * 1024,
            "esp32:esp32:esp32s2", 2, 0x000007C6, 0x1000),
    ESP32S3("esp32s3", I18n.t("ESP32 系列 · ESP32-S3"), Group.ESP32, Protocol.ESP,
            115200, 0x400, 0x0000, "ESP_RESET", 100, 8 * 1024 * 1024,
            "esp32:esp32:esp32s3", 9, 0, 0x0000),
    ESP32C3("esp32c3", I18n.t("ESP32 系列 · ESP32-C3"), Group.ESP32, Protocol.ESP,
            115200, 0x400, 0x0000, "ESP_RESET", 100, 4 * 1024 * 1024,
            "esp32:esp32:esp32c3", 5, 0, 0x0000),
    ESP32C6("esp32c6", I18n.t("ESP32 系列 · ESP32-C6"), Group.ESP32, Protocol.ESP,
            115200, 0x400, 0x0000, "ESP_RESET", 100, 4 * 1024 * 1024,
            "esp32:esp32:esp32c6", 13, 0, 0x0000);

    /** 仅剩两种物理烧录方式：SWD（CMSIS-DAP）与 ESP（USB 串口 ROM Bootloader）。 */
    public enum Protocol { SWD, ESP }

    /** UI 分组：蓝桥杯 / STM32 系列 / ESP32 系列。 */
    public enum Group { CT117E, STM32, ESP32 }

    public final String key;
    public final String label;
    public final Group group;
    public final Protocol protocol;
    public final int baudRate;
    public final int pageSize;          // 擦除页大小参考（ESP: 写入块 0x400；SWD: 页大小）
    public final int offset;            // 旧字段：ESP 单镜像起始偏移（兼容保留）
    public final String resetMode;      // NONE / ESP_RESET
    public final int postResetDelayMs;
    public final int flashBytes;        // 最大 Flash 容量（用于前置大小检查）
    /** arduino-cli 的 FQBN；STM32 系列运行时按检测到的芯片决定，所以为 null。 */
    public final String fqbn;
    /** ESP32 系列：esptool 的 IMAGE_CHIP_ID（0=ESP32, 2=S2, 5=C3, 9=S3, 13=C6）。 */
    public final int espChipId;
    /** ESP32 / ESP32-S2 的 CHIP_DETECT_MAGIC 值（其他型号靠 GET_SECURITY_INFO 的 chip_id 识别）。 */
    public final int espMagic;
    /** ESP32 系列 bootloader 默认偏移（S3/C3/C6 为 0x0，ESP32/S2 为 0x1000），仅作日志/兜底。 */
    public final int bootloaderOffset;

    BoardTarget(String key, String label, Group group, Protocol protocol, int baudRate, int pageSize,
                int offset, String resetMode, int postResetDelayMs, int flashBytes,
                String fqbn, int espChipId, int espMagic, int bootloaderOffset) {
        this.key = key; this.label = label; this.group = group; this.protocol = protocol;
        this.baudRate = baudRate; this.pageSize = pageSize; this.offset = offset;
        this.resetMode = resetMode; this.postResetDelayMs = postResetDelayMs;
        this.flashBytes = flashBytes; this.fqbn = fqbn;
        this.espChipId = espChipId; this.espMagic = espMagic; this.bootloaderOffset = bootloaderOffset;
    }

    public static BoardTarget fromKey(String key) {
        for (BoardTarget b : values()) if (b.key.equals(key)) return b;
        return CT117E;
    }

    /** 该目标是否走「路线 B」：proot + arduino-cli 编译。三大系列全部走。 */
    public boolean usesProotCompiler() {
        return true;
    }

    /** UI 上「编译」按钮是否可用。 */
    public boolean canCompile() {
        return true;
    }

    /** 是否为 CMSIS-DAP (DAPLink) SWD 烧录目标。 */
    public boolean isSwd() {
        return protocol == Protocol.SWD;
    }

    /** 是否为 ESP32 系列（串口 ROM Bootloader）。 */
    public boolean isEsp() {
        return protocol == Protocol.ESP;
    }

    /** ESP32 系列内部型号枚举（烧录器使用）；非 ESP32 系列返回 null。 */
    public Esp32Chip espChip() {
        return Esp32Chip.fromBoardTarget(this);
    }

    /**
     * ESP32 系列芯片参数（对齐 esptool targets/*.py 的常量）。
     * 只列 App 支持的 5 个型号。
     */
    public enum Esp32Chip {
        ESP32("ESP32", 0, 0x00F01D83, 0x1000, "esp32"),
        ESP32S2("ESP32-S2", 2, 0x000007C6, 0x1000, "esp32s2"),
        ESP32S3("ESP32-S3", 9, 0, 0x0000, "esp32s3"),
        ESP32C3("ESP32-C3", 5, 0, 0x0000, "esp32c3"),
        ESP32C6("ESP32-C6", 13, 0, 0x0000, "esp32c6");

        public final String label;
        public final int imageChipId;
        public final int magicValue;     // 0 表示该型号没有 magic，需用 GET_SECURITY_INFO 的 chip_id
        public final int bootloaderOffset;
        public final String fqbnBoard;    // FQBN 第三段

        Esp32Chip(String label, int imageChipId, int magicValue, int bootloaderOffset, String fqbnBoard) {
            this.label = label; this.imageChipId = imageChipId; this.magicValue = magicValue;
            this.bootloaderOffset = bootloaderOffset; this.fqbnBoard = fqbnBoard;
        }

        public static Esp32Chip fromBoardTarget(BoardTarget b) {
            if (b == null) return null;
            switch (b) {
                case ESP32: return ESP32;
                case ESP32S2: return ESP32S2;
                case ESP32S3: return ESP32S3;
                case ESP32C3: return ESP32C3;
                case ESP32C6: return ESP32C6;
                default: return null;
            }
        }

        public static Esp32Chip byImageChipId(int id) {
            for (Esp32Chip c : values()) if (c.imageChipId == id) return c;
            return null;
        }

        public static Esp32Chip byMagic(int magic) {
            for (Esp32Chip c : values()) if (c.magicValue != 0 && c.magicValue == magic) return c;
            return null;
        }

        public static Esp32Chip byName(String name) {
            if (name == null) return null;
            for (Esp32Chip c : values()) if (c.label.equalsIgnoreCase(name) || c.fqbnBoard.equalsIgnoreCase(name)) return c;
            return null;
        }

        public BoardTarget boardTarget() {
            for (BoardTarget b : BoardTarget.values()) {
                if (fromBoardTarget(b) == this) return b;
            }
            return BoardTarget.ESP32;
        }
    }
}