package com.pocketmcu.toolchain;


import com.pocketmcu.i18n.I18n;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 采样一个进程（及其子进程树）的 CPU / 内存占用。
 *
 * <p>编译是一次 proot → arduino-cli → 一堆 gcc/cc1plus 的进程树，
 * 只盯 proot 自己看到的数字会严重偏小，所以按 ppid 链把子孙进程一起算进来。
 * 数据来自 /proc/&lt;pid&gt;/stat（utime/stime/cutime/cstime/rss），不需要 root。</p>
 */
public final class ResourceMonitor {

    private static final String TAG = "ResMon";
    private static final int HZ = 100;          // Linux USER_HZ
    private static final int PAGE_KB = 4;       // 页大小（KB）
    private static final long TICK_MS = 250;

    private final long rootPid;
    private final long startMs = System.currentTimeMillis();
    private volatile boolean running = true;
    private Thread thread;

    /** 采样期间见过的最大「整棵树 RSS 之和」，单位 KB。 */
    private volatile long peakTreeRssKb;
    /** 累计 CPU 时间（秒），含已退出的子进程。 */
    private volatile double cpuSeconds;
    /** 树里最多同时活着多少个进程（顺带能看出并行编译度）。 */
    private volatile int peakProcs;
    /**
     * 进程时间线：每行 {pid, cmdline, 首次出现(ms), 最后出现(ms)}。
     * 用来在没有靠谱日志的情况下判断「时间花在 cc1plus 还是 ld 还是 objcopy」。
     */
    public final java.util.List<String[]> timeline = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    private final Map<Long, String[]> timelineIndex = new HashMap<>();

    public final int cores = Math.max(1, Runtime.getRuntime().availableProcessors());

    private ResourceMonitor(long rootPid) {
        this.rootPid = rootPid;
    }

    public static ResourceMonitor start(Process p) {
        long pid = -1;
        try {
            pid = pidOf(p);
        } catch (Throwable ignored) {
        }
        ResourceMonitor m = new ResourceMonitor(pid);
        if (pid <= 0) return m;
        m.thread = new Thread(m::loop, "resmon");
        m.thread.setDaemon(true);
        m.thread.start();
        return m;
    }

    /** Java 8 的 Process 没有 pid()，这里三路兜底。 */
    private static long pidOf(Process p) {
        // ① 反射拿 pid（Android 的 java.lang.ProcessManager$ProcessImpl 有 pid 字段）
        try {
            java.lang.reflect.Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            Object v = f.get(p);
            if (v instanceof Integer && (Integer) v > 0) return (Integer) v;
            if (v instanceof Long && (Long) v > 0) return (Long) v;
        } catch (Throwable ignored) {
        }
        // ② 找「父进程是 App 自己 + 命令行里有 proot」的最新进程
        long self = selfPid();
        long byParent = newestMatching(self, true);
        if (byParent > 0) return byParent;
        // ③ 退一步：任何命令行里有 proot 的最新进程
        return newestMatching(-1, true);
    }

    private static long selfPid() {
        try {
            return Long.parseLong(new File("/proc/self").getCanonicalFile().getName());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 在 /proc 里找 cmdline 含 proot、且（ppidFilter<0 时忽略父进程）父进程匹配的最新进程。 */
    private static long newestMatching(long ppidFilter, boolean needProot) {
        File[] dirs = new File("/proc").listFiles();
        if (dirs == null) return -1;
        long best = -1, bestStart = -1;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            long pid;
            try {
                pid = Long.parseLong(d.getName());
            } catch (NumberFormatException e) {
                continue;
            }
            try {
                String cmd = new String(java.nio.file.Files.readAllBytes(
                        new File(d, "cmdline").toPath()), "UTF-8");
                if (cmd.isEmpty()) continue;
                if (needProot && !cmd.contains("proot")) continue;
                long[] st = stat(pid);
                if (st == null) continue;
                if (ppidFilter >= 0 && st[0] != ppidFilter) continue;
                if (st[6] > bestStart) { bestStart = st[6]; best = pid; }
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    private void loop() {
        while (running) {
            try {
                sample();
            } catch (Throwable t) {
                Log.w(TAG, "sample failed", t);
            }
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
        // 收尾再采一次，尽量把最后退出的子进程算进去
        try {
            sample();
        } catch (Throwable ignored) {
        }
    }

    private void sample() {
        File[] dirs = new File("/proc").listFiles();
        if (dirs == null) return;
        Map<Long, long[]> statMap = new HashMap<>();   // pid -> stat
        Map<Long, Long> ppidMap = new HashMap<>();
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            long pid;
            try {
                pid = Long.parseLong(d.getName());
            } catch (NumberFormatException e) {
                continue;
            }
            long[] st = stat(pid);
            if (st == null) continue;
            statMap.put(pid, st);
            ppidMap.put(pid, st[0]);
        }
        if (!statMap.containsKey(rootPid)) return;

        // 从 root 往下扩出整棵树
        Set<Long> tree = new HashSet<>();
        tree.add(rootPid);
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<Long, Long> e : ppidMap.entrySet()) {
                if (tree.contains(e.getKey())) continue;
                if (tree.contains(e.getValue())) {
                    tree.add(e.getKey());
                    grew = true;
                }
            }
        }

        long rssKb = 0;
        double ticks = 0;
        long[] rootStat = statMap.get(rootPid);
        // root 自己 + 它已回收的子进程（cutime/cstime）
        ticks += rootStat[1] + rootStat[2] + rootStat[3] + rootStat[4];
        for (Long pid : tree) {
            long[] st = statMap.get(pid);
            if (st == null) continue;
            rssKb += st[5];   // rss，见 stat() 的索引说明
            if (pid != rootPid) ticks += st[1] + st[2];
        }
        // 记录新出现的进程（只读一次 cmdline）
        long now = System.currentTimeMillis() - startMs;
        for (Long pid : tree) {
            if (timelineIndex.containsKey(pid)) {
                timelineIndex.get(pid)[3] = String.valueOf(now);
                continue;
            }
            String cmd = cmdline(pid);
            if (cmd == null || cmd.isEmpty()) continue;
            String[] rec = new String[]{String.valueOf(pid), cmd, String.valueOf(now), String.valueOf(now)};
            timelineIndex.put(pid, rec);
            timeline.add(rec);
        }

        if (rssKb > peakTreeRssKb) peakTreeRssKb = rssKb;
        if (tree.size() > peakProcs) peakProcs = tree.size();
        double sec = ticks / HZ;
        if (sec > cpuSeconds) cpuSeconds = sec;
    }

    /**
     * 读一条 /proc/&lt;pid&gt;/stat。
     * 返回 [ppid, utime, stime, cutime, cstime, rssKb, starttime]，读不到返回 null。
     */
    private static String cmdline(long pid) {
        try {
            byte[] raw = java.nio.file.Files.readAllBytes(new File("/proc/" + pid + "/cmdline").toPath());
            if (raw.length == 0) return null;
            return new String(raw, "UTF-8").replace('\0', ' ').trim();
        } catch (Throwable t) {
            return null;
        }
    }

    private static long[] stat(long pid) {
        try {
            byte[] raw = java.nio.file.Files.readAllBytes(new File("/proc/" + pid + "/stat").toPath());
            String s = new String(raw, "UTF-8");
            int rp = s.lastIndexOf(')');
            if (rp < 0) return null;
            String[] t = s.substring(rp + 2).trim().split("\\s+");
            // t[0]=state t[1]=ppid ... t[11]=utime t[12]=stime t[13]=cutime t[14]=cstime
            // t[21]=rss(页) t[19]=starttime
            long ppid = Long.parseLong(t[1]);
            long utime = Long.parseLong(t[11]);
            long stime = Long.parseLong(t[12]);
            long cutime = Long.parseLong(t[13]);
            long cstime = Long.parseLong(t[14]);
            long start = Long.parseLong(t[19]);
            long rss = Long.parseLong(t[21]) * PAGE_KB;
            return new long[]{ppid, utime, stime, cutime, cstime, rss, start};
        } catch (Throwable t) {
            return null;
        }
    }

    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(400);
            } catch (InterruptedException ignored) {
            }
        }
    }

    public long peakRssKb() {
        return peakTreeRssKb;
    }

    public double cpuSeconds() {
        return cpuSeconds;
    }

    public long elapsedMs() {
        return System.currentTimeMillis() - startMs;
    }

    /** 平均占整机 CPU 的百分比（8 核全开 = 800%）。 */
    public double avgCpuPercent() {
        long el = elapsedMs();
        if (el <= 0) return 0;
        return cpuSeconds * 1000.0 * 100.0 / el;
    }

    /** 平均折合「几个核在跑」。 */
    public double avgCores() {
        long el = elapsedMs();
        if (el <= 0) return 0;
        return cpuSeconds * 1000.0 / el;
    }

    public int peakProcs() {
        return peakProcs;
    }

    /** 一行给日志用的摘要。 */
    public String summary() {
        return String.format(java.util.Locale.US,
                I18n.t("CPU 平均 %.0f%%（约 %.2f 核 / 共 %d 核）· CPU 时间 %.1f s · 内存峰值 %.1f MB · 峰值进程 %d 个"),
                avgCpuPercent(), avgCores(), cores, cpuSeconds, peakTreeRssKb / 1024.0, peakProcs);
    }

    /** 采样到的进程名（调试用）。 */
    public static List<String> runningCmds() {
        List<String> list = new ArrayList<>();
        File[] dirs = new File("/proc").listFiles();
        if (dirs == null) return list;
        for (File d : dirs) {
            try {
                String cmd = new String(java.nio.file.Files.readAllBytes(
                        new File(d, "cmdline").toPath()), "UTF-8");
                if (!cmd.isEmpty()) list.add(cmd.replace('\0', ' '));
            } catch (Throwable ignored) {
            }
        }
        return list;
    }
}