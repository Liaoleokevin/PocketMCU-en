package com.pocketmcu.flash;

/**
 * 串口 Transport 可选能力：运行期改波特率（ESP32 ROM 支持 CHANGE_BAUDRATE 提速）。
 * 测试替身可以不实现。
 */
public interface BaudChangeable {
    void setBaudRate(int baud) throws Exception;
}
