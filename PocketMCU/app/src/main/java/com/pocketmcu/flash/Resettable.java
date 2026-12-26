package com.pocketmcu.flash;

/**
 * 串口 Transport 可选能力：控制 DTR/RTS 给 ESP32 做复位。
 * 由 UsbSerialTransport 实现；测试替身可以不实现。
 */
public interface Resettable {
    /** 当前串口是不是芯片内置的 USB-Serial/JTAG（VID=0x303A, PID=0x1001），复位时序不同。 */
    boolean isUsbJtag();

    /** 拉 IO0/EN 进入 ROM 下载模式（esptool classic_bootloader_reset / usb_jtag_bootloader_reset）。 */
    void bootloaderReset() throws Exception;

    /** 只拉 EN 复位，让芯片跑用户程序（esptool hard_reset）。 */
    void hardReset() throws Exception;
}