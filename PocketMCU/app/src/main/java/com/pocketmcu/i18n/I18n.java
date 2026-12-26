package com.pocketmcu.i18n;

/**
 * App language switch (中文 / English).
 * Every user-visible Java string is wrapped with I18n.t("中文原文"): in Chinese mode it returns
 * the original text unchanged; in English mode EnCatalog maps it to the English translation.
 * 5.x: language preference is read at process start (MainActivity.onCreate) before any other class
 * touches these strings, so enum/static labels are initialised in the chosen language.
 */
public final class I18n {
    public static volatile boolean EN = false;

    private I18n() {}

    public static String t(String zh) {
        if (!EN || zh == null) return zh;
        String en = EnCatalog.get(zh);
        return en != null ? en : zh;
    }
}
