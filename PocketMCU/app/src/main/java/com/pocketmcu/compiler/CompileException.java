package com.pocketmcu.compiler;


import com.pocketmcu.i18n.I18n;
/** 编译错误（带行号）。 */
public class CompileException extends RuntimeException {
    public final int line;

    public CompileException(String message) { this(message, 0); }

    public CompileException(String message, int line) {
        super(line > 0 ? (I18n.t("第 ") + line + I18n.t(" 行: ") + message) : message);
        this.line = line;
    }
}