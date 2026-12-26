package com.pocketmcu.usb;


import com.pocketmcu.i18n.I18n;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.pocketmcu.flash.BaudChangeable;
import com.pocketmcu.flash.FlashException;
import com.pocketmcu.flash.Resettable;
import com.pocketmcu.flash.Transport;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * 基于 usb-serial-for-android 的 USB 串口 Transport。
 * 支持 CH340 / CP2102 / PL2303 / FT232 / CDC-ACM 等常见开发板串口芯片。
 */
public final class UsbSerialTransport implements Transport, Resettable, BaudChangeable {

    /** 打开串口后如何复位目标芯片进入引导程序。 */
    public enum ResetMode {
        NONE,       // 不复位（由 Esp32Flasher / 调用方自己控制 DTR/RTS）
        ESP_RESET   // ESP32：DTR/RTS 组合进入 ROM 下载模式（esptool classic reset）
    }

    private final UsbManager usbManager;
    private final UsbDevice device;
    private final int baudRate;
    private final ResetMode resetMode;
    private final int postResetDelayMs;

    private UsbDeviceConnection connection;
    private UsbSerialPort port;

    public UsbSerialTransport(UsbManager usbManager, UsbDevice device, int baudRate,
                              ResetMode resetMode, int postResetDelayMs) {
        this.usbManager = usbManager;
        this.device = device;
        this.baudRate = baudRate;
        this.resetMode = resetMode;
        this.postResetDelayMs = postResetDelayMs;
    }

    public static UsbSerialPort findPort(UsbManager manager, UsbDevice device) {
        UsbSerialProber prober = UsbSerialProber.getDefaultProber();
        UsbSerialDriver drv = prober.probeDevice(device);
        if (drv == null) return null;
        List<UsbSerialPort> ports = drv.getPorts();
        return ports.isEmpty() ? null : ports.get(0);
    }

    @Override
    public void open() throws Exception {
        UsbSerialPort p = findPort(usbManager, device);
        if (p == null) {
            throw new FlashException(I18n.t("无法识别该 USB 设备的串口驱动（支持的芯片：CH340、CP2102、PL2303、FT232、CDC-ACM）"));
        }
        if (!usbManager.hasPermission(device)) {
            throw new FlashException(I18n.t("没有 USB 设备访问权限"));
        }
        connection = usbManager.openDevice(device);
        if (connection == null) throw new FlashException(I18n.t("打开 USB 设备失败"));
        port = p;
        port.open(connection);
        port.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
        try {
            port.setFlowControl(UsbSerialPort.FlowControl.NONE);
        } catch (Exception ignored) {
        }
        switch (resetMode) {
            case ESP_RESET:
                // 与 esptool / esp-pylib classic_bootloader_reset 一致
                try { bootloaderReset(); } catch (Exception ignored) {}
                break;
            case NONE:
            default:
                break;
        }
        if (postResetDelayMs > 0) Thread.sleep(postResetDelayMs);
        try { port.purgeHwBuffers(true, true); } catch (Exception ignored) {}
    }

    @Override
    public void close() {
        try {
            if (port != null) port.close();
        } catch (Exception ignored) {
        }
        try {
            if (connection != null) connection.close();
        } catch (Exception ignored) {
        }
        port = null;
        connection = null;
    }

    @Override
    public void setBaudRate(int baud) throws Exception {
        if (port == null) throw new FlashException(I18n.t("串口尚未打开"));
        port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
    }

    @Override
    public void write(byte[] data) throws Exception {
        if (port == null) throw new FlashException(I18n.t("串口尚未打开"));
        port.write(data, 5000);
    }

    @Override
    public byte[] read(int maxLen, int timeoutMs) throws Exception {
        if (port == null) throw new FlashException(I18n.t("串口尚未打开"));
        byte[] buf = new byte[maxLen];
        int n;
        try {
            n = port.read(buf, timeoutMs);
        } catch (IOException e) {
            // 部分驱动在超时时抛出异常，视为无数据
            return new byte[0];
        }
        if (n <= 0) return new byte[0];
        return Arrays.copyOf(buf, n);
    }

    // ====================== Resettable：ESP32 DTR/RTS 复位 ======================
    // 注意 usb-serial-for-android 的 setDTR/setRTS 与 pyserial 约定一致：
    // true = 有效（asserted，芯片侧电路把引脚拉低），false = 释放。

    @Override
    public boolean isUsbJtag() {
        try {
            return device.getVendorId() == 0x303A && device.getProductId() == 0x1001;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 进入 ROM 下载模式：
     *  - 外置 USB 转串口（CH340/CP2102 等）：classic reset —— DTR=IO0，RTS=EN
     *    IO0 高 → 拉低 EN → IO0 拉低 → 释放 EN → 释放 IO0（esptool 默认 0.1s / 0.05s）
     *  - 内置 USB-Serial/JTAG（VID 0x303A PID 0x1001）：usb_jtag_bootloader_reset
     */
    @Override
    public void bootloaderReset() throws Exception {
        if (port == null) throw new FlashException(I18n.t("串口尚未打开"));
        if (isUsbJtag()) {
            // esp-pylib usb_jtag_bootloader_reset（True = PIN_LOW 有效）
            port.setRTS(false); // PIN_HIGH
            port.setDTR(false); // PIN_HIGH  空闲
            Thread.sleep(100);
            port.setDTR(true);  // PIN_LOW   置 IO0
            port.setRTS(false);
            Thread.sleep(100);
            port.setRTS(true);  // PIN_LOW   复位
            port.setDTR(false); // PIN_HIGH
            port.setRTS(true);  // 重写 RTS，确保 DTR 变化被 CDC 设备处理
            Thread.sleep(100);
            port.setDTR(false); // PIN_HIGH
            port.setRTS(false); // PIN_HIGH  释放复位
        } else {
            // esp-pylib classic_bootloader_reset（True = PIN_LOW 有效；DTR=IO0，RTS=EN）
            port.setDTR(false); // IO0=HIGH（释放）
            port.setRTS(true);  // EN=LOW，芯片进入复位
            Thread.sleep(100);
            port.setDTR(true);  // IO0=LOW
            port.setRTS(false); // EN=HIGH，芯片出复位
            Thread.sleep(50);
            port.setDTR(false); // IO0=HIGH，结束
        }
    }

    /** 只拉 EN 复位，让芯片运行新固件（esp-pylib hard_reset）。 */
    @Override
    public void hardReset() throws Exception {
        if (port == null) throw new FlashException(I18n.t("串口尚未打开"));
        boolean jtag = isUsbJtag();
        int hold = jtag ? 200 : 100;
        port.setRTS(true);   // EN=LOW，芯片复位
        Thread.sleep(hold);
        port.setRTS(false);  // EN=HIGH，释放复位
        if (jtag) Thread.sleep(200);
    }
}
