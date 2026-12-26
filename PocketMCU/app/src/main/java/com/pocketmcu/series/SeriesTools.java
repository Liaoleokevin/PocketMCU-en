package com.pocketmcu.series;

import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.series.ct117e.Ct117eTool;
import com.pocketmcu.series.esp32.Esp32Tool;
import com.pocketmcu.series.stm32.Stm32Tool;

/**
 * 系列工具包注册表：按选中的板型路由到对应系列（各自独立的编译 + 烧录实现）。
 */
public final class SeriesTools {

    private static final Esp32Tool ESP32 = new Esp32Tool();
    private static final Stm32Tool STM32 = new Stm32Tool();
    private static final Ct117eTool CT117E = new Ct117eTool();

    private SeriesTools() {}

    /** 选中哪个板型 → 用哪个系列的工具包。 */
    public static SeriesTool forBoard(BoardTarget board) {
        if (board == null) return CT117E;
        if (board.isEsp()) return ESP32;
        if (board.isSwd()) return board == BoardTarget.CT117E ? CT117E : STM32;
        return CT117E;
    }

    public static SeriesTool esp32() { return ESP32; }
    public static SeriesTool stm32() { return STM32; }
    public static SeriesTool ct117e() { return CT117E; }
}