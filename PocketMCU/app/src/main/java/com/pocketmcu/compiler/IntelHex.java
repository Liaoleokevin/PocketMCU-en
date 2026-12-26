package com.pocketmcu.compiler;


import com.pocketmcu.i18n.I18n;
/** Intel HEX（I8HEX/I16HEX 子集）编码与解析。 */
public final class IntelHex {

    /** 把二进制镜像编码为 Intel HEX 文本（每行 16 字节数据）。 */
    public static String fromBinary(byte[] data, int baseAddress) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < data.length) {
            int n = Math.min(16, data.length - i);
            int addr = baseAddress + i;
            int upper = (addr >> 16) & 0xFFFF;
            if ((addr & 0xFFFF) == 0 && upper != 0) {
                writeRecord(sb, 0, 0x04, new int[]{(upper >> 8) & 0xFF, upper & 0xFF});
            }
            int sum = n + ((addr >> 8) & 0xFF) + (addr & 0xFF) + 0x00;
            StringBuilder rec = new StringBuilder();
            rec.append(':');
            rec.append(hex2(n)).append(hex2((addr >> 8) & 0xFF)).append(hex2(addr & 0xFF)).append("00");
            for (int j = 0; j < n; j++) {
                int b = data[i + j] & 0xFF;
                sum += b;
                rec.append(hex2(b));
            }
            rec.append(hex2((-(sum & 0xFF)) & 0xFF));
            sb.append(rec).append('\n');
            i += n;
        }
        sb.append(":00000001FF\n");
        return sb.toString();
    }

    private static void writeRecord(StringBuilder sb, int addr, int type, int[] bytes) {
        int sum = bytes.length + ((addr >> 8) & 0xFF) + (addr & 0xFF) + type;
        sb.append(':').append(hex2(bytes.length)).append(hex2((addr >> 8) & 0xFF)).append(hex2(addr & 0xFF)).append(hex2(type));
        for (int b : bytes) { sum += b; sb.append(hex2(b)); }
        sb.append(hex2((-(sum & 0xFF)) & 0xFF)).append('\n');
    }

    private static String hex2(int v) {
        String s = Integer.toHexString(v & 0xFF).toUpperCase();
        return s.length() == 1 ? "0" + s : s;
    }

    /** 解析后的连续镜像。 */
    public static final class Image {
        public int baseAddress;   // 最低地址
        public byte[] data;       // 从 baseAddress 开始的数据（空洞填 0xFF）
    }

    public static Image parse(String text) {
        int min = Integer.MAX_VALUE, max = -1;
        int upper = 0;
        // 第一遍：确定范围
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) != ':') continue;
            int[] rec = decode(line);
            int type = rec[3];
            if (type == 0x00) {
                int addr = upper + ((rec[1] << 8) | rec[2]);
                min = Math.min(min, addr);
                max = Math.max(max, addr + rec[0] - 1);
            } else if (type == 0x04) {
                upper = ((rec[4] << 8) | rec[5]) << 16;
            } else if (type == 0x02) {
                upper = ((rec[4] << 8) | rec[5]) << 4;
            }
        }
        if (max < 0) throw new CompileException(I18n.t("HEX 文件里没有数据记录"));
        int base = min & ~1; // 对齐到偶地址，方便按字写 Flash
        byte[] data = new byte[max - base + 1];
        java.util.Arrays.fill(data, (byte) 0xFF);
        upper = 0;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) != ':') continue;
            int[] rec = decode(line);
            int type = rec[3];
            if (type == 0x00) {
                int addr = upper + ((rec[1] << 8) | rec[2]);
                for (int i = 0; i < rec[0]; i++) data[addr - base + i] = (byte) rec[4 + i];
            } else if (type == 0x04) {
                upper = ((rec[4] << 8) | rec[5]) << 16;
            } else if (type == 0x02) {
                upper = ((rec[4] << 8) | rec[5]) << 4;
            } else if (type == 0x01) {
                break;
            }
        }
        Image img = new Image();
        img.baseAddress = base;
        img.data = data;
        return img;
    }

    /** 校验一条记录并返回：[长度, 地址高, 地址低, 类型, 数据...]。 */
    private static int[] decode(String line) {
        if (line.length() < 11 || (line.length() % 2) == 0) {
            // ':' + 2*(1+2+1+1) = 11 个字符最少
            throw new CompileException(I18n.t("Intel HEX 行格式错误: ") + line);
        }
        int len = Integer.parseInt(line.substring(1, 3), 16);
        int[] rec = new int[4 + len];
        int sum = len; // 校验和包含长度字节
        for (int i = 0; i < 4 + len; i++) {
            int v;
            try {
                v = Integer.parseInt(line.substring(1 + i * 2, 3 + i * 2), 16);
            } catch (Exception e) {
                throw new CompileException(I18n.t("Intel HEX 行包含非法字符: ") + line);
            }
            rec[i] = v;
            if (i > 0) sum += v;
        }
        int checksum = Integer.parseInt(line.substring(1 + (4 + len) * 2, 3 + (4 + len) * 2), 16);
        if (((sum + checksum) & 0xFF) != 0) throw new CompileException(I18n.t("Intel HEX 校验和错误: ") + line);
        return rec;
    }
}