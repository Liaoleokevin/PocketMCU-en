package com.pocketmcu.toolchain;


import com.pocketmcu.i18n.I18n;
import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import com.pocketmcu.flash.BoardTarget;
import com.pocketmcu.flash.BoardTarget.Esp32Chip;
import com.pocketmcu.flash.Esp32Flasher;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 路线 B 编译器：在 App 私有目录中通过 proot 运行 Ubuntu 22.04 (arm64) 用户态，
 * 调用 arduino-cli 编译：
 *   - 蓝桥杯 CT117E / STM32 系列：STMicroelectronics:stm32 核心（arm-none-eabi-gcc）
 *   - ESP32 系列：espressif arduino-esp32 核心（esp-x32 / esp-rv32，首次自动安装到设备内）
 *
 * 运行时目录（filesDir 下）：
 *   proot/        从 assets 解压的 proot 可执行文件与依赖库
 *   rootfs/       Ubuntu base arm64（含 /usr/local/bin/arduino-cli）
 *   home/         作为 proot 内 /root（内含 .arduino15：STM32 核心 + arm64 工具链 + ESP32 核心；
 *                 py3/：便携 Python 3.11，ESP32 构建脚本 gen_esp32part.py 需要）
 *   tmp/          PROOT_TMP_DIR
 */
public class ProotCompiler {

    private static final String TAG = "PocketMCU";

    public static final String FQBN = "STMicroelectronics:stm32:Nucleo_64:pnum=NUCLEO_G431RB";
    /** 并行编译任务数（arduino-cli --jobs）：固定用 3 个核，多文件/库/核心库可并行。 */
    public static final int COMPILE_JOBS = 3;

    // ---- ESP32（arduino-esp32 3.3.13）----
    public static final String ESP32_CORE_VERSION = "3.3.13";
    public static final String ESP32_INDEX_URL = "https://espressif.github.io/arduino-esp32/package_esp32_index.json";
    /** 便携 Python 3.11（aarch64，python-build-standalone，约 29MB），解压到 home/py3。 */
    public static final String PYTHON_URL =
            "https://github.com/astral-sh/python-build-standalone/releases/download/20261215/cpython-3.11.18%2B20261215-aarch64-unknown-linux-gnu-install_only_stripped.tar.gz";
    /** proot 内便携 python 的 bin 目录。 */
    private static final String PY_BIN_IN_PROOT = "/root/py3/python/bin";

    // 首次使用时需要下载的两个大文件（首次编译 STM32 草图时自动下载并解压）。
    // 由打包脚本在构建前更新（见 tools/v2_urls.properties）。
    public static final String ROOTFS_URL = "https://aka.doubaocdn.com/s/P89CQKWl3F";
    public static final String ARDUINO15_URL = "https://aka.doubaocdn.com/s/zAE7Azq6Uk";

    public interface Callback {
        void log(String line);
        void stage(String stage, int done, int total);
        boolean cancelled();
    }

    public static final class Result {
        public boolean ok;
        public String error;
        public int flashBytes;
        public int ramBytes;
        public long timeMs;
        public File binFile;
        public File hexFile;
        public String fqbn = "";
        public boolean esp32;
        /** ESP32 多镜像（bootloader / partitions / boot_app0 / app，带 Flash 偏移），供 Esp32Flasher 逐段烧录。 */
        public final List<Esp32Flasher.Image> images = new ArrayList<>();
        // 编译过程本身的开销（不是固件占用）
        public double cpuPercent;   // 平均占整机 CPU 百分比
        public double cpuSeconds;   // 累计 CPU 时间
        public long peakRssKb;      // 进程树内存峰值
        public int cores;           // 手机核数
        public int peakProcs;       // 峰值进程数
        public String phaseSummary = "";  // 各阶段耗时一句话
        public StringBuilder log = new StringBuilder();
    }

    private final Context ctx;
    private final File filesDir;
    private final File rootfsDir;
    private final File homeDir;
    private final File prootDir;
    private final File tmpDir;
    private final File workRoot;   // home/work/<base>  → proot 内 /sketchwork/<base>
    private final File outRoot;    // files/out/<base>   → proot 内 /buildout
    private final File cacheDir;
    private final File buildDir;
    private final File arduino15Dir;

    public ProotCompiler(Context ctx, File sketchDir, File buildDir) {
        this.ctx = ctx;
        this.filesDir = ctx.getFilesDir();
        this.rootfsDir = new File(filesDir, "rootfs");
        this.homeDir = new File(filesDir, "home");
        this.arduino15Dir = new File(homeDir, ".arduino15");
        this.prootDir = new File(filesDir, "proot");
        this.tmpDir = new File(filesDir, "tmp");
        this.workRoot = new File(homeDir, "work");
        this.outRoot = new File(filesDir, "out");
        this.cacheDir = new File(filesDir, "dl");
        this.buildDir = buildDir;
    }

    public boolean isReady() {
        return new File(rootfsDir, ".ready").exists()
                && new File(arduino15Dir, ".ready").exists()
                && new File(prootDir, "proot").exists();
    }

    /** 环境是否已经准备好了（rootfs + 工具链 + proot）。 */
    public boolean isPrepared() {
        return isReady();
    }

    /** 该板型/系列所需的编译环境是否就绪（STM32：ST 核心；ESP32：便携 Python + esp32 核心）。 */
    public boolean isPreparedFor(BoardTarget board) {
        if (!isReady()) return false;
        if (board != null && board.isEsp()) {
            return new File(homeDir, "py3/python/bin/python3").exists() && esp32CoreInstalled();
        }
        return new File(arduino15Dir, "packages/STMicroelectronics/hardware/stm32/2.12.0/platform.txt").exists();
    }

    /** esp32 Arduino 核心是否已安装（含版本文件）。 */
    public boolean esp32CoreInstalled() {
        return new File(arduino15Dir, "packages/esp32/hardware/esp32/" + ESP32_CORE_VERSION + "/platform.txt").exists();
    }

    /** ESP32 首次安装大约需要的下载量（核心 + 工具链）。 */
    public static final long ESP32_INSTALL_BYTES = 1300L * 1024 * 1024;

    private static String rmAnsi(String s) {
        return s.replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", "");
    }

    // ====================== 准备环境 ======================

    public void prepare(Callback cb) throws IOException {
        if (!prootDir.exists()) prootDir.mkdirs();
        if (!tmpDir.exists()) tmpDir.mkdirs();
        if (!homeDir.exists()) homeDir.mkdirs();
        if (!workRoot.exists()) workRoot.mkdirs();
        if (!outRoot.exists()) outRoot.mkdirs();
        if (!cacheDir.exists()) cacheDir.mkdirs();
        checkCancel(cb);

        // 1) proot 本体（随 APK 打包，体积很小）
        if (!new File(prootDir, "proot").exists() || !new File(prootDir, "proot_loader").exists()
                || !new File(prootDir, "libtalloc.so.2").exists() || !new File(prootDir, "libandroid-shmem.so").exists()) {
            extractAsset("proot/proot", new File(prootDir, "proot"), true);
            extractAsset("proot/proot_loader", new File(prootDir, "proot_loader"), true);
            extractAsset("proot/libtalloc.so.2", new File(prootDir, "libtalloc.so.2"), false);
            extractAsset("proot/libandroid-shmem.so", new File(prootDir, "libandroid-shmem.so"), false);
        }

        // 2) rootfs（Ubuntu 22.04 arm64 + arduino-cli）
        if (!new File(rootfsDir, ".ready").exists()) {
            deleteRecursive(rootfsDir);
            if (!rootfsDir.mkdirs()) throw new IOException(I18n.t("无法创建 rootfs 目录"));
            File tar = obtainBundle("rootfs.tar.xz", ROOTFS_URL, I18n.t("下载 STM32 运行环境"), cb);
            cb.log(I18n.t("正在解压 STM32 运行环境（约 500 MB，首次需要 30~90 秒）…"));
            extractTarXz(tar, rootfsDir);
            tar.delete();
            // 基础目录兜底（tar 中已存在，这里仅确保权限）
            new File(rootfsDir, "tmp").mkdirs();
            writeMarker(new File(rootfsDir, ".ready"));
        }
        checkCancel(cb);

        // 3) Arduino15 工具链（STM32 核心 + arm-none-eabi-gcc arm64）
        if (!new File(arduino15Dir, ".ready").exists()) {
            deleteRecursive(arduino15Dir);
            if (!arduino15Dir.mkdirs()) throw new IOException(I18n.t("无法创建 arduino15 目录"));
            File tar = obtainBundle("arduino15.tar.xz", ARDUINO15_URL, I18n.t("下载 STM32 工具链"), cb);
            cb.log(I18n.t("正在解压 STM32 工具链（arm-none-eabi-gcc + STM32 core）…"));
            extractTarXz(tar, arduino15Dir);
            tar.delete();
            writeMarker(new File(arduino15Dir, ".ready"));
        }

        // 4) arduino-cli 配置（总是确保带 esp32 的附加索引地址，旧版本写的 yaml 会被补齐）
        File conf = new File(arduino15Dir, "arduino-cli.yaml");
        String yaml = "directories:\n"
                + "  data: /root/.arduino15\n"
                + "  downloads: /root/.arduino15/staging\n"
                + "  user: /root/Arduino\n"
                // 注意：这里不能写 network.proxy。arduino-cli 只要看到 proxy 这一项（哪怕是空串）
                // 就会把它当成代理地址使用，所有请求都会变成
                // "proxyconnect tcp: dial tcp :0: connect: connection refused"。
                // 需要走代理时由用户系统代理或运行环境变量提供，配置文件里不写这一项。
                + "updater:\n"
                + "  enable_notification: false\n"
                + "board_manager:\n"
                + "  additional_urls:\n"
                + "    - " + ESP32_INDEX_URL + "\n";
        boolean needWrite = !conf.exists();
        if (!needWrite) {
            try {
                String old = new String(Files.readAllBytes(conf.toPath()), StandardCharsets.UTF_8);
                if (!old.contains("package_esp32_index.json") || !old.contains("additional_urls")) needWrite = true;
                // 旧版本 yaml 里写死的 network.proxy 会让所有下载失败，必须重写掉
                if (old.contains("proxy")) needWrite = true;
            } catch (Exception e) {
                needWrite = true;
            }
        }
        if (needWrite) {
            try (FileOutputStream fos = new FileOutputStream(conf)) {
                fos.write(yaml.getBytes(StandardCharsets.UTF_8));
            }
        }
        new File(homeDir, ".cache").mkdirs();
        new File(homeDir, "Arduino").mkdirs();

        // 5) 索引文件占位：国内网络访问 downloads.arduino.cc 常被 DNS 劫持到 127.0.0.1，
        //    arduino-cli 一旦发现索引文件不存在就会去下载默认索引并直接失败。
        //    这里预置最小可用 JSON，编译/安装只依赖 esp32 附加索引与已安装核心，不再依赖官方默认索引。
        seedIndex(new File(arduino15Dir, "package_index.json"), "{\"packages\":[]}\n");
        seedIndex(new File(arduino15Dir, "library_index.json"), "{\"libraries\":[]}\n");
    }

    /** 索引文件缺失或为空时，写入最小可用占位内容（已存在且非空则保持不动）。 */
    private void seedIndex(File f, String content) {
        try {
            if (f.exists() && f.length() > 2) return;
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.w(TAG, "seed index failed: " + f, e);
        }
    }

    /** ESP32 附加索引是否已经落到本地（下载成功过的标志）。 */
    private boolean esp32IndexReady() {
        File f = new File(arduino15Dir, "package_esp32_index.json");
        return f.exists() && f.length() > 1024;
    }

    private File obtainBundle(String name, String url, String stage, Callback cb) throws IOException {
        File dest = new File(cacheDir, name);
        File part = new File(cacheDir, name + ".part");
        if (dest.exists() && dest.length() > 1024 * 1024) return dest;
        if (url == null || url.isEmpty() || url.startsWith("@@")) {
            throw new IOException(I18n.t("未配置下载地址（") + name + I18n.t("）。请重新打包 APK。"));
        }
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                download(url, part, dest, stage, cb);
                return dest;
            } catch (IOException e) {
                Log.w(TAG, "download " + name + " attempt " + attempt + " failed", e);
                if (attempt == 2) throw new IOException(I18n.t("下载 ") + name + I18n.t(" 失败: ") + e.getMessage());
                cb.log(I18n.t("下载中断，重试中…"));
                sleep(1500);
            }
        }
        throw new IOException(I18n.t("下载失败"));
    }

    private void download(String urlStr, File part, File dest, String stage, Callback cb) throws IOException {
        long existing = part.exists() ? part.length() : 0;
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "PocketMCU/2.0");
        if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
        int code = conn.getResponseCode();
        if (code == 416) {
            // 已完整下载
            if (!part.renameTo(dest)) throw new IOException(I18n.t("重命名失败"));
            return;
        }
        if (code != 200 && code != 206) {
            throw new IOException("HTTP " + code);
        }
        long total;
        boolean append;
        if (code == 206) {
            String cr = conn.getHeaderField("Content-Range");
            long t = -1;
            if (cr != null) {
                int idx = cr.lastIndexOf('/');
                if (idx > 0) {
                    try { t = Long.parseLong(cr.substring(idx + 1).trim()); } catch (Exception ignored) {}
                }
            }
            total = t;
            append = true;
        } else {
            total = conn.getContentLengthLong();
            append = false;
            existing = 0;
        }
        cb.log((existing > 0 ? I18n.t("继续下载 ") : I18n.t("开始下载 ")) + part.getName().replace(".part", "")
                + (total > 0 ? String.format(I18n.t("（%.1f MB）"), total / 1048576.0) : "")
                + I18n.t("，请保持网络连接…"));
        try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
             OutputStream out = new FileOutputStream(part, append)) {
            byte[] buf = new byte[65536];
            long done = existing;
            long lastReport = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                checkCancel(cb);
                out.write(buf, 0, n);
                done += n;
                if (done - lastReport >= 262144) {
                    lastReport = done;
                    cb.stage(stage, (int) Math.min(Integer.MAX_VALUE, done),
                            total > 0 ? (int) Math.min(Integer.MAX_VALUE, total) : -1);
                }
            }
            out.flush();
            cb.stage(stage, (int) Math.min(Integer.MAX_VALUE, done),
                    total > 0 ? (int) Math.min(Integer.MAX_VALUE, total) : -1);
        }
        if (total > 0 && part.length() != total) {
            throw new IOException(I18n.t("下载不完整: ") + part.length() + "/" + total);
        }
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) throw new IOException(I18n.t("重命名失败"));
    }

    private void extractAsset(String path, File dst, boolean executable) throws IOException {
        try (InputStream in = ctx.getAssets().open(path);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        dst.setReadable(true, false);
        if (executable) dst.setExecutable(true, false);
    }

    private static void writeMarker(File f) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write("ok".getBytes(StandardCharsets.UTF_8));
        }
    }

    private void extractTarXz(File tarXz, File destDir) throws IOException {
        try (InputStream fis = new BufferedInputStream(new FileInputStream(tarXz), 1 << 20);
             XZCompressorInputStream xz = new XZCompressorInputStream(fis, true)) {
            extractTarStream(xz, destDir);
        }
    }

    private void extractTarGz(File tarGz, File destDir) throws IOException {
        try (InputStream fis = new BufferedInputStream(new FileInputStream(tarGz), 1 << 20);
             GzipCompressorInputStream gz = new GzipCompressorInputStream(fis, true)) {
            extractTarStream(gz, destDir);
        }
    }

    private void extractTarStream(InputStream in, File destDir) throws IOException {
        String destCanon = destDir.getCanonicalPath();
        byte[] buf = new byte[65536];
        try (TarArchiveInputStream tis = new TarArchiveInputStream(in, "UTF-8")) {
            TarArchiveEntry e;
            int count = 0;
            while ((e = tis.getNextTarEntry()) != null) {
                String name = e.getName();
                if (name == null) continue;
                while (name.startsWith("./")) name = name.substring(2);
                while (name.startsWith("/")) name = name.substring(1);
                if (name.isEmpty() || name.equals(".")) continue;
                File out = new File(destDir, name);
                String canon = out.getCanonicalPath();
                if (!canon.equals(destCanon) && !canon.startsWith(destCanon + File.separator)) {
                    continue; // 防目录穿越
                }
                if (e.isDirectory()) {
                    if (!out.exists() && !out.mkdirs()) throw new IOException(I18n.t("mkdirs 失败: ") + name);
                    int mode = e.getMode() & 0777;
                    if ((mode & 0100) == 0) { /* 默认即可 */ }
                } else if (e.isSymbolicLink()) {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    if (out.exists() || Files.isSymbolicLink(out.toPath())) out.delete();
                    try {
                        Files.createSymbolicLink(out.toPath(), Paths.get(e.getLinkName()));
                    } catch (Exception ex) {
                        Log.w(TAG, "symlink failed " + name + " -> " + e.getLinkName() + ": " + ex);
                    }
                } else if (e.isLink()) {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    if (out.exists()) out.delete();
                    String ln = e.getLinkName();
                    while (ln.startsWith("./")) ln = ln.substring(2);
                    File target = new File(destDir, ln);
                    try {
                        Files.createLink(out.toPath(), target.toPath());
                    } catch (Exception ex) {
                        if (target.isFile()) {
                            try (InputStream tin = new FileInputStream(target); OutputStream to = new FileOutputStream(out)) {
                                int n; while ((n = tin.read(buf)) > 0) to.write(buf, 0, n);
                            }
                        }
                    }
                } else if (e.isFile()) {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = tis.read(buf)) > 0) os.write(buf, 0, n);
                    }
                    int mode = e.getMode() & 0777;
                    if ((mode & 0111) != 0) out.setExecutable(true, false);
                    if ((mode & 0444) != 0) out.setReadable(true, false);
                }
                if ((++count & 0x3FF) == 0) checkCancel(null);
            }
        }
    }

    public static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void checkCancel(Callback cb) throws IOException {
        if (cb != null && cb.cancelled()) throw new IOException(I18n.t("已取消"));
    }

    /** 依据进程时间线把编译切成「前段 / 草图 / 核心库 / 库 / 链接 / 生成BIN」并算墙钟耗时。 */
    private static String buildPhaseSummary(ResourceMonitor mon, long totalMs,
                                            java.util.List<String> logPhases, java.util.List<Long> logAt) {
        java.util.List<String[]> tl = mon.timeline;
        if (tl == null || tl.isEmpty()) {
            // 没采到进程：退回日志标记（若也没有就只给总时间）
            if (logPhases != null && !logPhases.isEmpty()) {
                StringBuilder sb = new StringBuilder(I18n.t("▸ 阶段耗时"));
                long prev = 0;
                for (int i = 1; i < logPhases.size(); i++) {
                    long at = logAt.get(i);
                    sb.append("  ").append(shortPhase(logPhases.get(i - 1))).append(" ").append(fmtSec(Math.max(0, at - prev)));
                    prev = at;
                }
                sb.append("  ").append(shortPhase(logPhases.get(logPhases.size() - 1)))
                        .append(" ").append(fmtSec(Math.max(0, totalMs - prev)));
                return sb.toString();
            }
            return I18n.t("▸ 阶段耗时  总 ") + fmtSec(totalMs);
        }
        long first = Long.MAX_VALUE;
        long[][] spans = new long[5][];   // 0 前段 1 草图 2 核心/库 3 链接 4 objcopy
        for (String[] rec : tl) {
            long a = parseLong(rec[2]), b = parseLong(rec[3]);
            if (a < first) first = a;
            int k = classifyCompile(rec[1]);
            if (k < 0) continue;
            if (spans[k] == null) spans[k] = new long[]{a, b};
            else { spans[k][0] = Math.min(spans[k][0], a); spans[k][1] = Math.max(spans[k][1], b); }
        }
        StringBuilder sb = new StringBuilder(I18n.t("▸ 阶段耗时"));
        if (first != Long.MAX_VALUE && first > 300) sb.append(I18n.t("  前段 ")).append(fmtSec(first));
        String[] names = {I18n.t("前段"), I18n.t("草图编译"), I18n.t("核心/库"), I18n.t("链接"), I18n.t("生成BIN")};
        long used = 0;
        for (int i = 0; i < spans.length; i++) {
            if (spans[i] == null) continue;
            long d = Math.max(0, spans[i][1] - spans[i][0]);
            if (i == 0 && d < 300) continue;
            used += d;
            sb.append("  ").append(names[i]).append(" ").append(fmtSec(d));
        }
        long idle = totalMs - used;
        if (idle > 800) sb.append(I18n.t("  其余(启动/收尾) ")).append(fmtSec(idle));
        sb.append(I18n.t("  合计 ")).append(fmtSec(totalMs));
        return sb.toString();
    }

    /** -1 表示无关进程；其余对应 spans 下标。 */
    private static int classifyCompile(String cmd) {
        if (cmd == null) return -1;
        String c = cmd.toLowerCase();
        if (c.contains("ctags")) return 0;
        if (c.endsWith("/ld") || c.contains("/ld ") || c.contains("collect2") || c.contains("arm-none-eabi-ld")) return 3;
        if (c.contains("objcopy")) return 4;
        if (c.contains("cc1plus") || c.contains("cc1 ") || c.contains("arm-none-eabi-g++")
                || c.contains("arm-none-eabi-gcc") || c.contains("as ") || c.contains("/as")) {
            if (c.contains("/cores/") || c.contains("/packages/") || c.contains("core.a")) return 2;
            return 1;
        }
        return -1;
    }

    private static boolean coreRebuilt(ResourceMonitor mon) {
        if (mon == null || mon.timeline == null) return false;
        for (String[] rec : mon.timeline) {
            String c = rec[1] == null ? "" : rec[1].toLowerCase();
            if (c.contains("/cores/") && (c.contains("cc1plus") || c.contains("g++"))) return true;
        }
        return false;
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String shortPhase(String s) {
        if (s.startsWith("Compiling sketch")) return I18n.t("编译草图");
        if (s.startsWith("Compiling core")) return I18n.t("编译核心库");
        if (s.startsWith("Compiling librar")) return I18n.t("编译库");
        if (s.startsWith("Linking")) return I18n.t("链接");
        if (s.startsWith("Generating BIN")) return I18n.t("生成BIN");
        return s;
    }

    private static String fmtSec(long ms) {
        if (ms < 1000) return ms + " ms";
        return String.format(java.util.Locale.US, "%.1f s", ms / 1000.0);
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private static void closeQuietly(Process p) {
        try { p.getOutputStream().close(); } catch (Exception ignored) {}
        try { p.getInputStream().close(); } catch (Exception ignored) {}
        try { p.getErrorStream().close(); } catch (Exception ignored) {}
    }

    // ====================== ESP32 环境（便携 Python + esp32 核心） ======================

    /** 在 proot 里执行一条 arduino-cli 命令（用于核心索引/安装），日志实时回调。 */
    private int execProot(String label, List<String> toolArgs, Callback cb, AtomicBoolean cancel) throws IOException {
        List<String> cmd = new ArrayList<>();
        cmd.add(new File(prootDir, "proot").getAbsolutePath());
        cmd.add("-0");
        cmd.add("-r");
        cmd.add(rootfsDir.getAbsolutePath());
        cmd.add("-b");
        cmd.add("/dev");
        cmd.add("-b");
        cmd.add("/proc");
        cmd.add("-b");
        cmd.add("/sys");
        cmd.add("-b");
        cmd.add(homeDir.getAbsolutePath() + ":/root");
        cmd.add("-w");
        cmd.add("/root");
        cmd.add("/usr/bin/env");
        cmd.add("HOME=/root");
        cmd.add("PATH=" + PY_BIN_IN_PROOT + ":/usr/local/bin:/usr/bin:/bin");
        cmd.add("TMPDIR=/tmp");
        cmd.add("LANG=C.UTF-8");
        cmd.add("LC_ALL=C.UTF-8");
        cmd.addAll(toolArgs);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(prootDir);
        pb.redirectErrorStream(true);
        pb.environment().put("PROOT_LOADER", new File(prootDir, "proot_loader").getAbsolutePath());
        pb.environment().put("PROOT_TMP_DIR", tmpDir.getAbsolutePath());
        pb.environment().put("LD_LIBRARY_PATH", prootDir.getAbsolutePath());
        Process p = pb.start();
        Thread reader = new Thread(() -> {
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = rmAnsi(line);
                    if (!line.trim().isEmpty()) cb.log("  [" + label + "] " + line);
                }
            } catch (IOException ignored) {}
        }, "proot-exec-out");
        reader.start();
        while (true) {
            try {
                if (p.waitFor(200, java.util.concurrent.TimeUnit.MILLISECONDS)) break;
            } catch (InterruptedException ignored) {}
            if ((cancel != null && cancel.get()) || cb.cancelled()) {
                p.destroy();
                sleep(300);
                p.destroyForcibly();
                throw new IOException(I18n.t("已取消"));
            }
        }
        try { reader.join(2000); } catch (InterruptedException ignored) {}
        return p.exitValue();
    }

    /** 随 APK 内置的 ESP32 离线环境包（.arduino15：core 3.3.13 + arm64 工具链 + libs + 索引）。 */
    public static final String ESP32_ENV_ASSET = "esp32env.tar.xz";
    /** 内置 Python 运行环境包（解压到 home/py3）。 */
    public static final String PYTHON_ASSET = "python3.tar.xz";
    /** 当 APK 未内置环境包时的备用下载地址（CDN，支持断点续传）。 */
    public static final String ESP32_ENV_URL = "https://aka.doubaocdn.com/s/MmN6iQRcff";

    private void ensureEsp32Env(Callback cb, AtomicBoolean cancel) throws IOException {
        // 1) 便携 Python 3.11（解压后：home/py3/python/bin/python3）
        File pyBin = new File(homeDir, "py3/python/bin/python3");
        if (!pyBin.exists()) {
            deleteRecursive(new File(homeDir, "py3"));
            File pyDir = new File(homeDir, "py3");
            if (!pyDir.mkdirs()) throw new IOException(I18n.t("无法创建 py3 目录"));
            if (hasAsset(PYTHON_ASSET)) {
                cb.log(I18n.t("正在解压内置 Python 运行环境（约 100 MB）…"));
                extractAssetTarXz(PYTHON_ASSET, pyDir);
            } else {
                File tgz = obtainBundle("python3.tar.gz", PYTHON_URL, I18n.t("下载 Python 运行环境"), cb);
                cb.log(I18n.t("正在解压 Python 运行环境（约 29 MB 包 → 约 100 MB）…"));
                extractTarGz(tgz, pyDir);
            }
            if (!pyBin.exists()) {
                // 兜底：若包结构不是 python/bin/python3，找一下真实位置
                File alt = findPythonUnder(new File(homeDir, "py3"));
                if (alt == null) throw new IOException(I18n.t("Python 解压后找不到 python3 可执行文件"));
                cb.log(I18n.t("  Python 位于 ") + alt.getAbsolutePath());
            }
        }
        // 2) esp32 核心 + 工具链：优先使用 APK 内置的离线环境包，其次 CDN 下载，最后才在线安装
        if (!esp32CoreInstalled()) {
            if (hasAsset(ESP32_ENV_ASSET)) {
                // 清掉之前可能失败的残留（只清 esp32 自己的目录，不动 STM32 核心）
                deleteRecursive(new File(arduino15Dir, "packages/esp32"));
                deleteRecursive(new File(arduino15Dir, "packages/arduino/tools/dfu-util"));
                deleteRecursive(new File(arduino15Dir, "staging"));
                cb.log(I18n.t("正在安装内置 ESP32 运行环境（arduino-esp32 ") + ESP32_CORE_VERSION
                        + I18n.t(" + 工具链，解压约 2.4 GB，首次需要 1~2 分钟，无需联网）…"));
                extractAssetTarXz(ESP32_ENV_ASSET, arduino15Dir);
                if (!esp32CoreInstalled()) {
                    throw new IOException(I18n.t("内置 ESP32 环境解压后找不到核心文件，请重新安装 APK"));
                }
                cb.log(I18n.t("ESP32 运行环境已就绪（离线安装，无需下载）"));
            } else if (ESP32_ENV_URL != null && !ESP32_ENV_URL.isEmpty() && !ESP32_ENV_URL.startsWith("@@")) {
                cb.log(I18n.t("正在下载 ESP32 运行环境离线包（约 500 MB，支持断点续传）…"));
                deleteRecursive(new File(arduino15Dir, "packages/esp32"));
                deleteRecursive(new File(arduino15Dir, "packages/arduino/tools/dfu-util"));
                deleteRecursive(new File(arduino15Dir, "staging"));
                File tar = obtainBundle(ESP32_ENV_ASSET, ESP32_ENV_URL, I18n.t("下载 ESP32 运行环境"), cb);
                cb.log(I18n.t("正在解压 ESP32 运行环境（约 2.4 GB，首次需要 1~2 分钟）…"));
                extractTarXz(tar, arduino15Dir);
                if (tar.exists()) tar.delete();
                if (!esp32CoreInstalled()) {
                    throw new IOException(I18n.t("ESP32 环境包解压后找不到核心文件，请重试"));
                }
                cb.log(I18n.t("ESP32 运行环境已就绪"));
            } else {
                cb.log(I18n.t("首次使用 ESP32：在设备内安装 arduino-esp32 ") + ESP32_CORE_VERSION
                        + I18n.t(" 核心（核心 + 编译/烧录工具链需下载约 1.0~1.3 GB，请连 WiFi 并保持页面在前台）…"));
                int rc = execProot("esp32", java.util.Arrays.asList(
                        "/usr/local/bin/arduino-cli", "core", "update-index",
                        "--additional-urls", ESP32_INDEX_URL), cb, cancel);
                if (rc != 0 && !esp32IndexReady()) {
                    throw new IOException(I18n.t("ESP32 核心索引更新失败（退出码 ") + rc + I18n.t("），请检查网络后重试"));
                }
                if (rc != 0) {
                    cb.log(I18n.t("  提示：Arduino 官方索引不可达（国内网络常被劫持到 127.0.0.1），已跳过；"
                            + "ESP32 核心索引已就绪，继续安装。"));
                }
                rc = execProot("esp32", java.util.Arrays.asList(
                        "/usr/local/bin/arduino-cli", "core", "install",
                        "esp32:esp32@" + ESP32_CORE_VERSION,
                        "--additional-urls", ESP32_INDEX_URL), cb, cancel);
                if (rc != 0 || !esp32CoreInstalled()) {
                    throw new IOException(I18n.t("ESP32 核心安装失败（退出码 ") + rc + I18n.t("）。请确认手机能访问 GitHub/Arduino 源后重试"));
                }
                cb.log(I18n.t("ESP32 核心安装完成"));
            }
        }
    }

    private boolean hasAsset(String name) {
        try (InputStream in = ctx.getAssets().open(name)) {
            return in != null;
        } catch (Exception e) {
            return false;
        }
    }

    private void extractAssetTarXz(String assetName, File destDir) throws IOException {
        try (InputStream fis = new BufferedInputStream(ctx.getAssets().open(assetName), 1 << 20);
             XZCompressorInputStream xz = new XZCompressorInputStream(fis, true)) {
            extractTarStream(xz, destDir);
        }
    }

    private void extractAssetTarGz(String assetName, File destDir) throws IOException {
        try (InputStream fis = new BufferedInputStream(ctx.getAssets().open(assetName), 1 << 20);
             GzipCompressorInputStream gz = new GzipCompressorInputStream(fis, true)) {
            extractTarStream(gz, destDir);
        }
    }

    private static File findPythonUnder(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (k.isFile() && k.getName().equals("python3")) {
                String path = k.getAbsolutePath().replace('\\', '/');
                if (path.contains("/bin/python3")) return k;
            }
        }
        for (File k : kids) {
            if (k.isDirectory()) {
                File f = findPythonUnder(k);
                if (f != null) return f;
            }
        }
        return null;
    }

    /** 从 build 目录的 flash_args 收集 ESP32 多镜像（偏移 + 文件），并拷到 buildDir。 */
    private void collectEsp32Images(String base, File buildPath, File outDir, Result res, Callback cb) throws IOException {
        File flashArgs = new File(buildPath, "flash_args");
        List<int[]> offsets = new ArrayList<>();
        List<String> names = new ArrayList<>();
        if (flashArgs.exists()) {
            String txt = new String(Files.readAllBytes(flashArgs.toPath()), StandardCharsets.UTF_8);
            for (String raw : txt.split("\\r?\\n")) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("-")) continue;
                String[] parts = line.split("\\s+");
                if (parts.length < 2) continue;
                String offStr = parts[0].toLowerCase().replace("0x", "");
                try {
                    offsets.add(new int[]{Integer.parseInt(offStr, 16)});
                    names.add(parts[1]);
                } catch (Exception ignored) {}
            }
        }
        if (names.isEmpty()) {
            // 兜底：按 arduino-esp32 默认布局拼装
            cb.log(I18n.t("  未找到 flash_args，按默认分区偏移拼装 ESP32 镜像"));
            int bootOff = 0x1000;
            if (res.fqbn != null) {
                for (Esp32Chip c : Esp32Chip.values()) {
                    if (res.fqbn.equals("esp32:esp32:" + c.fqbnBoard)) bootOff = c.bootloaderOffset;
                }
            }
            offsets.add(new int[]{bootOff}); names.add(base + ".ino.bootloader.bin");
            offsets.add(new int[]{0x8000}); names.add(base + ".ino.partitions.bin");
            offsets.add(new int[]{0xE000}); names.add("boot_app0.bin");
            offsets.add(new int[]{0x10000}); names.add(base + ".ino.bin");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            File f = new File(buildPath, n);
            if (!f.exists()) f = new File(outDir, n);
            if (!f.exists()) {
                File alt = new File(arduino15Dir, "packages/esp32/hardware/esp32/" + ESP32_CORE_VERSION + "/tools/partitions/" + n);
                if (alt.exists()) f = alt;
            }
            if (!f.exists()) {
                cb.log(I18n.t("  ⚠ 缺少镜像文件 ") + n + I18n.t("，跳过"));
                continue;
            }
            File dst = new File(buildDir, base + "." + n);
            copyFile(f, dst);
            res.images.add(new Esp32Flasher.Image(offsets.get(i)[0], Files.readAllBytes(dst.toPath()), n));
            if (sb.length() > 0) sb.append("  ");
            sb.append(String.format(java.util.Locale.US, "%s@0x%X(%dKB)", n, offsets.get(i)[0], f.length() / 1024));
        }
        if (res.images.isEmpty()) throw new IOException(I18n.t("没有收集到任何 ESP32 镜像（flash_args 为空且默认文件缺失）"));
        cb.log(I18n.t("  ESP32 镜像：") + sb);
    }

    // ====================== 编译 ======================

    /** 编译 sketches/ 里的单个扁平草图：只拷 base.ino 以及同目录的 .h/.c/.cpp。 */
    public Result compile(String base, File sketchDir, Callback cb, AtomicBoolean cancel) {
        return compile(base, sketchDir, false, null, cb, cancel);
    }

    /**
     * 文件夹草图：
     *   - mainInoName 指定的那个 .ino 作为主入口（编译时临时改名成 <folder>.ino，arduino-cli 的要求）
     *   - 同目录其它 .ino：不含 setup()/loop() 的当辅助文件合并编译；含 setup()/loop() 的视为另一个完整程序，跳过
     *   - .h / .hpp / .c / .cpp / .s / .txt 全部参与编译
     */
    public Result compile(String base, File sketchDir, boolean wholeFolder, String mainInoName,
                          Callback cb, AtomicBoolean cancel) {
        return compile(base, sketchDir, wholeFolder, mainInoName, FQBN, null, cb, cancel);
    }

    /**
     * 三大系列通用编译入口。
     *
     * @param fqbnArg  arduino-cli 的 FQBN（STM32 系列由检测到的芯片决定；null 时按蓝桥杯 CT117E）
     * @param board    选中的板型；ESP32 系列会先确保 ESP32 核心/便携 Python 就绪，并收集多镜像
     */
    public Result compile(String base, File sketchDir, boolean wholeFolder, String mainInoName,
                          String fqbnArg, BoardTarget board,
                          Callback cb, AtomicBoolean cancel) {
        long t0 = System.currentTimeMillis();
        Result res = new Result();
        Process proc = null;
        final boolean esp32 = board != null && board.isEsp();
        final String fqbn = (fqbnArg != null && !fqbnArg.isEmpty()) ? fqbnArg : (board != null && board.fqbn != null ? board.fqbn : FQBN);
        res.fqbn = fqbn;
        res.esp32 = esp32;
        try {
            prepare(cb);
            checkCancel(cb);
            if (esp32) ensureEsp32Env(cb, cancel);
            checkCancel(cb);

            // 1) 准备草图目录：home/work/<base>/<base>.ino（可附带同目录的 .h/.cpp/.ino）
            File wk = new File(workRoot, base);
            deleteRecursive(wk);
            if (!wk.mkdirs()) throw new IOException(I18n.t("无法创建工作目录"));
            if (wholeFolder) {
                copyFolderSketch(sketchDir, wk, base, mainInoName, cb);
            } else {
                File[] src = sketchDir.listFiles();
                if (src != null) {
                    for (File f : src) {
                        if (!f.isFile() || f.getName().startsWith(".")) continue;
                        String n = f.getName().toLowerCase();
                        if (!(n.endsWith(".ino") || n.endsWith(".h") || n.endsWith(".hpp")
                                || n.endsWith(".c") || n.endsWith(".cpp") || n.endsWith(".s") || n.endsWith(".txt"))) continue;
                        // sketches/ 是扁平目录，里面可能放着多个互不相关的草图：
                        // 只拷当前正在编译的那一个 .ino，其余 .ino 一概不拷（否则多个 setup()/loop() 会重定义）。
                        if (n.endsWith(".ino") && !f.getName().equals(base + ".ino")) continue;
                        copyFile(f, new File(wk, f.getName()));
                    }
                }
            }
            File mainIno = new File(wk, base + ".ino");
            if (!mainIno.exists()) {
                throw new IOException(I18n.t("找不到主文件 ") + base + ".ino"
                        + (wholeFolder ? I18n.t("（文件夹草图要求主 .ino 与文件夹同名，例如 ") + base + "/" + base + I18n.t(".ino）") : ""));
            }
            if (wholeFolder) {
                int cnt = 0;
                StringBuilder names = new StringBuilder();
                File[] got = wk.listFiles();
                if (got != null) for (File g : got) {
                    if (!g.isFile() || g.getName().startsWith(".")) continue;
                    if (cnt > 0) names.append(' ');
                    names.append(g.getName());
                    cnt++;
                }
                cb.log(I18n.t("  参与编译：") + cnt + I18n.t(" 个文件 → ") + names);
            }

            // 2) 输出目录
            File outDir = new File(outRoot, base);
            deleteRecursive(outDir);
            if (!outDir.mkdirs()) throw new IOException(I18n.t("无法创建输出目录"));

            // 2.5) 持久化编译目录：核心库 core.a 和中间 .o 存在这里，第二次编译只重编草图
            //      （不给 --build-path 时 arduino-cli 用随机临时目录，等于每次都在冷编译）
            File bpRoot = new File(homeDir, "build");
            if (!bpRoot.exists()) bpRoot.mkdirs();
            File buildPath = new File(bpRoot, base);
            String stamp = esp32 ? (fqbn + "|esp32-" + ESP32_CORE_VERSION) : (fqbn + "|stm32-2.12.0|gcc-14.2.1");
            File stampFile = new File(buildPath, ".pmcu_stamp");
            boolean incr = false;
            String oldStamp = null;
            try {
                if (stampFile.exists()) {
                    oldStamp = new String(java.nio.file.Files.readAllBytes(stampFile.toPath()),
                            StandardCharsets.UTF_8).trim();
                }
            } catch (Exception ignored) {
            }
            if (stamp.equals(oldStamp) && (new File(buildPath, "core").exists()
                    || (esp32 && new File(buildPath, "flash_args").exists()))) {
                incr = true;
            } else {
                deleteRecursive(buildPath);
                if (!buildPath.mkdirs()) throw new IOException(I18n.t("无法创建编译缓存目录"));
                try {
                    java.nio.file.Files.write(stampFile.toPath(), stamp.getBytes(StandardCharsets.UTF_8));
                } catch (Exception ignored) {
                }
            }

            // 3) 拼 proot 命令行
            File prootBin = new File(prootDir, "proot");
            List<String> cmd = new ArrayList<>();
            cmd.add(prootBin.getAbsolutePath());
            cmd.add("-0");
            cmd.add("-r");
            cmd.add(rootfsDir.getAbsolutePath());
            cmd.add("-b");
            cmd.add("/dev");
            cmd.add("-b");
            cmd.add("/proc");
            cmd.add("-b");
            cmd.add("/sys");
            cmd.add("-b");
            cmd.add(homeDir.getAbsolutePath() + ":/root");
            cmd.add("-b");
            cmd.add(workRoot.getAbsolutePath() + ":/sketchwork");
            cmd.add("-b");
            cmd.add(outDir.getAbsolutePath() + ":/buildout");
            cmd.add("-w");
            cmd.add("/root");
            cmd.add("/usr/bin/env");
            cmd.add("HOME=/root");
            cmd.add("PATH=" + (esp32 ? PY_BIN_IN_PROOT + ":/usr/local/bin:/usr/bin:/bin" : "/usr/local/bin:/usr/bin:/bin"));
            cmd.add("TMPDIR=/tmp");
            cmd.add("LANG=C.UTF-8");
            cmd.add("LC_ALL=C.UTF-8");
            cmd.add("/usr/local/bin/arduino-cli");
            cmd.add("compile");
            cmd.add("--fqbn");
            cmd.add(fqbn);
            cmd.add("--jobs");
            cmd.add(String.valueOf(COMPILE_JOBS));
            cmd.add("--build-path");
            cmd.add("/root/build/" + base);
            cmd.add("--output-dir");
            cmd.add("/buildout");
            cmd.add("/sketchwork/" + base);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(prootDir);
            pb.redirectErrorStream(true);
            pb.environment().put("PROOT_LOADER", new File(prootDir, "proot_loader").getAbsolutePath());
            pb.environment().put("PROOT_TMP_DIR", tmpDir.getAbsolutePath());
            pb.environment().put("LD_LIBRARY_PATH", prootDir.getAbsolutePath());
            Log.d(TAG, "proot cmd: " + cmd);
            cb.log("$ arduino-cli compile --fqbn " + fqbn + " --jobs " + COMPILE_JOBS
                    + " --build-path /root/build/" + base + " " + base + ".ino");
            if (esp32) {
                cb.log(incr
                        ? I18n.t("  增量编译：ESP32 核心/库已缓存，本次只重编草图")
                        : I18n.t("  首次编译 ESP32：需要编译核心/库相关文件，这一次会慢一些，之后走缓存"));
            } else {
                cb.log(incr
                        ? I18n.t("  增量编译：核心库已缓存，本次只重编草图（通常几秒）")
                        : I18n.t("  首次/配置变更：需要重编 STM32 核心库，这一次会慢（约 30~60 秒），之后走缓存"));
            }
            proc = pb.start();

            final Process p = proc;
            final ResourceMonitor mon = ResourceMonitor.start(p);
            final StringBuilder logBuf = res.log;
            final int[] flashBytes = {0};
            final int[] ramBytes = {0};
            final Pattern pFlash = Pattern.compile("Sketch uses (\\d+) bytes");
            final Pattern pRam = Pattern.compile("Global variables use (\\d+) bytes");
            final long tProc = System.currentTimeMillis();
            final java.util.List<String> phaseNames = new java.util.ArrayList<>();
            final java.util.List<Long> phaseAt = new java.util.ArrayList<>();
            Thread reader = new Thread(() -> {
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String clean = rmAnsi(line);
                        if (logBuf.length() < 200000) logBuf.append(clean).append('\n');
                        Matcher m1 = pFlash.matcher(clean);
                        if (m1.find()) flashBytes[0] = Integer.parseInt(m1.group(1));
                        Matcher m2 = pRam.matcher(clean);
                        if (m2.find()) ramBytes[0] = Integer.parseInt(m2.group(1));
                        // 记下 arduino-cli 每个阶段的开头，用来算各阶段耗时
                        if (clean.startsWith("Compiling sketch") || clean.startsWith("Compiling core")
                                || clean.startsWith("Compiling librar") || clean.startsWith("Linking everything")
                                || clean.startsWith("Generating BIN")) {
                            phaseNames.add(clean.trim());
                            phaseAt.add(System.currentTimeMillis() - tProc);
                        }
                        if (!clean.startsWith("Archiving") && !clean.startsWith("Compiling")
                                && !clean.startsWith("Generating")) {
                            cb.log(clean);
                        } else if (logBuf.length() < 200000) {
                            // 仍然把进度行节流输出（每行都有意义，直接输出）
                            cb.log(clean);
                        }
                    }
                } catch (IOException ignored) {
                }
            }, "arduino-cli-out");
            reader.start();

            // 等待进程结束（可取消）
            int exit;
            while (true) {
                try {
                    if (proc.waitFor(200, java.util.concurrent.TimeUnit.MILLISECONDS)) break;
                } catch (InterruptedException ignored) {}
                if (cancel.get() || cb.cancelled()) {
                    proc.destroy();
                    sleep(300);
                    proc.destroyForcibly();
                    throw new IOException(I18n.t("已取消编译"));
                }
            }
            exit = proc.exitValue();
            reader.join(3000);
            long tEnd = System.currentTimeMillis() - tProc;
            mon.stop();
            // 阶段耗时摘要：优先用进程时间线（cc1plus / ld / objcopy 谁在跑），日志标记作为补充
            res.phaseSummary = buildPhaseSummary(mon, tEnd, phaseNames, phaseAt);
            if (!res.phaseSummary.isEmpty()) cb.log(res.phaseSummary);
            if (coreRebuilt(mon)) {
                cb.log(I18n.t("  说明：本次重新编译了 STM32 核心库（core.a），所以偏慢；核心库不变时会走缓存"));
            }
            res.flashBytes = flashBytes[0];
            res.ramBytes = ramBytes[0];
            res.timeMs = System.currentTimeMillis() - t0;

            if (exit != 0) {
                res.ok = false;
                res.error = extractError(res.log.toString());
                return res;
            }

            // 4) 收集产物
            File bin = null, hex = null;
            File[] outs = outDir.listFiles();
            if (esp32) {
                // ESP32：从 flash_args 收集 bootloader/partitions/boot_app0/app 多镜像
                collectEsp32Images(base, buildPath, outDir, res, cb);
                // binFile 兼容字段：优先 merged.bin（整片单文件），没有就取 app 的 .ino.bin
                File merged = new File(outDir, base + ".ino.merged.bin");
                if (!merged.exists()) merged = new File(buildPath, base + ".ino.merged.bin");
                if (merged.exists()) bin = merged;
                else if (outs != null) {
                    for (File f : outs) {
                        if (f.getName().equals(base + ".ino.bin")) bin = f;
                    }
                }
            }
            if (!esp32 && outs != null) {
                for (File f : outs) {
                    if (f.getName().endsWith(".bin")) bin = f;
                    else if (f.getName().endsWith(".hex")) hex = f;
                }
            }
            if (bin == null) {
                // 兜底：万一 /buildout 绑定没生效，arduino-cli 会把产物写进 rootfs 里的目录
                File alt = new File(rootfsDir, "buildout");
                for (File dir : new File[]{outDir, alt, outRoot}) {
                    bin = findFile(dir, ".bin", bin);
                    hex = findFile(dir, ".hex", hex);
                }
                if (bin != null) cb.log(I18n.t("提示：产物位于 ") + bin.getAbsolutePath());
            }
            if (bin == null) {
                res.ok = false;
                res.error = I18n.t("编译结束但未找到 .bin 输出（输出目录 ") + outDir.getAbsolutePath() + I18n.t(" 为空）");
                return res;
            }
            File dstBin = new File(buildDir, base + ".bin");
            File dstHex = new File(buildDir, base + ".hex");
            copyFile(bin, dstBin);
            if (hex != null) copyFile(hex, dstHex);
            res.binFile = dstBin;
            res.hexFile = hex != null ? dstHex : null;
            if (res.flashBytes <= 0) res.flashBytes = (int) dstBin.length();
            res.ok = true;
            return res;
        } catch (Exception e) {
            if (proc != null) {
                try { proc.destroyForcibly(); } catch (Exception ignored) {}
            }
            res.ok = false;
            String msg = e.getMessage();
            if (msg == null) msg = e.getClass().getSimpleName();
            res.error = msg;
            res.timeMs = System.currentTimeMillis() - t0;
            return res;
        }
    }

    /** 在 dir 中（含一层子目录）查找指定后缀的文件。 */
    private static File findFile(File dir, String suffix, File fallback) {
        if (fallback != null || dir == null || !dir.isDirectory()) return fallback;
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (k.isFile() && k.getName().endsWith(suffix)) return k;
        }
        for (File k : kids) {
            if (k.isDirectory()) {
                File[] sub = k.listFiles();
                if (sub == null) continue;
                for (File g : sub) {
                    if (g.isFile() && g.getName().endsWith(suffix)) return g;
                }
            }
        }
        return null;
    }

    private static boolean sameName(String base, File f) {
        return f.getName().equals(base + ".ino");
    }

    private static String extractError(String log) {
        StringBuilder errs = new StringBuilder();
        String[] lines = log.split("\n");
        for (String l : lines) {
            String s = l.trim();
            if (s.isEmpty()) continue;
            if (s.contains("error:") || s.contains("Error") || s.contains("undefined reference")
                    || s.contains("fatal error") || s.contains("No such file")) {
                if (errs.length() > 0) errs.append('\n');
                if (errs.length() < 1600) errs.append(s);
            }
        }
        if (errs.length() == 0) {
            // 取最后几行
            int start = Math.max(0, lines.length - 4);
            for (int i = start; i < lines.length; i++) {
                if (!lines[i].trim().isEmpty()) {
                    if (errs.length() > 0) errs.append('\n');
                    errs.append(lines[i].trim());
                }
            }
        }
        if (errs.length() == 0) errs.append(I18n.t("编译失败（退出码非 0）"));
        if (errs.length() > 1200) errs.setLength(1200);
        return errs.toString();
    }

    /** 判断一个 .ino 是否自己定义了 setup()/loop()（= 一个完整程序）。 */
    private static boolean inoHasEntry(File f) {
        try {
            String t = new String(readAll(f), StandardCharsets.UTF_8);
            return t.matches("(?s).*\\b(void|int)\\s+setup\\s*\\(.*")
                    && t.matches("(?s).*\\bvoid\\s+loop\\s*\\(.*");
        } catch (Exception e) {
            return true;   // 读不了就当完整程序
        }
    }

    /** 文件名 → 合法 C++ 标识符片段（lcd_cpu_info(1) → lcd_cpu_info_1）。 */
    private static String safeIdent(String name) {
        String base = name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_') sb.append(c);
            else sb.append('_');
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '_') sb.setLength(sb.length() - 1);
        if (sb.length() == 0) sb.append('x');
        char c0 = sb.charAt(0);
        if (!((c0 >= 'A' && c0 <= 'Z') || (c0 >= 'a' && c0 <= 'z') || c0 == '_')) sb.insert(0, 'x');
        return sb.toString();
    }

    /** 在 text 的 fn（setup/loop）函数体末尾插入一行调用；找不到函数返回 null。 */
    private static String injectCall(String text, String fn, String call) {
        Matcher m = Pattern.compile("\\bvoid\\s+" + fn + "\\s*\\([^)]*\\)\\s*\\{").matcher(text);
        if (!m.find()) return null;
        int open = text.indexOf('{', m.start());
        if (open < 0) return null;
        int depth = 0, i = open;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) break; }
        }
        if (i >= text.length()) return null;
        return text.substring(0, i) + "  " + call + "\n" + text.substring(i);
    }

    /**
     * 文件夹草图 → 工作区：
     *   · 全部 .h/.c/.cpp/.s/.txt 原样拷入
     *   · 主入口 .ino 写为 <base>.ino
     *   · 其它"完整程序"（自带 setup/loop）自动改名为 setup_<文件>/loop_<文件>，
     *     并在主程序的 setup()/loop() 末尾自动挂上调用 —— 这样两个程序的功能都会跑
     *   · 不含 setup/loop 的 .ino 按原样合并
     */
    private static void copyFolderSketch(File src, File dst, String base, String mainInoName, Callback cb)
            throws IOException {
        File[] fs = src.listFiles();
        if (fs == null) throw new IOException(I18n.t("文件夹为空: ") + src.getName());
        if (!dst.exists() && !dst.mkdirs()) throw new IOException(I18n.t("无法创建目录"));

        List<File> inos = new ArrayList<>();
        for (File f : fs) {
            if (f.getName().startsWith(".") || f.isDirectory()) continue;
            String n = f.getName().toLowerCase();
            if (n.endsWith(".ino")) { inos.add(f); continue; }
            if (n.endsWith(".h") || n.endsWith(".hpp") || n.endsWith(".c") || n.endsWith(".cpp")
                    || n.endsWith(".s") || n.endsWith(".spp") || n.endsWith(".txt")) {
                copyFile(f, new File(dst, f.getName()));
            }
        }
        if (inos.isEmpty()) throw new IOException(I18n.t("文件夹里没有 .ino 文件"));

        // 选主入口：优先与文件夹同名，其次第一个完整程序
        String mainName = (mainInoName == null || mainInoName.isEmpty()) ? base + ".ino" : mainInoName;
        File mainFile = null;
        for (File f : inos) if (f.getName().equalsIgnoreCase(mainName)) { mainFile = f; break; }
        if (mainFile == null) for (File f : inos) if (inoHasEntry(f)) { mainFile = f; break; }
        if (mainFile == null) mainFile = inos.get(0);

        String mainText = new String(readAll(mainFile), StandardCharsets.UTF_8);
        List<String> protos = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<String[]> calls = new ArrayList<>();     // {setupFn, loopFn}
        List<String> usedSuf = new ArrayList<>();

        final String mainOutName = base + ".ino";
        int extraIdx = 0;
        for (File f : inos) {
            if (f.equals(mainFile)) continue;
            String text = new String(readAll(f), StandardCharsets.UTF_8);
            // 关键：其它文件不能占用 <文件夹名>.ino 这个名字，否则会被主文件覆盖，
            // 结果就是链接时报 undefined reference to 'setup_xxx()'
            String outName = f.getName();
            if (outName.equalsIgnoreCase(mainOutName)) {
                extraIdx++;
                outName = "extra" + extraIdx + "_" + outName;
            }
            if (inoHasEntry(f)) {
                String suf = safeIdent(f.getName());
                String baseSuf = suf;
                int dup = 2;
                while (usedSuf.contains(suf)) { suf = baseSuf + "_" + dup; dup++; }
                usedSuf.add(suf);
                String s2 = text.replaceAll("\\bvoid\\s+setup\\s*\\(", "void setup_" + suf + "(")
                               .replaceAll("\\bvoid\\s+loop\\s*\\(", "void loop_" + suf + "(");
                try (OutputStream os = new FileOutputStream(new File(dst, outName))) {
                    os.write(s2.getBytes(StandardCharsets.UTF_8));
                }
                calls.add(new String[]{"setup_" + suf, "loop_" + suf});
                protos.add("void setup_" + suf + "();");
                protos.add("void loop_" + suf + "();");
                notes.add(f.getName() + " → setup_" + suf + "() / loop_" + suf + "()");
            } else {
                copyFile(f, new File(dst, outName));
                notes.add(f.getName() + I18n.t(" → 直接合并"));
            }
        }

        if (!calls.isEmpty()) {
            StringBuilder head = new StringBuilder();
            head.append(I18n.t("// [PocketMCU] 文件夹合并：以下完整程序的入口已改名，由本文件的 setup()/loop() 自动调用\n"));
            for (String pr : protos) head.append(pr).append('\n');
            head.append('\n');
            mainText = head + mainText;

            boolean hasSetup = true, hasLoop = true;
            String t = mainText;
            for (String[] c : calls) {
                String r1 = injectCall(t, "setup", c[0] + "();");
                if (r1 == null) { hasSetup = false; break; }
                t = r1;
                String r2 = injectCall(t, "loop", c[1] + "();");
                if (r2 == null) { hasLoop = false; break; }
                t = r2;
            }
            if (!hasSetup || !hasLoop) {
                StringBuilder tail = new StringBuilder("\n");
                if (!hasSetup) {
                    tail.append("void setup() {\n");
                    for (String[] c : calls) tail.append("  ").append(c[0]).append("();\n");
                    tail.append("}\n");
                }
                if (!hasLoop) {
                    tail.append("void loop() {\n");
                    for (String[] c : calls) tail.append("  ").append(c[1]).append("();\n");
                    tail.append("}\n");
                }
                t = t + tail;
                cb.log(I18n.t("  ⚠ 主文件没有 setup()/loop()，已自动补上并调用各程序"));
            }
            mainText = t;
            cb.log(I18n.t("  已合并 ") + calls.size() + I18n.t(" 个完整程序（入口改名 + 自动调用）："));
            for (String nt : notes) cb.log("    " + nt);
        } else if (!notes.isEmpty()) {
            cb.log(I18n.t("  合并辅助文件：") + String.join(I18n.t("、"), notes));
        }

        try (OutputStream os = new FileOutputStream(new File(dst, base + ".ino"))) {
            os.write(mainText.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }
}