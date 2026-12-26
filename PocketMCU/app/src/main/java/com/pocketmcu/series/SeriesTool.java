package com.pocketmcu.series;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.flash.Esp32Flasher;
import com.pocketmcu.flash.Transport;
import com.pocketmcu.toolchain.ProotCompiler;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一个「系列工具包」：把同一系列开发板用到的 编译 + 读芯片/读板 + 烧录 收拢在一起。
 * 3.4.0 起重构为按系列分包（4.0.0）：
 * <ul>
 *   <li>{@code series.esp32.Esp32Tool}   —— ESP32 系列：arduino-esp32 核心编译 + 串口 ROM Bootloader（esptool 协议）烧录</li>
 *   <li>{@code series.stm32.Stm32Tool}   —— STM32 系列：ST 核心按芯片选 FQBN 编译 + SWD 寄存器级烧录</li>
 *   <li>{@code series.ct117e.Ct117eTool} —— 蓝桥杯 CT117E-M4：ST 核心 G431RB 编译 + SWD FLM 烧录（已验证路径）</li>
 * </ul>
 * 界面选中哪个板型，{@link SeriesTools#forBoard(BoardTarget)} 就返回对应系列的工具，编译/检测/烧录只走它自己的实现。
 */
public interface SeriesTool {

    /** 日志回调（烧录/编译过程）。 */
    interface Log {
        void log(String line);
        default void stage(String name, int done, int total) {}
        default boolean cancelled() { return false; }
    }

    /** 只读探测结果（不改芯片状态、不擦写）。 */
    final class ProbeResult {
        public boolean ok;               // 探测成功且通过校验
        public String error;             // 失败原因（给用户看）
        public String chip = "";         // 芯片名
        public int devId = -1;           // STM32: DBGMCU_IDCODE 低 12 位
        public int flashKb = -1;         // Flash 容量（KB）
        public String fqbn;              // 该芯片对应的编译目标
        public String suggestBoardKey;   // 建议切换的板型 key（如 ESP32 型号不一致、G431 选成 STM32 系列）
        public boolean detected = false; // 已经读到芯片（但可能不在支持范围/不可烧）
        public boolean unsupported = false; // 型号不在支持范围
        public boolean notFlashable = false; // 只识别、不支持烧录
        public boolean hseTested = false;   // 是否做过外部晶振（HSE）起振检测
        public boolean hseOk = false;       // 外部晶振是否能正常起振
    }

    /** 系列 ID：esp32 / stm32 / ct117e */
    String id();

    /** 给用户看的系列工具名，例如「ESP32 系列工具」 */
    String title();

    /** 编译器描述（日志用），例如「arduino-cli + arduino-esp32 3.3.13」 */
    String compiler();

    /** 是否走 USB 串口（true: ESP32 串口 ROM Bootloader；false: CMSIS-DAP SWD 调试器） */
    boolean usesSerial();

    /** 这个板型是否归本工具包处理。 */
    boolean handles(BoardTarget board);

    /**
     * 读开发板 + 读芯片（只读，不擦写）。
     * @param board 当前选中的板型；检测场景传 null 表示只识别不比对。
     */
    ProbeResult probe(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, Log log);

    /** 编译草图（.ino 或文件夹草图）。 */
    ProotCompiler.Result compile(ProotCompiler proot, String base, File sketchDir, boolean wholeFolder,
                                 String mainInoName, String fqbn, BoardTarget board,
                                 ProotCompiler.Callback cb, AtomicBoolean cancel);

    /** SWD 系列：把整片镜像烧进目标芯片（CMSIS-DAP）。非 SWD 系列抛异常。 */
    void flashSwd(Context ctx, UsbManager um, UsbDevice dev, BoardTarget board, byte[] image, Log log) throws Exception;

    /** 串口系列（ESP32）：进入下载模式并按偏移写入多镜像。非串口系列抛异常。 */
    void flashSerial(Transport t, BoardTarget board, List<Esp32Flasher.Image> images, Log log) throws Exception;
}