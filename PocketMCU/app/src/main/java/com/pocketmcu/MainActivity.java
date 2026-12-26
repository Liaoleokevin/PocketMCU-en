package com.pocketmcu;


import com.pocketmcu.i18n.I18n;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.pocketmcu.clock.ClockPresets;
import com.pocketmcu.compiler.IntelHex;
import com.pocketmcu.diag.BoardDetector;
import com.pocketmcu.diag.Preflight;
import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.flash.Esp32Flasher;
import com.pocketmcu.flash.FlashException;
import com.pocketmcu.series.SeriesTool;
import com.pocketmcu.series.SeriesTools;
import com.pocketmcu.toolchain.ProotCompiler;
import com.pocketmcu.usb.UsbSerialTransport;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * PocketMCU 主界面：WebView（CodeMirror 编辑器）+ JavaScript 桥。
 * 4.0.0：App 只内置三个系列工具包（ESP32 系列 / STM32 系列 / 蓝桥杯 CT117E），
 * 全部走 proot + arduino-cli 编译；选哪个系列的开发板，就只调用该系列自己的检测、编译、烧录实现（SeriesTools）。
 */
public class MainActivity extends Activity {

    private static final String TAG = "PocketMCU";
    private static final String ACTION_USB_PERMISSION = "com.pocketmcu.USB_PERMISSION";
    private static final int REQ_IMPORT = 1001;
    private static final int REQ_IMAGE = 1002;
    private static final String[] ALLOWED_EXT = {"ino", "h", "hpp", "c", "cpp", "txt", "hex", "bin"};

    private WebView webView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();

    private File sketchDir;
    private File buildDir;
    private ProotCompiler proot;

    private final AtomicBoolean flashing = new AtomicBoolean(false);
    private final AtomicBoolean cancelFlash = new AtomicBoolean(false);
    private final AtomicBoolean compiling = new AtomicBoolean(false);
    private final AtomicBoolean cancelCompile = new AtomicBoolean(false);

    // 串口监视器状态
    private final Object monLock = new Object();
    private volatile boolean monitorOpen = false;
    private UsbSerialPort monPort;
    private Thread monThread;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 语言必须在任何类加载界面文字之前设置：BoardTarget 等枚举/静态标签在此之后才会初始化
        I18n.EN = getSharedPreferences("pocketmcu", MODE_PRIVATE).getBoolean("lang_en", false);
        installCrashHandler();
        super.onCreate(savedInstanceState);
        sketchDir = new File(getFilesDir(), "sketches");
        buildDir = new File(getFilesDir(), "build");
        if (!sketchDir.exists()) sketchDir.mkdirs();
        if (!buildDir.exists()) buildDir.mkdirs();
        proot = new ProotCompiler(this, sketchDir, buildDir);
        seedSamplesIfNeeded();
        seedCt117eSample();

        webView = new WebView(this);
        setContentView(webView);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(false);
        s.setTextZoom(100);
        webView.setBackgroundColor(0xFF0D1117);
        webView.addJavascriptInterface(new Bridge(), "PocketMCU");
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                Log.d(TAG, "console: " + m.message() + " @" + m.lineNumber());
                return true;
            }
        });
        webView.loadUrl("file:///android_asset/www/index.html");
    }

    // ======================= 示例文件 =======================

    private void seedSamplesIfNeeded() {
        if (getSharedPreferences("pocketmcu", MODE_PRIVATE).getBoolean("seeded", false)) return;
        // 4.0.0 起不再附带旧 AVR（Uno/Nano）示例，只留一个 ESP32 系列通用的 LED 闪烁示例
        writeSample("ESP32_Blink.ino",
                I18n.t("// PocketMCU 示例：ESP32 系列 LED 闪烁\n") +
                I18n.t("// GPIO2 是多数 ESP32 开发板的板载 LED 引脚；请把 [开发板] 选为对应的 ESP32 型号\n") +
                "void setup() {\n" +
                "  Serial.begin(115200);\n" +
                "  pinMode(2, OUTPUT);\n" +
                "  Serial.println(\"PocketMCU ready\");\n" +
                "}\n" +
                "\n" +
                "void loop() {\n" +
                "  digitalWrite(2, HIGH);\n" +
                "  Serial.println(\"ON\");\n" +
                "  delay(500);\n" +
                "  digitalWrite(2, LOW);\n" +
                "  Serial.println(\"OFF\");\n" +
                "  delay(500);\n" +
                "}\n");
        getSharedPreferences("pocketmcu", MODE_PRIVATE).edit().putBoolean("seeded", true).apply();
    }

    private void seedCt117eSample() {
        android.content.SharedPreferences sp = getSharedPreferences("pocketmcu", MODE_PRIVATE);
        if (sp.getBoolean("seeded_ct117e", false)) return;
        writeSample("CT117E_LED.ino",
                I18n.t("// 蓝桥杯嵌入式竞赛板 CT117E-M4 (STM32G431RBT6) 示例\n") +
                I18n.t("// LD1 接 PC8，8 个 LED 经 74HC573 锁存器驱动，锁存端 PD2\n") +
                I18n.t("// 板载 USB 转串口接 USART1: PA9(TX) / PA10(RX)，可用「串口监视」115200 查看\n") +
                "HardwareSerial SerialU1(PA10, PA9);\n" +
                "\n" +
                "void latchLeds() {\n" +
                "  digitalWrite(PD2, HIGH);\n" +
                "  delayMicroseconds(2);\n" +
                "  digitalWrite(PD2, LOW);\n" +
                "}\n" +
                "\n" +
                "void setup() {\n" +
                "  SerialU1.begin(115200);\n" +
                "  pinMode(PD2, OUTPUT);\n" +
                "  pinMode(PC8, OUTPUT);\n" +
                "  SerialU1.println(\"CT117E-M4 ready\");\n" +
                "}\n" +
                "\n" +
                "void loop() {\n" +
                I18n.t("  digitalWrite(PC8, LOW);   // 点亮 LD1（低电平点亮）\n") +
                "  latchLeds();\n" +
                "  SerialU1.println(\"LD1 ON\");\n" +
                "  delay(500);\n" +
                "  digitalWrite(PC8, HIGH);\n" +
                "  latchLeds();\n" +
                "  SerialU1.println(\"LD1 OFF\");\n" +
                "  delay(500);\n" +
                "}\n");
        sp.edit().putBoolean("seeded_ct117e", true).apply();
    }

    private void writeSample(String name, String content) {
        try {
            File f = new File(sketchDir, name);
            if (!f.exists()) {
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "write sample failed: " + name, e);
        }
    }

    // ======================= JS -> Java 桥 =======================

    private class Bridge {

        @JavascriptInterface
        public String listFiles() {
            try {
                JSONArray arr = new JSONArray();
                JSONArray folders = new JSONArray();
                File[] fs = sketchDir.listFiles();
                List<File> list = new ArrayList<>();
                List<File> dirs = new ArrayList<>();
                if (fs != null) {
                    for (File f : fs) {
                        if (f.getName().startsWith(".")) continue;
                        if (f.isFile()) list.add(f);
                        else if (f.isDirectory()) dirs.add(f);
                    }
                }
                Collections.sort(list, (a, b) -> {
                    boolean ai = a.getName().toLowerCase().endsWith(".ino");
                    boolean bi = b.getName().toLowerCase().endsWith(".ino");
                    if (ai != bi) return ai ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                });
                Collections.sort(dirs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File f : list) {
                    JSONObject o = new JSONObject();
                    o.put("name", f.getName());
                    o.put("size", f.length());
                    arr.put(o);
                }
                for (File d : dirs) {
                    JSONObject o = new JSONObject();
                    o.put("name", d.getName());
                    JSONArray fa = new JSONArray();
                    File[] kids = d.listFiles();
                    List<File> kl = new ArrayList<>();
                    if (kids != null) {
                        for (File k : kids) if (k.isFile() && !k.getName().startsWith(".")) kl.add(k);
                    }
                    final String dname = d.getName();
                    Collections.sort(kl, (a, b) -> {
                        boolean am = a.getName().equalsIgnoreCase(dname + ".ino");
                        boolean bm = b.getName().equalsIgnoreCase(dname + ".ino");
                        if (am != bm) return am ? -1 : 1;
                        return a.getName().compareToIgnoreCase(b.getName());
                    });
                    for (File k : kl) {
                        JSONObject fo = new JSONObject();
                        fo.put("name", k.getName());
                        fo.put("size", k.length());
                        fo.put("main", k.getName().equalsIgnoreCase(dname + ".ino"));
                        fa.put(fo);
                    }
                    o.put("files", fa);
                    folders.put(o);
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("files", arr);
                r.put("folders", folders);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String readFile(String name) {
            try {
                File f = safeFile(name);
                if (f == null || !f.exists()) return errMsg(I18n.t("文件不存在: ") + name);
                if (name.toLowerCase().endsWith(".bin")) return errMsg(I18n.t("二进制文件无法在编辑器中打开，请直接选择它进行烧录"));
                if (f.length() > 2 * 1024 * 1024) return errMsg(I18n.t("文件过大（超过 2 MB），无法在编辑器中打开"));
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0;
                    while (off < buf.length) {
                        int n = in.read(buf, off, buf.length - off);
                        if (n < 0) break;
                        off += n;
                    }
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("content", new String(buf, StandardCharsets.UTF_8));
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String writeFile(String name, String content) {
            try {
                File f = safeFile(name);
                if (f == null) return errMsg(I18n.t("非法文件名"));
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String newFile(String name) {
            try {
                String clean = name == null ? "" : name.trim().replace('\\', '/');
                if (clean.isEmpty()) return errMsg(I18n.t("文件名不能为空"));
                if (clean.length() > 96) return errMsg(I18n.t("文件名过长"));
                if (clean.contains("..")) return errMsg(I18n.t("文件名不能包含 .."));
                if (clean.startsWith(".")) return errMsg(I18n.t("文件名不能以 . 开头"));
                String folder = null, fname = clean;
                int sl = clean.indexOf('/');
                if (sl >= 0) {
                    folder = clean.substring(0, sl);
                    fname = clean.substring(sl + 1);
                    if (!isValidFolderName(folder))
                        return errMsg(I18n.t("文件夹名只能用英文字母、数字、下划线，且以字母或下划线开头"));
                    if (!new File(sketchDir, folder).isDirectory()) return errMsg(I18n.t("文件夹不存在: ") + folder);
                }
                if (fname.contains("/") || fname.contains("\\")) return errMsg(I18n.t("文件名不能包含路径字符"));
                if (fname.isEmpty()) return errMsg(I18n.t("文件名不能为空"));
                if (fname.length() > 64) return errMsg(I18n.t("文件名过长"));
                if (fname.startsWith(".")) return errMsg(I18n.t("文件名不能以 . 开头"));
                String ext = extOf(fname);
                if (!Arrays.asList(ALLOWED_EXT).contains(ext))
                    return errMsg(I18n.t("不支持的文件类型，可用扩展名: .ino .h .c .cpp .txt .hex .bin"));
                File dir = folder == null ? sketchDir : new File(sketchDir, folder);
                File f = new File(dir, fname);
                if (f.exists()) return errMsg(I18n.t("文件已存在: ") + clean);
                if (folder == null && ext.equals("ino") && new File(sketchDir, baseName(fname)).isDirectory())
                    return errMsg(I18n.t("已有同名文件夹「") + baseName(fname) + I18n.t("」，请打开该文件夹在里面新建文件"));
                String content = "";
                if (ext.equals("ino")) {
                    content = folder == null
                            ? I18n.t("void setup() {\n  // 在这里写一次性的初始化代码\n  pinMode(LED_BUILTIN, OUTPUT);\n}\n\nvoid loop() {\n  // 这里会不断循环执行\n}\n")
                            : "// " + folder + I18n.t(" 的附加草图文件：会和同文件夹里的其它 .ino 合并编译\n// 可以在里面定义函数/变量，供主文件 ") + folder + I18n.t(".ino 调用\n");
                }
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("name", clean);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 新建文件夹草图：创建 <name>/<name>.ino（主文件必须与文件夹同名，Arduino 的要求）。 */
        @JavascriptInterface
        public String newFolder(String name) {
            try {
                String clean = name == null ? "" : name.trim();
                if (clean.isEmpty()) return errMsg(I18n.t("文件夹名不能为空"));
                if (!isValidFolderName(clean))
                    return errMsg(I18n.t("文件夹名只能用英文字母、数字、下划线，以字母或下划线开头，最长 32 个字符"));
                File d = new File(sketchDir, clean);
                if (d.exists()) return errMsg(I18n.t("已存在同名文件夹: ") + clean);
                if (new File(sketchDir, clean + ".ino").exists())
                    return errMsg(I18n.t("已存在同名文件 ") + clean + I18n.t(".ino，请换一个名字"));
                if (!d.mkdirs()) return errMsg(I18n.t("无法创建文件夹"));
                File main = new File(d, clean + ".ino");
                String content = I18n.t("// 主文件：必须与文件夹同名（Arduino 的要求）\n")
                        + I18n.t("// 同文件夹里的其它 .ino 会合并编译，.h / .cpp 也会一起参与编译\n")
                        + I18n.t("void setup() {\n  // 初始化\n}\n\nvoid loop() {\n  // 主循环\n}\n");
                try (FileOutputStream fos = new FileOutputStream(main)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("name", clean);
                r.put("main", clean + ".ino");
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 删除整个文件夹草图（连同里面的所有文件）。 */
        @JavascriptInterface
        public String deleteFolder(String name) {
            try {
                String clean = name == null ? "" : name.trim();
                if (!isValidFolderName(clean)) return errMsg(I18n.t("非法文件夹名"));
                File d = new File(sketchDir, clean);
                if (!d.isDirectory()) return errMsg(I18n.t("文件夹不存在: ") + clean);
                deleteTree(d);
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String deleteFile(String name) {
            try {
                File f = safeFile(name);
                if (f == null || !f.exists()) return errMsg(I18n.t("文件不存在"));
                if (f.isDirectory()) return errMsg(I18n.t("这是文件夹，请删除整个文件夹"));
                if (!f.delete()) return errMsg(I18n.t("删除失败"));
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String listBoards() {
            try {
                JSONArray arr = new JSONArray();
                for (BoardTarget b : BoardTarget.values()) {
                    JSONObject o = new JSONObject();
                    o.put("key", b.key);
                    o.put("label", b.label);
                    o.put("canCompile", b.canCompile());
                    o.put("asyncCompile", b.usesProotCompiler());
                    o.put("prootReady", b.usesProotCompiler() ? proot.isPreparedFor(b) : true);
                    o.put("protocol", b.protocol.name());
                    o.put("baud", b.baudRate);
                    o.put("seriesTool", SeriesTools.forBoard(b).title());
                    arr.put(o);
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("boards", arr);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String compileFile(String name, String boardKey) {
            try {
                File f = safeFile(name);
                if (f == null || !f.exists()) return errMsg(I18n.t("文件不存在: ") + name);
                if (!name.toLowerCase().endsWith(".ino")) return errMsg(I18n.t("只能编译 .ino 草图文件"));
                final BoardTarget board = BoardTarget.fromKey(boardKey);
                if (board.usesProotCompiler()) {
                    return compileProot(name, board);
                }
                return errMsg(board.label + I18n.t(" 不支持编译"));
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String flashFile(String name, String boardKey) {
            try {
                if (flashing.get()) return errMsg(I18n.t("正在烧录中，请稍候"));
                final BoardTarget board = BoardTarget.fromKey(boardKey);
                final File f = safeFile(name);
                if (f == null || !f.exists()) return errMsg(I18n.t("文件不存在: ") + name);
                if (board.isSwd()) {
                    return flashSwd(f, name, board);
                }
                if (board.isEsp()) {
                    return flashEsp32(f, name, board);
                }
                return errMsg(I18n.t("未知的板型: ") + boardKey);
            } catch (Exception e) {
                return err(e);
            }
        }

        /** STM32 / 蓝桥杯：通过 proot + arduino-cli 异步编译，进度/结果用 onCompileEvent 推送。 */
        private String compileProot(String name, final BoardTarget board) {
            if (compiling.get()) return errMsg(I18n.t("正在编译中，请稍候"));
            final String folder = folderOf(name);
            final String base = folder != null ? folder : baseName(name);
            final boolean wholeFolder = folder != null;   // 文件夹草图：编译文件夹里全部 .ino/.h/.cpp
            final File srcDir = wholeFolder ? new File(sketchDir, folder) : sketchDir;
            compiling.set(true);
            cancelCompile.set(false);
            exec.execute(() -> {
                try {
                    sendCompileLog(I18n.t("▶ 检测编译环境"), "accent");
                    Preflight.Report env = Preflight.checkEnv(MainActivity.this, board);
                    for (Preflight.Item it : env.items) {
                        sendCompileLog((it.level >= 2 ? "✗ " : it.level == 1 ? "⚠ " : "✓ ") + it.label + " — " + it.detail,
                                it.level >= 2 ? "err" : it.level == 1 ? "warn" : "ok");
                    }
                    if (env.fatal) {
                        sendCompileError(I18n.t("检测未通过：") + env.fatalReason);
                        compiling.set(false);
                        return;
                    }
                    final SeriesTool tool = SeriesTools.forBoard(board);
                    String fqbn = board.fqbn;
                    if (tool == SeriesTools.stm32()) {
                        sendCompileLog(I18n.t("▶ 调用「") + tool.title() + I18n.t("」：读取芯片型号决定编译目标"), "accent");
                        String[] got = detectStm32ForCompile();
                        if (got == null) {
                            sendCompileError(I18n.t("没有读到 STM32 芯片型号：请插好 CMSIS-DAP 调试器与目标板后重试（STM32 系列的编译目标按芯片自动选择）"));
                            compiling.set(false);
                            return;
                        }
                        fqbn = got[1];
                    }
                    if (wholeFolder) {
                        File[] kids = srcDir.listFiles();
                        int n = 0;
                        StringBuilder names = new StringBuilder();
                        if (kids != null) for (File k : kids) {
                            if (k.isFile() && !k.getName().startsWith(".")) {
                                if (n > 0) names.append(" ");
                                names.append(k.getName());
                                n++;
                            }
                        }
                        sendCompileLog(I18n.t("▶ 文件夹草图 ") + folder + I18n.t("/ 共 ") + n + I18n.t(" 个文件，整文件夹合并编译（入口：") + fileNameOf(name) + I18n.t("）"), "accent");
                    }
                    sendCompileLog(I18n.t("▶ 调用「") + tool.title() + I18n.t("」编译 ") + name + I18n.t("（") + tool.compiler() + I18n.t("）"), "accent");
                    ProotCompiler.Result r = tool.compile(proot, base, srcDir, wholeFolder,
                            wholeFolder ? fileNameOf(name) : null, fqbn, board, new ProotCompiler.Callback() {
                        @Override public void log(String line) { sendCompileLog(line, "info"); }
                        @Override public void stage(String stage, int done, int total) { sendCompileStage(stage, done, total); }
                        @Override public boolean cancelled() { return cancelCompile.get(); }
                    }, cancelCompile);
                    if (r.ok) {
                        String disp = wholeFolder ? (folder + I18n.t("（文件夹草图）")) : name;
                        sendCompileDone(base, disp, r.flashBytes, r.ramBytes, r.timeMs,
                                r.binFile != null && r.binFile.exists(), r.hexFile != null && r.hexFile.exists(),
                                r.cpuPercent, r.cpuSeconds, r.peakRssKb, r.cores, r.peakProcs);
                    } else {
                        sendCompileError(r.error);
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "compileProot failed", t);
                    sendCompileError(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                } finally {
                    compiling.set(false);
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("async", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** SWD 类（蓝桥杯 CT117E / STM32 系列）：检测（编译环境 + 板子芯片）→ 编译（.ino）→ SWD 烧录。 */
        private String flashSwd(final File f, final String name, final BoardTarget board) {
            if (compiling.get()) return errMsg(I18n.t("正在编译中，请稍候"));
            final String lower = name.toLowerCase();
            if (!(lower.endsWith(".ino") || lower.endsWith(".bin") || lower.endsWith(".hex"))) {
                return errMsg(board.label + I18n.t(" 只能烧录 .ino 草图（自动编译）或 .bin / .hex 固件"));
            }
            cancelFlash.set(false);
            cancelCompile.set(false);
            flashing.set(true);
            runOnUiThread(() -> getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            final String folder = folderOf(name);
            final String base = folder != null ? folder : baseName(name);
            final boolean wholeFolder = folder != null;
            final File srcDir = wholeFolder ? new File(sketchDir, folder) : sketchDir;
            final String label = name;
            exec.execute(() -> {
                boolean compiledHere = false;
                try {
                    // ===== 检测环节 =====
                    sendFlashLog(I18n.t("▶ 检测环节：编译环境 + 开发板"));
                    Preflight.Report env = Preflight.checkEnv(MainActivity.this, board);
                    for (Preflight.Item it : env.items) {
                        sendFlashLog((it.level >= 2 ? "✗ " : it.level == 1 ? "⚠ " : "✓ ") + it.label + " — " + it.detail);
                    }
                    if (env.fatal) {
                        sendFlashError(I18n.t("检测未通过：") + env.fatalReason + I18n.t("\n（已停止，未做任何擦写）"));
                        return;
                    }
                    String probeErr = probeDevice(board, true);
                    if (probeErr != null) {
                        sendFlashError(probeErr + I18n.t("\n（已停止，未做任何擦写）"));
                        return;
                    }
                    final String fqbn = board == BoardTarget.CT117E ? BoardTarget.CT117E.fqbn : lastProbeFqbn;
                    if (fqbn == null && lower.endsWith(".ino")) {
                        sendFlashError(I18n.t("这颗芯片在当前环境里没有对应的编译目标（FQBN），无法为它编译 .ino；\n")
                                + I18n.t("可以改烧已经编译好的 .bin，或更换受支持的芯片（F0/F1/F3/F4/G0/G4/L0/L1 常见型号）"));
                        return;
                    }
                    byte[] image;
                    if (lower.endsWith(".ino")) {
                        compiling.set(true);
                        compiledHere = true;
                        SeriesTool tool = SeriesTools.forBoard(board);
                        sendFlashLog(I18n.t("▶ 调用「") + tool.title() + I18n.t("」编译 ") + (wholeFolder ? (folder + I18n.t("/（文件夹草图）")) : name) + I18n.t("（") + tool.compiler() + I18n.t("）"));
                        ProotCompiler.Result r = tool.compile(proot, base, srcDir, wholeFolder,
                                wholeFolder ? fileNameOf(name) : null, fqbn, board, new ProotCompiler.Callback() {
                            @Override public void log(String line) { sendFlashLog(line); }
                            @Override public void stage(String stage, int done, int total) { sendFlashStage(stage, done, total); }
                            @Override public boolean cancelled() { return cancelFlash.get(); }
                        }, cancelFlash);
                        compiling.set(false);
                        if (!r.ok) {
                            sendFlashError(I18n.t("编译失败: ") + r.error);
                            return;
                        }
                        sendFlashLog(I18n.t("✓ 编译成功 Flash ") + r.flashBytes + I18n.t(" 字节，RAM ") + r.ramBytes
                                + I18n.t(" 字节，用时 ") + r.timeMs + " ms");
                        sendFlashLog(String.format(java.util.Locale.US,
                                I18n.t("  编译资源：CPU 平均 %.0f%%（约 %.2f 核 / 共 %d 核）· CPU 时间 %.1f s · 内存峰值 %.1f MB"),
                                r.cpuPercent, r.cpuSeconds * 1000.0 / Math.max(1, r.timeMs),
                                r.cores, r.cpuSeconds, r.peakRssKb / 1024.0));
                        image = readAll(r.binFile);
                    } else if (lower.endsWith(".bin")) {
                        image = readAll(f);
                    } else {
                        IntelHex.Image img = IntelHex.parse(new String(readAll(f), StandardCharsets.UTF_8));
                        if (img.baseAddress > BoardTarget.CT117E.offset) {
                            int pad = img.baseAddress - BoardTarget.CT117E.offset;
                            byte[] full = new byte[pad + img.data.length];
                            Arrays.fill(full, (byte) 0xFF);
                            System.arraycopy(img.data, 0, full, pad, img.data.length);
                            image = full;
                        } else {
                            image = img.data;
                        }
                    }
                    if (image == null || image.length == 0) {
                        sendFlashError(I18n.t("镜像为空"));
                        return;
                    }
                    sendFlashLog(I18n.t("镜像 ") + image.length + I18n.t(" 字节 → ") + board.label + I18n.t("（SWD / CMSIS-DAP）"));
                    flashImageToBoard(image, board);
                } catch (com.pocketmcu.compiler.CompileException ce) {
                    sendFlashError(I18n.t("HEX 文件解析失败: ") + ce.getMessage());
                } catch (Throwable t) {
                    Log.e(TAG, "swd flash failed", t);
                    String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    sendFlashError(msg);
                } finally {
                    flashing.set(false);
                    if (compiledHere) compiling.set(false);
                    runOnUiThread(() -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** ESP32 系列：调用「ESP32 系列工具」——检测（编译环境 + 串口读芯片）→ 编译出多镜像（.ino）→ 串口 ROM Bootloader 烧录。 */
        private String flashEsp32(final File f, final String name, final BoardTarget board) {
            final String lower = name.toLowerCase();
            if (!(lower.endsWith(".ino") || lower.endsWith(".bin"))) {
                return errMsg(board.label + I18n.t(" 只能烧录 .ino 草图（自动编译）或 .bin 镜像"));
            }
            final SeriesTool tool = SeriesTools.forBoard(board);
            cancelFlash.set(false);
            cancelCompile.set(false);
            flashing.set(true);
            runOnUiThread(() -> getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            final String folder = folderOf(name);
            final String base = folder != null ? folder : baseName(name);
            final boolean wholeFolder = folder != null;
            final File srcDir = wholeFolder ? new File(sketchDir, folder) : sketchDir;
            final String label = name;
            exec.execute(() -> {
                boolean compiledHere = false;
                try {
                    sendFlashLog(I18n.t("▶ 调用「") + tool.title() + I18n.t("」（编译：") + tool.compiler() + I18n.t(" · 烧录：USB 串口 ROM Bootloader）"));
                    sendFlashLog(I18n.t("▶ 检测环节：编译环境 + 开发板（") + board.label + I18n.t("）"));
                    Preflight.Report env = Preflight.checkEnv(MainActivity.this, board);
                    for (Preflight.Item it : env.items) {
                        sendFlashLog((it.level >= 2 ? "✗ " : it.level == 1 ? "⚠ " : "✓ ") + it.label + " — " + it.detail);
                    }
                    if (env.fatal) {
                        sendFlashError(I18n.t("检测未通过：") + env.fatalReason + I18n.t("\n（已停止，未做任何擦写）"));
                        return;
                    }
                    String probeErr = probeDevice(board, true);
                    if (probeErr != null) {
                        sendFlashError(probeErr + I18n.t("\n（已停止，未做任何擦写）"));
                        return;
                    }
                    final List<Esp32Flasher.Image> images = new ArrayList<>();
                    if (lower.endsWith(".ino")) {
                        compiling.set(true);
                        compiledHere = true;
                        sendFlashLog(I18n.t("▶ 调用「") + tool.title() + I18n.t("」编译 ") + (wholeFolder ? (folder + I18n.t("/（文件夹草图）")) : name));
                        ProotCompiler.Result r = tool.compile(proot, base, srcDir, wholeFolder,
                                wholeFolder ? fileNameOf(name) : null, board.fqbn, board, new ProotCompiler.Callback() {
                            @Override public void log(String line) { sendFlashLog(line); }
                            @Override public void stage(String stage, int done, int total) { sendFlashStage(stage, done, total); }
                            @Override public boolean cancelled() { return cancelFlash.get(); }
                        }, cancelFlash);
                        compiling.set(false);
                        if (!r.ok) {
                            sendFlashError(I18n.t("编译失败: ") + r.error);
                            return;
                        }
                        sendFlashLog(I18n.t("✓ 编译成功 Flash ") + r.flashBytes + I18n.t(" 字节，RAM ") + r.ramBytes
                                + I18n.t(" 字节，用时 ") + r.timeMs + " ms");
                        sendFlashLog(String.format(java.util.Locale.US,
                                I18n.t("  编译资源：CPU 平均 %.0f%%（约 %.2f 核 / 共 %d 核）· CPU 时间 %.1f s · 内存峰值 %.1f MB"),
                                r.cpuPercent, r.cpuSeconds * 1000.0 / Math.max(1, r.timeMs),
                                r.cores, r.cpuSeconds, r.peakRssKb / 1024.0));
                        images.addAll(r.images);
                    } else {
                        images.add(new Esp32Flasher.Image(0, readAll(f), f.getName()));
                    }
                    if (images.isEmpty()) {
                        sendFlashError(I18n.t("没有可烧录的镜像"));
                        return;
                    }
                    UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
                    UsbSerialDriver driver = findSerialDriver(um);
                    if (driver == null) {
                        sendFlashError(I18n.t("未检测到 USB 串口设备。请用能传数据的 OTG 线把 ESP32 板接到手机，重新插拔后再试。"));
                        return;
                    }
                    UsbDevice dev = driver.getDevice();
                    sendFlashLog(I18n.t("串口设备: ") + safeDeviceName(dev) + " @ " + board.baudRate + " bps");
                    if (!ensureUsbPermission(um, dev)) {
                        sendFlashError(I18n.t("USB 权限被拒绝，无法访问开发板串口"));
                        return;
                    }
                    UsbSerialTransport transport = new UsbSerialTransport(um, dev, board.baudRate,
                            UsbSerialTransport.ResetMode.NONE, 0);
                    try {
                        transport.open();
                        tool.flashSerial(transport, board, images, new SeriesTool.Log() {
                            @Override public void log(String line) { sendFlashLog(line); }
                            @Override public void stage(String s, int done, int total) { sendFlashStage(s, done, total); }
                            @Override public boolean cancelled() { return cancelFlash.get(); }
                        });
                    } finally {
                        try { transport.close(); } catch (Exception ignored) {}
                    }
                    int total = 0;
                    for (Esp32Flasher.Image im : images) total += im.data.length;
                    sendFlashDone(I18n.t("烧录完成，共写入 ") + total + I18n.t(" 字节到 ") + board.label + I18n.t("（") + label + I18n.t("）"));
                } catch (Throwable t) {
                    Log.e(TAG, "esp32 flash failed", t);
                    String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    sendFlashError(msg);
                } finally {
                    flashing.set(false);
                    if (compiledHere) compiling.set(false);
                    runOnUiThread(() -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String stopFlash() {
            cancelFlash.set(true);
            cancelCompile.set(true);
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 上次启动崩溃记录（没有则返回空串）。 */
        @JavascriptInterface
        public String lastCrash() {
            try {
                File f = crashFile();
                if (!f.exists()) return "";
                String txt = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
                f.renameTo(new File(f.getParentFile(), "crash.prev.log"));
                return txt.length() > 4000 ? txt.substring(0, 4000) : txt;
            } catch (Throwable t) {
                return "";
            }
        }

        /** 编译环境自检（同步、很快）：返回 JSON，前端把每项打印出来。 */
        @JavascriptInterface
        public String preflight(String boardKey) {
            try {
                BoardTarget board = BoardTarget.fromKey(boardKey);
                return Preflight.checkEnv(MainActivity.this, board).toJson().toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 自动识别插上的板子（异步）：结果用 onPreflightEvent(type=detect) 推送。 */
        @JavascriptInterface
        public String autoDetect() {
            exec.execute(() -> {
                try {
                    UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
                    BoardDetector.Result r;
                    synchronized (USB_LOCK) {
                        r = BoardDetector.detect(MainActivity.this, um,
                                dev -> ensureUsbPermission(um, dev),
                                line -> sendPreflightLog(line, "info"));
                    }
                    sendPreflightLog(BoardDetector.describe(r), r.supported ? "ok" : (r.found ? "warn" : "info"));
                    sendDetectResult(r);
                } catch (Throwable t) {
                    try {
                        JSONObject o = new JSONObject();
                        o.put("type", "detect");
                        o.put("found", false);
                        o.put("supported", false);
                        o.put("detail", t.getMessage() == null ? I18n.t("识别失败") : t.getMessage());
                        callJs("window.onPreflightEvent && window.onPreflightEvent(" + o.toString() + ")");
                    } catch (Exception ignored) {}
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("async", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 硬件检测（异步）：找调试器 → 连 SWD → 读芯片 ID，结果用 onPreflightEvent 推送。 */
        @JavascriptInterface
        public String probeBoard(String boardKey) {
            final BoardTarget board = BoardTarget.fromKey(boardKey);
            cancelFlash.set(false);
            lastSuggestBoardKey = null;
            exec.execute(() -> {
                try {
                    sendPreflightLog(I18n.t("▶ 检测开发板（") + board.label + I18n.t("）"), "accent");
                    String err;
                    synchronized (USB_LOCK) {
                        err = probeDevice(board, false);
                    }
                    if (err != null) sendPreflightDone(false, err, lastProbeDevId, lastProbeChip, lastSuggestBoardKey);
                    else sendPreflightDone(true, "", lastProbeDevId, lastProbeChip, null);
                } catch (Throwable t) {
                    sendPreflightDone(false, t.getMessage() == null ? I18n.t("检测异常") : t.getMessage(), -1, null, null);
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("async", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String openMonitor(int baud) {
            try {
                synchronized (monLock) {
                    if (monitorOpen) return errMsg(I18n.t("串口监视器已打开"));
                }
                UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
                UsbSerialDriver driver = findSerialDriver(um);
                if (driver == null) return errMsg(I18n.t("未检测到 USB 串口设备，请检查 OTG 连接"));
                UsbDevice dev = driver.getDevice();
                if (!ensureUsbPermission(um, dev)) return errMsg(I18n.t("USB 权限被拒绝"));
                UsbSerialPort port = driver.getPorts().get(0);
                android.hardware.usb.UsbDeviceConnection conn = um.openDevice(dev);
                if (conn == null) return errMsg(I18n.t("打开 USB 设备失败"));
                port.open(conn);
                port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
                try { port.setFlowControl(UsbSerialPort.FlowControl.NONE); } catch (Exception ignored) {}
                synchronized (monLock) {
                    monPort = port;
                    monitorOpen = true;
                }
                final UsbSerialPort p = port;
                final android.hardware.usb.UsbDeviceConnection c = conn;
                monThread = new Thread(() -> {
                    byte[] buf = new byte[512];
                    String reason = "";
                    try {
                        while (monitorOpen) {
                            int n = p.read(buf, 50);
                            if (n > 0) {
                                String b64 = Base64.encodeToString(Arrays.copyOf(buf, n), Base64.NO_WRAP);
                                callJs("window.onSerialData && window.onSerialData('" + b64 + "')");
                            }
                        }
                    } catch (Exception e) {
                        reason = e.getMessage() == null ? I18n.t("串口读取中断") : e.getMessage();
                    } finally {
                        try { p.close(); } catch (Exception ignored) {}
                        try { c.close(); } catch (Exception ignored) {}
                        monitorOpen = false;
                        String js = "window.onSerialClosed && window.onSerialClosed(" + JSONObject.quote(reason) + ")";
                        callJs(js);
                    }
                }, "monitor");
                monThread.start();
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("device", dev.getProductName() != null ? dev.getProductName() : dev.getDeviceName());
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String closeMonitor() {
            try {
                synchronized (monLock) {
                    monitorOpen = false;
                    if (monPort != null) {
                        try { monPort.close(); } catch (Exception ignored) {}
                    }
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 「切换晶振」可选配置列表（前端弹层用），并带上本次识别有没有测过外部晶振。 */
        @JavascriptInterface
        public String crystalPresets() {
            try {
                JSONArray arr = new JSONArray();
                for (ClockPresets.Preset p : ClockPresets.all()) {
                    JSONObject o = new JSONObject();
                    o.put("key", p.key);
                    o.put("mhz", p.mhz);
                    o.put("source", p.source);
                    o.put("label", p.label());
                    o.put("sub", p.sub());
                    o.put("folder", p.folder);
                    o.put("needHse", p.usesHse());
                    arr.put(o);
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("tested", lastProbeHseTested);
                r.put("hseOk", lastProbeHseOk);
                r.put("presets", arr);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /**
         * 切换晶振：按选中的配置自动生成文件夹草图（<folder>/<folder>.ino + clock_config.ino），
         * 之后用户直接在该文件夹里新建 / 导入程序即可（编译时自动合并时钟配置）。
         * 必须先「识别」检测过晶振才能切；选外部晶振还要求识别时 HSERDY 通过。
         */
        @JavascriptInterface
        public String useCrystal(String key) {
            try {
                if (!lastProbeHseTested) return errMsg(I18n.t("还没有识别过晶振：请先点「识别」，检测通过后再切换"));
                ClockPresets.Preset p = ClockPresets.find(key);
                if (p == null) return errMsg(I18n.t("未知的晶振配置: ") + key);
                if (p.usesHse() && !lastProbeHseOk) return errMsg(I18n.t("本次识别未检测到外部晶振起振，不能切到 ") + p.shortName());
                File d = new File(sketchDir, p.folder);
                if (!isValidFolderName(p.folder)) return errMsg(I18n.t("非法的文件夹名: ") + p.folder);
                boolean existed = d.isDirectory();
                if (!d.exists() && !d.mkdirs()) return errMsg(I18n.t("无法创建文件夹: ") + p.folder);
                File cfg = new File(d, "clock_config.ino");
                if (!cfg.exists()) {
                    try (FileOutputStream fos = new FileOutputStream(cfg)) {
                        fos.write(ClockPresets.configCode(p).getBytes(StandardCharsets.UTF_8));
                    }
                }
                File main = new File(d, p.folder + ".ino");
                if (!main.exists()) {
                    try (FileOutputStream fos = new FileOutputStream(main)) {
                        fos.write(ClockPresets.mainCode(p).getBytes(StandardCharsets.UTF_8));
                    }
                }
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("key", p.key);
                r.put("label", p.shortName());
                r.put("folder", p.folder);
                r.put("main", p.folder + "/" + p.folder + ".ino");
                r.put("config", p.folder + "/clock_config.ino");
                r.put("existed", existed);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 设置界面语言（zh / en）：写入偏好后自动重启 App，让所有静态标签按新语言重新初始化。 */
        @JavascriptInterface
        public String setLanguage(String lang) {
            try {
                final boolean en = "en".equalsIgnoreCase(lang);
                getSharedPreferences("pocketmcu", MODE_PRIVATE).edit().putBoolean("lang_en", en).apply();
                JSONObject r = new JSONObject();
                r.put("ok", true);
                r.put("lang", en ? "en" : "zh");
                // 稍后重启进程：先让前端 toast 显示出来
                ui.postDelayed(() -> {
                    try {
                        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
                        if (i != null) {
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                            startActivity(i);
                        }
                    } catch (Throwable ignored) {}
                    ui.postDelayed(() -> {
                        android.os.Process.killProcess(android.os.Process.myPid());
                        System.exit(0);
                    }, 300);
                }, 700);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        @JavascriptInterface
        public String importFile(String folder) {
            String f = folder == null ? "" : folder.trim();
            if (!f.isEmpty() && (!isValidFolderName(f) || !new File(sketchDir, f).isDirectory()))
                return errMsg(I18n.t("目标文件夹不存在: ") + f);
            importFolder = f.isEmpty() ? null : f;
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(i, REQ_IMPORT);
                } catch (Exception e) {
                    toastJs(I18n.t("无法打开文件选择器: ") + e.getMessage());
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }

        /** 内置工具「图片转代码」：选一张图片 → 生成可直接编译烧录的 LCD 显示草图。 */
        @JavascriptInterface
        public String importImage() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/*");
                    startActivityForResult(i, REQ_IMAGE);
                } catch (Exception e) {
                    toastJs(I18n.t("无法打开图片选择器: ") + e.getMessage());
                }
            });
            try {
                JSONObject r = new JSONObject();
                r.put("ok", true);
                return r.toString();
            } catch (Exception e) {
                return err(e);
            }
        }
    }

    /** 依次尝试每个 CMSIS-DAP 设备，直到成功烧录；按板型调用对应系列工具的 SWD 烧录实现。 */
    private void flashImageToBoard(byte[] image, BoardTarget board) throws Exception {
        if (cancelFlash.get()) throw new FlashException(I18n.t("已取消"));
        final SeriesTool tool = SeriesTools.forBoard(board);
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        List<UsbDevice> cands = findDapDevices(um);
        if (cands.isEmpty()) {
            throw new FlashException(I18n.t("未检测到 CMSIS-DAP 调试器。请确认：\n")
                    + I18n.t("1) 用支持数据传输的 USB 线连接调试器与手机 OTG；\n")
                    + I18n.t("2) 手机已开启 OTG；\n")
                    + I18n.t("3) 目标板已上电。"));
        }
        String lastErr = null;
        for (UsbDevice dev : cands) {
            if (cancelFlash.get()) throw new FlashException(I18n.t("已取消"));
            if (!ensureUsbPermission(um, dev)) {
                lastErr = I18n.t("USB 权限被拒绝，无法访问调试器");
                continue;
            }
            try {
                sendFlashLog(I18n.t("调用「") + tool.title() + I18n.t("」SWD 烧录 · 调试器: ") + safeDeviceName(dev));
                tool.flashSwd(MainActivity.this, um, dev, board, image, new SeriesTool.Log() {
                    @Override public void log(String line) { sendFlashLog(line); }
                    @Override public void stage(String name, int done, int total) { sendFlashStage(name, done, total); }
                    @Override public boolean cancelled() { return cancelFlash.get(); }
                });
                sendFlashDone(I18n.t("烧录完成，共写入 ") + image.length + I18n.t(" 字节到「") + board.label + I18n.t("」"));
                return;
            } catch (Exception e) {
                Log.w(TAG, "SWD flash via " + dev.getDeviceName() + " failed", e);
                lastErr = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
        }
        throw new FlashException(lastErr == null ? I18n.t("烧录失败") : lastErr);
    }

    private static String safeDeviceName(UsbDevice d) {
        try {
            String n = d.getProductName();
            if (n != null && !n.isEmpty()) {
                return n + String.format(" (VID:%04X PID:%04X)", d.getVendorId(), d.getProductId());
            }
        } catch (Exception ignored) {}
        return String.format("VID:%04X PID:%04X", d.getVendorId(), d.getProductId());
    }

    /** 找出可能带 CMSIS-DAP 接口的 USB 设备，疑似 DAPLink 的排在前面。 */
    private List<UsbDevice> findDapDevices(UsbManager um) {
        List<UsbDevice> first = new ArrayList<>();
        List<UsbDevice> rest = new ArrayList<>();
        for (UsbDevice d : um.getDeviceList().values()) {
            boolean ok = false;
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                UsbInterface itf = d.getInterface(i);
                int cls = itf.getInterfaceClass();
                if (cls != UsbConstants.USB_CLASS_HID && cls != 0xFF && cls != 0x00) continue;
                boolean hasIn = false;
                for (int e = 0; e < itf.getEndpointCount(); e++) {
                    if (itf.getEndpoint(e).getDirection() == UsbConstants.USB_DIR_IN) hasIn = true;
                }
                if (hasIn) { ok = true; break; }
            }
            if (!ok) continue;
            String name = "";
            try { name = d.getProductName() == null ? "" : d.getProductName().toUpperCase(); } catch (Exception ignored) {}
            if (d.getVendorId() == 0x0D28 || name.contains("DAP") || name.contains("CMSIS") || name.contains("LINK")) {
                first.add(d);
            } else {
                rest.add(d);
            }
        }
        first.addAll(rest);
        return first;
    }

    // ======================= 检测环节 =======================

    /** USB 是独占资源：自动识别和烧录前检测不能同时抢同一个接口。 */
    private static final Object USB_LOCK = new Object();

    static final String VERSION_TEXT = "4.1.0";

    /** 崩溃日志：写到 /sdcard/Android/data/com.pocketmcu/files/crash.log，启动时在输出面板回显。 */
    File crashFile() {
        File dir = getExternalFilesDir(null);
        if (dir == null) dir = getFilesDir();
        return new File(dir, "crash.log");
    }

    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String txt = I18n.t("时间: ") + new java.util.Date() + I18n.t("\n版本: ") + VERSION_TEXT
                        + I18n.t("\n线程: ") + t.getName() + "\n\n" + sw;
                try (java.io.FileWriter fw = new java.io.FileWriter(crashFile(), false)) {
                    fw.write(txt);
                }
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
        try (java.io.FileWriter fw = new java.io.FileWriter(new File(crashFile().getParentFile(), "start.log"), true)) {
            fw.write(new java.util.Date() + I18n.t(" 启动 ") + VERSION_TEXT + "\n");
        } catch (Throwable ignored) {}
    }

    /** 导入文件时的目标文件夹（null = sketches/ 根目录）。 */
    private volatile String importFolder = null;

    private int lastProbeDevId = -1;
    private String lastProbeChip = null;
    private String lastProbeFqbn = null;
    private int lastProbeFlashKb = -1;
    /** 检测到的芯片对应的板型 key（ESP32 型号不一致时提示用户切换）。 */
    private String lastSuggestBoardKey = null;
    /** CT117E 外部晶振（HSE 24MHz）检测结果：识别之前为 false，切换晶振按钮保持灰色。 */
    private boolean lastProbeHseTested = false;
    private boolean lastProbeHseOk = false;

    private void sendPreflightLog(String text, String level) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "log");
            o.put("text", text);
            if (level != null) o.put("level", level);
            callJs("window.onPreflightEvent && window.onPreflightEvent(" + o.toString() + ")");
        } catch (Exception ignored) {}
    }

    private void sendDetectResult(BoardDetector.Result r) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "detect");
            o.put("found", r.found);
            o.put("supported", r.supported);
            o.put("boardKey", r.boardKey == null ? "" : r.boardKey);
            o.put("chip", r.chip == null ? "" : r.chip);
            o.put("kind", r.kind == null ? "" : r.kind);
            o.put("detail", r.detail == null ? "" : r.detail);
            o.put("device", r.device == null ? "" : r.device);
            o.put("hseTested", r.hseTested);
            o.put("hseOk", r.hseOk);
            callJs("window.onPreflightEvent && window.onPreflightEvent(" + o.toString() + ")");
        } catch (Exception ignored) {}
    }

    private void sendPreflightDone(boolean ok, String error, int devId, String chip, String suggestKey) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "done");
            o.put("ok", ok);
            if (error != null && !error.isEmpty()) o.put("error", error);
            o.put("devId", devId);
            if (chip != null) o.put("chip", chip);
            if (suggestKey != null && !suggestKey.isEmpty()) o.put("suggestBoardKey", suggestKey);
            o.put("hseTested", lastProbeHseTested);
            o.put("hseOk", lastProbeHseOk);
            callJs("window.onPreflightEvent && window.onPreflightEvent(" + o.toString() + ")");
        } catch (Exception ignored) {}
    }

    /**
     * 检测板子：按当前选择的开发板系列，调用对应的系列工具读板 + 读芯片。
     *
     * @return null 表示可以继续；非 null 是要展示给用户、并中止后续动作的原因。
     */
    private String probeDevice(BoardTarget board, final boolean forFlash) {
        final SeriesTool tool = SeriesTools.forBoard(board);
        final String head = I18n.t("调用「") + tool.title() + I18n.t("」检测开发板");
        if (forFlash) sendFlashLog("▶ " + head); else sendPreflightLog("▶ " + head, "accent");
        SeriesTool.Log l = new SeriesTool.Log() {
            @Override public void log(String line) {
                if (forFlash) sendFlashLog(line); else sendPreflightLog(line, "info");
            }
            @Override public boolean cancelled() { return cancelFlash.get(); }
        };
        lastSuggestBoardKey = null;
        lastProbeHseTested = false;   // 晶振每次重新检测：没通过之前不允许切换
        lastProbeHseOk = false;
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);

        // ---- 串口类（ESP32 系列）----
        if (tool.usesSerial()) {
            UsbSerialDriver drv = findSerialDriver(um);
            if (drv == null) {
                String m = I18n.t("检测失败：未检测到 USB 串口设备（板子没插 / 用的是纯充电线 / 手机没开 OTG）");
                if (forFlash) sendFlashLog("✗ " + m); else sendPreflightLog("✗ " + m, "err");
                return m;
            }
            UsbDevice dev = drv.getDevice();
            String msg0 = I18n.t("已检测到串口设备: ") + safeDeviceName(dev);
            if (forFlash) sendFlashLog(msg0); else sendPreflightLog(msg0, "info");
            try {
                if (!ensureUsbPermission(um, dev)) return I18n.t("检测失败：USB 权限被拒绝");
            } catch (Exception e) {
                return I18n.t("检测失败：USB 权限申请失败（") + e.getMessage() + I18n.t("）");
            }
            SeriesTool.ProbeResult res = tool.probe(this, um, dev, board, l);
            if (res.ok) {
                lastProbeDevId = -1;
                lastProbeChip = res.chip;
                lastProbeFqbn = res.fqbn;
                return null;
            }
            if (res.suggestBoardKey != null) lastSuggestBoardKey = res.suggestBoardKey;
            return res.error != null ? res.error : I18n.t("检测未通过");
        }

        // ---- SWD 类（蓝桥杯 CT117E 工具 / STM32 系列工具）----
        List<UsbDevice> cands = findDapDevices(um);
        if (cands.isEmpty()) {
            String m = I18n.t("检测失败：没有找到 CMSIS-DAP 调试器。请依次确认：\n")
                    + I18n.t("1) 调试器（DAPLink）已接到手机 OTG，且手机已开 OTG；\n")
                    + I18n.t("2) SWCLK/SWDIO/GND/NRST 接线可靠；\n")
                    + I18n.t("3) 目标板已上电。");
            if (forFlash) sendFlashLog("✗ " + m); else sendPreflightLog("✗ " + m, "err");
            return m;
        }
        String lastErr = null;
        for (UsbDevice dev : cands) {
            if (cancelFlash.get()) return I18n.t("已取消");
            try {
                if (!ensureUsbPermission(um, dev)) { lastErr = I18n.t("USB 权限被拒绝"); continue; }
            } catch (Exception e) {
                lastErr = e.getMessage() == null ? I18n.t("USB 权限请求失败") : e.getMessage();
                continue;
            }
            l.log(I18n.t("调试器: ") + safeDeviceName(dev));
            SeriesTool.ProbeResult res = tool.probe(this, um, dev, board, l);
            if (res.ok) {
                lastProbeDevId = res.devId;
                lastProbeChip = res.chip;
                lastProbeFqbn = res.fqbn;
                lastProbeFlashKb = res.flashKb;
                lastProbeHseTested = res.hseTested;
                lastProbeHseOk = res.hseOk;
                return null;
            }
            if (res.detected) {
                // 已读到芯片，但型号与该工具要求不符 / 暂不支持：不擦写，直接返回
                if (res.suggestBoardKey != null) lastSuggestBoardKey = res.suggestBoardKey;
                return res.error != null ? res.error : I18n.t("检测未通过");
            }
            lastErr = res.error;
            if (lastErr != null) l.log(I18n.t("⚠ 本次探测未成功: ") + lastErr);
        }
        String m = I18n.t("检测失败：没能读到芯片 ID（") + (lastErr == null ? I18n.t("未知原因") : lastErr) + I18n.t("）");
        if (forFlash) sendFlashLog("✗ " + m + I18n.t("，已停止，未做任何擦写")); else sendPreflightLog("✗ " + m, "err");
        return m;
    }

    /**
     * STM32 系列点「编译」时用：调用 STM32 系列工具读一次芯片型号 → 映射到编译目标 FQBN。
     * @return {芯片名, FQBN}；读不到或没有编译目标返回 null。
     */
    private String[] detectStm32ForCompile() {
        final SeriesTool tool = SeriesTools.stm32();
        UsbManager um = (UsbManager) getSystemService(Context.USB_SERVICE);
        List<UsbDevice> cands = findDapDevices(um);
        if (cands.isEmpty()) {
            sendCompileLog(I18n.t("✗ 没有找到 CMSIS-DAP 调试器"), "err");
            return null;
        }
        for (UsbDevice dev : cands) {
            try {
                if (!ensureUsbPermission(um, dev)) continue;
            } catch (Exception e) {
                continue;
            }
            SeriesTool.ProbeResult p = tool.probe(this, um, dev, BoardTarget.STM32, new SeriesTool.Log() {
                @Override public void log(String line) { sendCompileLog("  " + line, "info"); }
            });
            if (!p.ok) {
                if (p.detected) return null;   // 已识别但不支持 / 无编译目标（工具已打印原因）
                continue;
            }
            lastProbeDevId = p.devId;
            lastProbeChip = p.chip;
            lastProbeFlashKb = p.flashKb;
            lastProbeFqbn = p.fqbn;
            if (p.fqbn == null) return null;
            return new String[]{p.chip == null ? "STM32" : p.chip, p.fqbn};
        }
        return null;
    }

    // ======================= 编译事件（STM32） =======================

    private void sendCompileEvent(JSONObject ev) {
        callJs("window.onCompileEvent && window.onCompileEvent(" + ev.toString() + ")");
    }

    private void sendCompileLog(String text, String level) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "log");
            o.put("text", text);
            o.put("level", level);
            sendCompileEvent(o);
        } catch (Exception ignored) {}
    }

    private void sendCompileStage(String stage, int done, int total) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "stage");
            o.put("stage", stage);
            o.put("done", done);
            o.put("total", total);
            sendCompileEvent(o);
        } catch (Exception ignored) {}
    }

    /** 手机总内存（KB），用于算「编译内存峰值占整机多少」。 */
    private long totalMemKb() {
        try {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.totalMem / 1024;
        } catch (Throwable t) {
            return 0;
        }
    }

    private void sendCompileDone(String base, String displayName, int flashBytes, int ramBytes, long timeMs,
                                 boolean hasBin, boolean hasHex,
                                 double cpuPercent, double cpuSeconds, long peakRssKb, int cores, int peakProcs) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "done");
            o.put("name", base);
            if (displayName != null) o.put("displayName", displayName);
            o.put("flashBytes", flashBytes);
            o.put("ramBytes", ramBytes);
            o.put("timeMs", timeMs);
            o.put("cpuPercent", Math.round(cpuPercent * 10) / 10.0);
            o.put("cpuSeconds", Math.round(cpuSeconds * 10) / 10.0);
            o.put("peakRssKb", peakRssKb);
            o.put("cores", cores > 0 ? cores : Runtime.getRuntime().availableProcessors());
            o.put("peakProcs", peakProcs);
            o.put("totalMemKb", totalMemKb());
            o.put("binPath", "build/" + base + ".bin");
            if (hasHex) o.put("hexPath", "build/" + base + ".hex");
            sendCompileEvent(o);
        } catch (Exception ignored) {}
    }

    private void sendCompileError(String error) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "error");
            o.put("error", error);
            sendCompileEvent(o);
        } catch (Exception ignored) {}
    }

    // ======================= USB 辅助 =======================

    private UsbSerialDriver findSerialDriver(UsbManager um) {
        List<UsbSerialDriver> drivers = UsbSerialProber.getDefaultProber().findAllDrivers(um);
        return drivers.isEmpty() ? null : drivers.get(0);
    }

    private boolean ensureUsbPermission(UsbManager um, UsbDevice dev) throws Exception {
        if (um.hasPermission(dev)) return true;
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] granted = {false};
        final String action = getPackageName() + ".USB_PERMISSION";
        BroadcastReceiver recv = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (action.equals(intent.getAction())) {
                    granted[0] = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                    latch.countDown();
                }
            }
        };
        registerReceiver(recv, new IntentFilter(action));
        try {
            PendingIntent pi = PendingIntent.getBroadcast(this, 0,
                    new Intent(action).setPackage(getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            um.requestPermission(dev, pi);
            latch.await(60, TimeUnit.SECONDS);
        } finally {
            try { unregisterReceiver(recv); } catch (Exception ignored) {}
        }
        return granted[0];
    }

    // ======================= 导入文件 =======================

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMAGE) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            final Uri imgUri = data.getData();
            toastJs(I18n.t("图片转代码：正在生成…"));
            exec.execute(() -> {
                try {
                    String rel = convertImageToSketch(imgUri);
                    callJs("window.onImageConverted && window.onImageConverted(" + JSONObject.quote(rel) + ")");
                } catch (Exception e) {
                    toastJs(I18n.t("图片转代码失败: ") + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                }
            });
            return;
        }
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        exec.execute(() -> {
            try {
                String folder = importFolder;
                importFolder = null;
                File targetDir = sketchDir;
                if (folder != null && !folder.isEmpty()) {
                    File d = new File(sketchDir, folder);
                    if (d.isDirectory()) targetDir = d;
                }
                String display = queryDisplayName(uri);
                String name = sanitizeName(display);
                File dst = uniqueFile(targetDir, name);
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(dst)) {
                    if (in == null) throw new java.io.IOException(I18n.t("无法读取所选文件"));
                    byte[] buf = new byte[8192];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 16 * 1024 * 1024) throw new java.io.IOException(I18n.t("文件超过 16 MB 限制"));
                        out.write(buf, 0, n);
                    }
                }
                String rel = (targetDir.equals(sketchDir) ? "" : targetDir.getName() + "/") + dst.getName();
                callJs("window.onFileImported && window.onFileImported(" + JSONObject.quote(rel) + ")");
            } catch (Exception e) {
                toastJs(I18n.t("导入失败: ") + e.getMessage());
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String s = c.getString(idx);
                    if (s != null && !s.isEmpty()) return s;
                }
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last == null ? "imported.ino" : last;
    }

    private String sanitizeName(String raw) {
        String n = raw.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (n.isEmpty() || n.startsWith(".")) n = "imported_" + n;
        if (n.length() > 64) {
            String ext = extOf(n);
            n = n.substring(0, 60 - ext.length()) + "." + ext;
        }
        if (!Arrays.asList(ALLOWED_EXT).contains(extOf(n))) n = n + ".txt";
        return n;
    }

    private File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        String base = baseName(name);
        String ext = extOf(name);
        for (int i = 1; i < 1000; i++) {
            File g = new File(dir, base + "_" + i + (ext.isEmpty() ? "" : "." + ext));
            if (!g.exists()) return g;
        }
        return new File(dir, base + "_" + System.currentTimeMillis() + "." + ext);
    }

    // ======================= 图片转代码（内置工具） =======================

    private static final int IMG_TOOL_W = 160;   // 生成数组的宽（沿 R33 横向）
    private static final int IMG_TOOL_H = 120;   // 生成数组的高（沿 R32 纵向）

    /**
     * 把选中的图片转成 CT117E-M4 LCD 显示草图：
     * 居中裁成 4:3 → 缩到 160x120 → RGB565 数组 + LCD 驱动模板 → 写到 sketches 下的 img_show 文件夹草图。
     * 返回相对路径 "文件夹/主文件.ino"。
     */
    private String convertImageToSketch(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException(I18n.t("无法读取所选图片"));
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sw = bounds.outWidth, sh = bounds.outHeight;
        if (sw <= 0 || sh <= 0) throw new IOException(I18n.t("无法识别这张图片（不是有效的图片文件）"));

        // 大图先按 2 的幂降采样读入，避免 OOM
        int sample = 1;
        while (sw / (sample * 2) >= IMG_TOOL_W * 2 && sh / (sample * 2) >= IMG_TOOL_H * 2) sample *= 2;
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inSampleSize = sample;
        Bitmap src;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            src = BitmapFactory.decodeStream(in, null, opt);
        }
        if (src == null) throw new IOException(I18n.t("图片解码失败"));

        // 居中裁成 4:3（屏幕 320x240 的比例）
        int cw, ch;
        if (src.getWidth() * 3 > src.getHeight() * 4) {
            ch = src.getHeight();
            cw = ch * 4 / 3;
        } else {
            cw = src.getWidth();
            ch = cw * 3 / 4;
        }
        if (cw < 4) cw = 4;
        if (ch < 4) ch = 4;
        int cx = (src.getWidth() - cw) / 2, cy = (src.getHeight() - ch) / 2;
        Bitmap crop = Bitmap.createBitmap(src, cx, cy, cw, ch);
        Bitmap small = Bitmap.createScaledBitmap(crop, IMG_TOOL_W, IMG_TOOL_H, true);
        int[] px = new int[IMG_TOOL_W * IMG_TOOL_H];
        small.getPixels(px, 0, IMG_TOOL_W, 0, 0, IMG_TOOL_W, IMG_TOOL_H);
        try { if (small != crop) small.recycle(); } catch (Exception ignored) {}
        try { if (crop != src) crop.recycle(); } catch (Exception ignored) {}
        try { src.recycle(); } catch (Exception ignored) {}

        // 套模板：把 //__PIXELS__ 换成 RGB565 数组
        String tpl = readAssetText(I18n.EN ? "image_sketch_en.tpl" : "image_sketch.tpl");
        String marker = "//__PIXELS__";
        int at = tpl.indexOf(marker);
        if (at < 0) throw new IOException(I18n.t("模板缺少占位符"));
        StringBuilder sb = new StringBuilder(tpl.length() + px.length * 8 + 64);
        sb.append(tpl, 0, at);
        char[] hex = "0123456789ABCDEF".toCharArray();
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int r = (c >> 16) & 0xF8;
            int g = (c >> 8) & 0xFC;
            int b = c & 0xF8;
            int v = (r << 8) | (g << 3) | (b >> 3);
            sb.append("0x").append(hex[(v >> 12) & 0xF]).append(hex[(v >> 8) & 0xF])
              .append(hex[(v >> 4) & 0xF]).append(hex[v & 0xF]).append(',');
            if ((i & 15) == 15) sb.append('\n');
        }
        sb.append('\n');
        sb.append(tpl, at + marker.length(), tpl.length());

        // 新建文件夹草图 img_show、img_show2 …
        File dir = new File(sketchDir, "img_show");
        int n = 2;
        while (dir.exists()) dir = new File(sketchDir, "img_show" + (n++));
        if (!dir.mkdirs()) throw new IOException(I18n.t("无法创建文件夹 ") + dir.getName());
        File f = new File(dir, dir.getName() + ".ino");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        return dir.getName() + "/" + f.getName();
    }

    private String readAssetText(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ======================= JS 回调 =======================

    private void callJs(String script) {
        runOnUiThread(() -> {
            if (webView != null) webView.evaluateJavascript(script, null);
        });
    }

    private void sendFlashEvent(JSONObject ev) {
        callJs("window.onFlashEvent && window.onFlashEvent(" + ev.toString() + ")");
    }

    private void sendFlashLog(String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "log");
            o.put("text", text);
            sendFlashEvent(o);
        } catch (Exception ignored) {}
    }

    private void sendFlashStage(String stage, int done, int total) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "stage");
            o.put("stage", stage);
            o.put("done", done);
            o.put("total", total);
            sendFlashEvent(o);
        } catch (Exception ignored) {}
    }

    private void sendFlashDone(String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "done");
            o.put("text", text);
            sendFlashEvent(o);
        } catch (Exception ignored) {}
    }

    private void sendFlashError(String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "error");
            o.put("text", text);
            sendFlashEvent(o);
        } catch (Exception ignored) {}
    }

    private void toastJs(String text) {
        callJs("window.onToast && window.onToast(" + JSONObject.quote(text) + ")");
    }

    // ======================= 小工具 =======================

    private static String err(Exception e) {
        return errMsg(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
    }

    private static String errMsg(String msg) {
        try {
            JSONObject r = new JSONObject();
            r.put("ok", false);
            r.put("error", msg);
            return r.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"internal\"}";
        }
    }

    /**
     * 把相对路径解析成 sketches/ 下的文件：
     *   "Blink.ino"          → sketches/Blink.ino（旧的扁平文件）
     *   "MyBlink/helper.ino" → sketches/MyBlink/helper.ino（文件夹草图里的文件）
     * 非法路径（..、绝对路径、超过一层、文件夹不存在）返回 null。
     */
    private File safeFile(String name) {
        if (name == null) return null;
        String n = name.trim().replace('\\', '/');
        if (n.isEmpty() || n.contains("..") || n.startsWith("/") || n.startsWith(".")) return null;
        try {
            File root = sketchDir.getCanonicalFile();
            String[] parts = n.split("/", -1);
            if (parts.length > 2) return null;
            if (parts.length == 2) {
                if (parts[0].isEmpty() || parts[1].isEmpty() || parts[1].startsWith(".")) return null;
                File dir = new File(root, parts[0]).getCanonicalFile();
                if (!dir.getParentFile().equals(root) || !dir.isDirectory()) return null;
                File f = new File(dir, parts[1]).getCanonicalFile();
                if (!f.getParentFile().equals(dir)) return null;
                return f;
            }
            File f = new File(root, parts[0]).getCanonicalFile();
            if (!f.getParentFile().equals(root)) return null;
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    /** "Folder/file.ino" → "Folder"；扁平文件 → null。 */
    private static String fileNameOf(String path) {
        if (path == null) return null;
        int i = path.lastIndexOf('/');
        return i < 0 ? path : path.substring(i + 1);
    }

    private static String folderOf(String path) {
        if (path == null) return null;
        int i = path.indexOf('/');
        return i < 0 ? null : path.substring(0, i);
    }

    /** 文件夹草图的名字规则：ASCII 字母/数字/下划线，字母或下划线开头，1~32 字符。 */
    private static boolean isValidFolderName(String s) {
        if (s == null) return false;
        int n = s.length();
        if (n < 1 || n > 32) return false;
        char c0 = s.charAt(0);
        boolean ok0 = (c0 >= 'A' && c0 <= 'Z') || (c0 >= 'a' && c0 <= 'z') || c0 == '_';
        if (!ok0) return false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    private static String extOf(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    private static String baseName(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? name : name.substring(0, i);
    }

    private static byte[] readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(16, f.length()));
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    // ======================= 生命周期 =======================

    @Override
    public void onBackPressed() {
        webView.evaluateJavascript("String(window.closeOverlays ? window.closeOverlays() : false)", value -> {
            boolean handled = value != null && value.contains("true");
            if (!handled) {
                MainActivity.super.onBackPressed();
            }
        });
    }

    @Override
    protected void onDestroy() {
        try {
            synchronized (monLock) {
                monitorOpen = false;
                if (monPort != null) monPort.close();
            }
        } catch (Exception ignored) {}
        cancelFlash.set(true);
        exec.shutdownNow();
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}