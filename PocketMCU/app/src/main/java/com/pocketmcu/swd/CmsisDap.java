package com.pocketmcu.swd;


import com.pocketmcu.i18n.I18n;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbRequest;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * CMSIS-DAP (DAPLink) 的 USB HID / 厂商接口传输层。
 * 只实现 SWD 烧录需要的命令：Info / Connect / TransferConfigure / Transfer / SWJ_Clock / SWJ_Sequence / ResetTarget。
 */
public class CmsisDap {

    private static final String TAG = "PocketMCU";
    public static final int PACKET = 64;

    // CMSIS-DAP 命令码
    public static final int CMD_INFO = 0x00;
    public static final int CMD_CONNECT = 0x02;
    public static final int CMD_DISCONNECT = 0x03;
    public static final int CMD_TRANSFER_CONFIGURE = 0x04;
    public static final int CMD_TRANSFER = 0x05;
    public static final int CMD_RESET_TARGET = 0x0A;
    public static final int CMD_SWJ_PINS = 0x10;
    public static final int CMD_SWJ_CLOCK = 0x11;
    public static final int CMD_SWJ_SEQUENCE = 0x12;

    /** DAP_SWJ_Pins 的位图：bit7 = nRESET */
    public static final int PIN_NRESET = 0x80;

    public static final int DAP_OK = 0x00;

    private final UsbDeviceConnection conn;
    private final UsbDevice device;
    private final UsbEndpoint epIn;
    private final UsbEndpoint epOut;
    private final int ifaceId;
    private final boolean hid;
    private final UsbInterface usbInterface;
    private boolean closed = false;

    // 专用 IN 读取线程：常驻一个 UsbRequest，避免反复 create/cancel 触发 libusbhost 竞态崩溃
    private final LinkedBlockingQueue<byte[]> inQueue = new LinkedBlockingQueue<>();
    private volatile boolean readerRun = false;
    private volatile boolean readerAlive = false;
    private volatile UsbRequest readerReq = null;
    private Thread readerThread = null;

    private CmsisDap(UsbDeviceConnection conn, UsbDevice device, UsbInterface iface,
                     UsbEndpoint epIn, UsbEndpoint epOut, boolean hid) {
        this.conn = conn;
        this.device = device;
        this.usbInterface = iface;
        this.ifaceId = iface.getId();
        this.epIn = epIn;
        this.epOut = epOut;
        this.hid = hid;
    }

    /** 在已获权限的设备中寻找 CMSIS-DAP 接口并打开。 */
    public static CmsisDap open(UsbManager um, UsbDevice dev) throws IOException {
        List<Candidate> hids = new ArrayList<>();
        List<Candidate> vendors = new ArrayList<>();
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface itf = dev.getInterface(i);
            int cls = itf.getInterfaceClass();
            UsbEndpoint in = null, out = null;
            for (int e = 0; e < itf.getEndpointCount(); e++) {
                UsbEndpoint ep = itf.getEndpoint(e);
                int t = ep.getType();
                if (t != UsbConstants.USB_ENDPOINT_XFER_INT && t != UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    // HID 的 IN 端点在 descriptor 中应是 INTERRUPT；仍允许 bulk
                }
                if (ep.getDirection() == UsbConstants.USB_DIR_IN) {
                    if (in == null || t == UsbConstants.USB_ENDPOINT_XFER_INT) in = ep;
                } else {
                    if (out == null) out = ep;
                }
            }
            if (in == null) continue;
            Candidate c = new Candidate(itf, in, out, cls == UsbConstants.USB_CLASS_HID);
            if (cls == UsbConstants.USB_CLASS_HID) hids.add(c);
            else if (cls == 0xFF || cls == 0x00) vendors.add(c);
        }
        List<Candidate> all = new ArrayList<>();
        all.addAll(hids);
        all.addAll(vendors);
        StringBuilder why = new StringBuilder();
        try {
        for (Candidate c : all) {
            String tag = String.format(I18n.t("接口%d(class=0x%02X,ep=%d)"), c.itf.getId(), c.itf.getInterfaceClass(), c.itf.getEndpointCount());
            String err = null;
            // 该 DAPLink 固件用一次后常不再回 DAP_Info：关掉连接重开几轮，最后用 SET_CONFIGURATION 软复位
            for (int round = 0; round < 4; round++) {
                if (round == 3) {
                    softResetUsb(um, dev);
                    try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                } else if (round > 0) {
                    try { Thread.sleep(150); } catch (InterruptedException ignored) {}
                }
                UsbDeviceConnection conn = um.openDevice(dev);
                if (conn == null) {
                    err = I18n.t("openDevice 返回 null（没权限或设备已被占用）");
                    continue;
                }
                boolean ok;
                try {
                    ok = conn.claimInterface(c.itf, true);
                } catch (Exception e) {
                    ok = false;
                }
                if (!ok) {
                    err = I18n.t("claimInterface 失败");
                    try { conn.close(); } catch (Exception ignored) {}
                    continue;
                }
                CmsisDap dap = new CmsisDap(conn, dev, c.itf, c.in, c.out, c.hid);
                try {
                    Log.d(TAG, String.format(I18n.t("接口%d 第%d轮 端点: IN=0x%02X(type=%d,max=%d) OUT=%s"),
                            c.itf.getId(), round + 1, c.in.getAddress(), c.in.getType(), c.in.getMaxPacketSize(),
                            c.out == null ? I18n.t("无") : String.format("0x%02X(type=%d,max=%d)",
                                    c.out.getAddress(), c.out.getType(), c.out.getMaxPacketSize())));
                    dap.startReader();
                    dap.setIdle();
                    dap.drainInputs();
                    String fw = dap.infoString(0x04);
                    String prod = dap.infoString(0x02);
                    Log.d(TAG, "CMSIS-DAP found(round " + (round + 1) + "): fw=" + fw + " prod=" + prod);
                    return dap;
                } catch (Exception e) {
                    err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    Log.w(TAG, I18n.t("DAP_Info 第") + (round + 1) + I18n.t("轮失败 on ") + tag + ": " + err);
                    dap.close();
                }
            }
            why.append(tag).append(I18n.t(": 4 轮探测均失败(")).append(err).append(I18n.t(")；"));
        }
        throw new IOException(I18n.t("未找到 CMSIS-DAP 调试接口 —— ") + why);
        } catch (IOException io) {
            throw io;
        } catch (Throwable t) {
            throw new IOException(I18n.t("打开 CMSIS-DAP 接口异常: ") + t);
        }
    }

    /** 用标准 USB 请求把设备重新配置一遍，等价于软件拔插，能救回不回话的 DAPLink。 */
    private static void softResetUsb(UsbManager um, UsbDevice dev) {
        UsbDeviceConnection c = null;
        try {
            c = um.openDevice(dev);
            if (c == null) return;
            int cfg = 1;
            try { if (dev.getConfigurationCount() > 0) cfg = dev.getConfiguration(0).getId(); } catch (Throwable ignored) {}
            try { c.controlTransfer(0x00, 0x09, 0, 0, null, 0, 1000); } catch (Throwable ignored) {}
            try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            try { c.controlTransfer(0x00, 0x09, cfg, 0, null, 0, 1000); } catch (Throwable ignored) {}
            Log.d(TAG, I18n.t("已对设备做 USB 软复位，配置=") + cfg);
        } catch (Throwable ignored) {
        } finally {
            if (c != null) { try { c.close(); } catch (Throwable ignored) {} }
        }
    }

    private static final class Candidate {
        final UsbInterface itf;
        final UsbEndpoint in, out;
        final boolean hid;
        Candidate(UsbInterface itf, UsbEndpoint in, UsbEndpoint out, boolean hid) {
            this.itf = itf; this.in = in; this.out = out; this.hid = hid;
        }
    }

    public UsbDevice getDevice() { return device; }
    public boolean isHid() { return hid; }

    public void close() {
        if (closed) return;
        closed = true;
        // 顺序很重要：先停读取线程（等它退出 requestWait）再关连接，否则 native 层野指针会闪退
        stopReader();
        try { conn.releaseInterface(usbInterface); } catch (Exception ignored) {}
        try { conn.close(); } catch (Exception ignored) {}
    }

    // ====================== IN 中断端点常驻读线程 ======================
    // 参考 pyOCD / DAP.js 的做法：CMSIS-DAP 的应答是从 HID 的中断 IN 端点（或厂商 bulk IN）读回来的，
    // 而不是 GET_REPORT 控制传输（不少 DAPLink 固件根本不实现 GetReport(Input)，会返回陈旧/全 0 数据）。

    private void startReader() {
        if (epIn == null) return;
        readerRun = true;
        readerAlive = true;
        readerThread = new Thread(new Runnable() {
            @Override
            public void run() {
                Log.d(TAG, I18n.t("IN 读取线程启动: ep=0x") + Integer.toHexString(epIn.getAddress())
                        + " type=" + epIn.getType() + " max=" + epIn.getMaxPacketSize());
                while (readerRun) {
                    UsbRequest r = new UsbRequest();
                    try {
                        if (!r.initialize(conn, epIn)) {
                            Log.w(TAG, I18n.t("UsbRequest 初始化失败（IN 端点）"));
                            break;
                        }
                        readerReq = r;
                        ByteBuffer bb = ByteBuffer.allocate(PACKET);
                        if (!r.queue(bb)) {
                            Log.w(TAG, I18n.t("UsbRequest 排队失败（IN 端点）"));
                            break;
                        }
                        UsbRequest done = conn.requestWait();
                        if (!readerRun) break;
                        if (done == r) {
                            int len = bb.position();
                            if (len <= 0) len = PACKET;
                            if (len > PACKET) len = PACKET;
                            byte[] out = new byte[PACKET];
                            System.arraycopy(bb.array(), 0, out, 0, len);
                            inQueue.offer(out);
                            Log.d(TAG, I18n.t("IN 收到 ") + len + I18n.t(" 字节: ") + hex(out, 8));
                        }
                    } catch (Throwable t) {
                        if (readerRun) Log.w(TAG, I18n.t("IN 读取线程异常: ") + t);
                        break;
                    } finally {
                        readerReq = null;
                        try { r.close(); } catch (Throwable ignored) {}
                    }
                }
                readerAlive = false;
                Log.d(TAG, I18n.t("IN 读取线程退出"));
            }
        }, "dap-in-reader");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    private void stopReader() {
        readerRun = false;
        UsbRequest r = readerReq;
        if (r != null) {
            try { r.cancel(); } catch (Throwable ignored) {}
        }
        Thread t = readerThread;
        if (t != null && t != Thread.currentThread()) {
            try { t.join(700); } catch (InterruptedException ignored) {}
        }
        readerAlive = false;
        inQueue.clear();
    }

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(n, b.length); i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }

    /** 去掉可能存在的 HID report ID 前缀（只有「00 00 …」双 0 开头才是 reportID + DAP_Info）。 */
    private static void stripReportId(byte[] buf) {
        if ((buf[0] & 0xFF) == 0x00 && (buf[1] & 0xFF) == 0x00) {
            System.arraycopy(buf, 1, buf, 0, PACKET - 1);
        }
    }

    // ====================== 底层收发 ======================

    /**
     * mode 0 = 自动（HID 先 SET_REPORT，失败再走 OUT 端点）；
     * mode 1 = 强制 SET_REPORT；mode 2 = 强制 OUT 端点（HID 也允许）。
     */
    private void writePacket(byte[] data, int mode) throws IOException {
        byte[] pkt = new byte[PACKET];
        System.arraycopy(data, 0, pkt, 0, Math.min(data.length, PACKET));
        String err = null;
        if (hid && mode != 2) {
            int r = conn.controlTransfer(0x21, 0x09 /* SET_REPORT */, 0x0200, ifaceId, pkt, PACKET, 1500);
            if (r >= 0) return;
            err = "SET_REPORT=" + r;
            if (mode == 1) throw new IOException(I18n.t("DAP 写入失败 (") + err + ")");
        }
        if (epOut != null) {
            int r = conn.bulkTransfer(epOut, pkt, PACKET, 1500);
            if (r >= 0) return;
            err = (err == null ? "" : err + " ") + I18n.t("OUT端点=") + r;
        } else if (err == null) {
            err = I18n.t("该接口没有 OUT 端点");
        }
        throw new IOException(I18n.t("DAP 写入失败 (") + err + ")");
    }

    /** 请求一次 SET_IDLE，部分 HID 固件不发 idle 不回报文。 */
    private void setIdle() {
        try { conn.controlTransfer(0x21, 0x0A, 0, ifaceId, new byte[0], 0, 500); } catch (Throwable ignored) {}
    }

    /**
     * 丢掉上次会话残留在 IN 队列里的旧报文。
     * 这里用同步 GET_REPORT 读，不产生在途 URB，所以不需要 cancel（3.0.6 的闪退就是 cancel 引起的）。
     */
    private void drainInputs() {
        if (readerAlive) {
            try { Thread.sleep(60); } catch (InterruptedException ignored) {}
            int n = 0;
            byte[] p;
            while ((p = inQueue.poll()) != null && n < 16) {
                n++;
                Log.d(TAG, I18n.t("清掉残留报文 ") + n + ": " + hex(p, 4));
            }
            return;
        }
        if (!hid) return;
        for (int i = 0; i < 8; i++) {
            try {
                byte[] tmp = new byte[PACKET];
                int r = conn.controlTransfer(0xA1, 0x01, 0x0100, ifaceId, tmp, PACKET, 120);
                if (r <= 0) break;
                Log.d(TAG, I18n.t("清掉残留报文 ") + (i + 1) + ": " + String.format("%02X %02X", tmp[0] & 0xFF, tmp[1] & 0xFF));
            } catch (Throwable ignored) {
                break;
            }
        }
    }

    private byte[] readPacket(int timeoutMs) throws IOException {
        byte[] buf = new byte[PACKET];
        if (hid) {
            // 主路径：从常驻读取线程的队列取报文（中断 IN 端点，和 pyOCD/DAP.js 一致）
            if (readerAlive) {
                byte[] pkt = null;
                try {
                    pkt = inQueue.poll(Math.max(50, timeoutMs), TimeUnit.MILLISECONDS);
                } catch (InterruptedException ignored) {}
                if (pkt != null) {
                    stripReportId(pkt);
                    return pkt;
                }
                if (readerAlive) throw new IOException(I18n.t("读取 DAP 响应超时"));
            }
            // 兜底：GET_REPORT 控制传输
            try {
                int r = conn.controlTransfer(0xA1, 0x01 /* GET_REPORT */, 0x0100, ifaceId, buf, PACKET, timeoutMs);
                if (r > 1) {
                    stripReportId(buf);
                    return buf;
                }
            } catch (Throwable ignored) {}
        }
        UsbRequest req = new UsbRequest();
        try {
            if (!req.initialize(conn, epIn)) throw new IOException(I18n.t("UsbRequest 初始化失败"));
            if (!req.queue(ByteBuffer.wrap(buf))) throw new IOException(I18n.t("UsbRequest 排队失败"));
            UsbRequest done;
            try {
                done = conn.requestWait(timeoutMs);
            } catch (Exception te) {
                Log.w(TAG, "requestWait: " + te);
                done = null;
            }
            if (done == null) {
                try { req.cancel(); } catch (Exception ignored) {}
                // 让内核把在途 URB 收回来再释放请求，否则部分机型 libusbhost 会野指针崩溃
                try { Thread.sleep(15); } catch (InterruptedException ignored) {}
                throw new IOException(I18n.t("读取 DAP 响应超时"));
            }
            return buf;
        } finally {
            try { req.close(); } catch (Throwable ignored) {}
        }
    }

    /** 发送命令并读取响应（响应首字节应等于命令码）。 */
    public byte[] command(byte[] req, int timeoutMs) throws IOException {
        if (closed) throw new IOException(I18n.t("DAP 已关闭"));
        String lastErr = null;
        // 第 1 轮用自动写通道；若读超时，第 2 轮强制走 OUT 端点再写一次
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                writePacket(req, attempt == 0 ? 0 : 2);
            } catch (IOException we) {
                if (attempt == 0) throw we;
                writePacket(req, 1);
            }
            for (int i = 0; i < 4; i++) {
                byte[] resp = readPacket(timeoutMs);
                if ((resp[0] & 0xFF) == (req[0] & 0xFF)) return resp;
                // 兼容「首字节是 report ID(0)、第二字节才是命令码」的机型
                if ((resp[0] & 0xFF) == 0x00 && PACKET > 1 && (resp[1] & 0xFF) == (req[0] & 0xFF)) {
                    System.arraycopy(resp, 1, resp, 0, PACKET - 1);
                    return resp;
                }
                Log.w(TAG, String.format(I18n.t("DAP 响应命令码不匹配: 期望 %02X 收到 %02X %02X"),
                        req[0] & 0xFF, resp[0] & 0xFF, PACKET > 1 ? (resp[1] & 0xFF) : 0));
            }
            lastErr = I18n.t("DAP 响应异常（命令码不匹配）");
        }
        throw new IOException(lastErr == null ? I18n.t("DAP 响应异常") : lastErr);
    }

    // ====================== 协议命令 ======================

    private static byte[] infoReq(int id) {
        return new byte[]{CMD_INFO, (byte) id};
    }

    public String infoString(int id) throws IOException {
        byte[] resp = command(infoReq(id), 1000);
        // 响应格式：[0x00][len][data…]，数据从下标 2 开始（以前从 3 开始，字符串首字符丢了）
        int len = resp[1] & 0xFF;
        if (len <= 0 || len > PACKET - 2) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            int c = resp[2 + i] & 0xFF;
            if (c == 0) break;                      // 到 NUL 结束
            if (c >= 0x20 && c < 0x7F) sb.append((char) c);
        }
        return sb.toString().trim();
    }

    public int infoInt(int id) throws IOException {
        byte[] resp = command(infoReq(id), 1000);
        int len = resp[1] & 0xFF;
        if (len == 1) return resp[2] & 0xFF;
        if (len >= 2) return (resp[2] & 0xFF) | ((resp[3] & 0xFF) << 8);
        return -1;
    }

    /**
     * mode: 1 = SWD, 2 = JTAG。
     * CMSIS-DAP 规范里 DAP_Connect 的响应第 2 字节不是状态码（DAP_OK=0），而是「初始化后的端口」：
     * 0 = 失败，1 = SWD 已就绪，2 = JTAG 已就绪。
     * 所以请求 SWD 时返回 0x01 是成功（以前按 DAP_OK 判断，把成功的 0x01 当成失败了）。
     */
    public void connect(int mode) throws IOException {
        byte[] resp = command(new byte[]{CMD_CONNECT, (byte) mode}, 2000);
        int port = resp[1] & 0xFF;
        if (port == 0 || (mode != 0 && port != mode)) {
            throw new IOException(I18n.t("DAP_Connect 失败: 0x") + Integer.toHexString(port));
        }
    }

    public void disconnect() throws IOException {
        try {
            command(new byte[]{CMD_DISCONNECT}, 500);
        } catch (Exception ignored) {}
    }

    public void transferConfigure(int idleCycles, int waitRetry, int matchRetry) throws IOException {
        byte[] req = new byte[]{CMD_TRANSFER_CONFIGURE, (byte) idleCycles,
                (byte) (waitRetry & 0xFF), (byte) ((waitRetry >> 8) & 0xFF),
                (byte) (matchRetry & 0xFF), (byte) ((matchRetry >> 8) & 0xFF)};
        byte[] resp = command(req, 1000);
        if ((resp[1] & 0xFF) != DAP_OK) throw new IOException(I18n.t("DAP_TransferConfigure 失败"));
    }

    public void swjClock(long hz) throws IOException {
        byte[] req = new byte[]{CMD_SWJ_CLOCK, (byte) hz, (byte) (hz >> 8), (byte) (hz >> 16), (byte) (hz >> 24)};
        byte[] resp = command(req, 1000);
        if ((resp[1] & 0xFF) != DAP_OK) throw new IOException(I18n.t("DAP_SWJ_Clock 失败"));
    }

    /** 发送 bitCount 位序列（bitCount==0 表示 256 位），data 低位先出。 */
    public void swjSequence(int bitCount, byte[] data) throws IOException {
        int n = Math.min(data.length, 32);
        byte[] req = new byte[2 + n];
        req[0] = (byte) CMD_SWJ_SEQUENCE;
        req[1] = (byte) (bitCount & 0xFF);
        System.arraycopy(data, 0, req, 2, n);
        byte[] resp = command(req, 2000);
        if ((resp[1] & 0xFF) != DAP_OK) throw new IOException(I18n.t("DAP_SWJ_Sequence 失败"));
    }

    public void resetTarget() throws IOException {
        byte[] resp = command(new byte[]{CMD_RESET_TARGET}, 2000);
        if ((resp[1] & 0xFF) != DAP_OK) throw new IOException(I18n.t("DAP_ResetTarget 失败"));
    }

    /**
     * DAP_SWJ_Pins(0x10)：读/写 SWJ 引脚电平。
     * value / select 位图：bit0 SWCLK、bit1 SWDIO、bit4 nTRST、bit7 nRESET。
     * 返回执行后的引脚电平位图（bit7=1 表示 nRESET 为高）。
     */
    public int swjPins(int value, int select, int waitUs) throws IOException {
        byte[] req = new byte[]{CMD_SWJ_PINS, (byte) value, (byte) select,
                (byte) waitUs, (byte) (waitUs >> 8), (byte) (waitUs >> 16), (byte) (waitUs >> 24)};
        byte[] resp = command(req, 1500);
        return resp[1] & 0xFF;
    }

    /** 拉低（复位保持）或释放目标 NRST。注意该固件返回的是「本次操作之前」的引脚电平，不作判定依据。 */
    public void holdReset(boolean low) throws IOException {
        swjPins(low ? 0x00 : PIN_NRESET, PIN_NRESET, 0);
    }

    public UsbDeviceConnection getConnection() { return conn; }
}