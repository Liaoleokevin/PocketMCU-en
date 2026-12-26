package com.pocketmcu.flash;

/** 烧录器与设备之间的字节流抽象（USB 串口 / 测试替身）。 */
public interface Transport {
    void open() throws Exception;

    void close();

    /** 写出全部字节。 */
    void write(byte[] data) throws Exception;

    /**
     * 读取最多 maxLen 个字节，最多等待 timeoutMs 毫秒。
     * 超时返回已读到的数据（可能为空数组），不会返回 null。
     */
    byte[] read(int maxLen, int timeoutMs) throws Exception;
}
