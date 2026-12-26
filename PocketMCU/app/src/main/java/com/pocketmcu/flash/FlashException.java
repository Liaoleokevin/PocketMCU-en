package com.pocketmcu.flash;

/** 烧录过程中的可读错误（中文消息）。 */
public class FlashException extends Exception {
    public FlashException(String message) { super(message); }
    public FlashException(String message, Throwable cause) { super(message, cause); }
}
