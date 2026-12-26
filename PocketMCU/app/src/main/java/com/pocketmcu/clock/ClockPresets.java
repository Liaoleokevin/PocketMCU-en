package com.pocketmcu.clock;


import com.pocketmcu.i18n.I18n;
import java.util.Arrays;
import java.util.List;

/**
 * 蓝桥杯 CT117E-M4（STM32G431RBT6，板载 24MHz 外部晶振）时钟配置预设 + 草图代码生成。
 *
 * App 里「切换晶振」选中某个预设后，会在 sketches/ 下自动生成一个文件夹草图：
 *   <folder>/<folder>.ino        —— 主文件（占位 setup/loop）
 *   <folder>/clock_config.ino    —— 时钟配置（extern "C" 重写 SystemClock_Config，不含 setup/loop）
 * 编译文件夹草图时两者会自动合并，用户直接往这个文件夹里新建 / 导入程序即可。
 *
 * STM32G4 PLL 约束：PLL 输入 = 源 / PLLM 须在 2.66~16MHz；VCO = 输入 × PLLN 须在 96~344MHz；
 * 主频 = VCO / PLLR ≤ 170MHz。
 */
public final class ClockPresets {

    public static final String SOURCE_HSI = "hsi";
    public static final String SOURCE_HSE = "hse";

    public static final class Preset {
        public final String key;        // 例如 hse_170
        public final int mhz;           // 目标主频
        public final String source;     // hsi = 内部 16MHz RC；hse = 外部 24MHz 晶振
        public final String folder;     // 自动生成的文件夹名（字母/数字/下划线，字母开头）
        public final int pllM;          // 0 = 不走 PLL（源直接作 SYSCLK）
        public final int pllN;
        public final int pllR;
        public final int pllQ;

        Preset(String key, int mhz, String source, String folder, int pllM, int pllN, int pllR, int pllQ) {
            this.key = key;
            this.mhz = mhz;
            this.source = source;
            this.folder = folder;
            this.pllM = pllM;
            this.pllN = pllN;
            this.pllR = pllR;
            this.pllQ = pllQ;
        }

        public boolean usesHse() { return SOURCE_HSE.equals(source); }

        public boolean usesPll() { return pllM > 0; }

        public String label() { return mhz + "MHz"; }

        public String sub() {
            if (usesHse()) return usesPll() ? I18n.t("外部晶振 HSE 24MHz → PLL") : I18n.t("外部晶振 HSE 24MHz 直接输出");
            return usesPll() ? I18n.t("内部晶振 HSI16 → PLL") : I18n.t("内部晶振 HSI16 直接输出");
        }

        /** 给用户看的短名，例如「170MHz 外部」。 */
        public String shortName() { return mhz + "MHz " + (usesHse() ? I18n.t("外部") : I18n.t("内部")); }
    }

    private static final List<Preset> ALL = Arrays.asList(
            new Preset("hsi_170", 170, SOURCE_HSI, "clk_hsi_170m", 4, 85, 2, 4),
            new Preset("hse_170", 170, SOURCE_HSE, "clk_hse_170m", 6, 85, 2, 4),
            new Preset("hsi_80",   80, SOURCE_HSI, "clk_hsi_80m",  4, 40, 2, 2),
            new Preset("hse_80",   80, SOURCE_HSE, "clk_hse_80m",  6, 40, 2, 2),
            new Preset("hse_48",   48, SOURCE_HSE, "clk_hse_48m",  6, 24, 2, 2),
            new Preset("hse_24",   24, SOURCE_HSE, "clk_hse_24m",  0,  0, 0, 0),
            new Preset("hsi_16",   16, SOURCE_HSI, "clk_hsi_16m",  0,  0, 0, 0)
    );

    private ClockPresets() {}

    public static List<Preset> all() { return ALL; }

    public static Preset find(String key) {
        if (key == null) return null;
        for (Preset p : ALL) if (p.key.equals(key)) return p;
        return null;
    }

    /** 判断主频对应的 Flash 等待周期（取保守值；多给等待周期不影响功能）。 */
    static int flashLatencyMacro(int mhz) {
        if (mhz >= 150) return 8;   // FLASH_LATENCY_8（与之前发你的 clock_hse_170m.ino 一致）
        if (mhz >= 60) return 4;
        if (mhz >= 30) return 2;
        return 0;
    }

    private static String divMacro(String prefix, int div) {
        return prefix + div;
    }

    /** 生成 clock_config.ino 的内容：extern "C" 重写 SystemClock_Config()。 */
    public static String configCode(Preset p) {
        StringBuilder b = new StringBuilder();
        b.append("// ============================================================\n");
        b.append(I18n.t("// PocketMCU「切换晶振」自动生成的时钟配置 —— ")).append(p.mhz).append("MHz · ")
                .append(p.usesHse() ? I18n.t("外部晶振 HSE 24MHz") : I18n.t("内部晶振 HSI16")).append("\n");
        b.append(I18n.t("// 原理：STM32duino 核心对 NUCLEO_G431RB 的 SystemClock_Config() 是 WEAK（弱定义）的，\n"));
        b.append(I18n.t("//       这里用 extern \"C\" 重写同名函数，链接时会顶替核心默认的 HSI16→PLL 170MHz。\n"));
        b.append(I18n.t("// 本文件没有 setup()/loop()：编译本文件夹里的草图时自动合并生效，不需要手动 include。\n"));
        b.append(I18n.t("// 注意：你自己的程序里不要再写 SystemClock_Config()，否则链接时会重复定义报错。\n"));
        b.append("// ============================================================\n");
        b.append(I18n.t("static bool g_clockIsHse = false;   // 1 = 当前确实跑在外部 24MHz 晶振上（0 = 内部 HSI 或 HSE 回退）\n\n"));
        b.append("extern \"C\" void SystemClock_Config(void) {\n");
        b.append("  RCC_OscInitTypeDef osc = {};\n");
        b.append("  RCC_ClkInitTypeDef clk = {};\n\n");
        b.append("  __HAL_RCC_PWR_CLK_ENABLE();\n");
        b.append("  HAL_PWREx_ControlVoltageScaling(")
                .append(p.mhz >= 150 ? "PWR_REGULATOR_VOLTAGE_SCALE1_BOOST" : "PWR_REGULATOR_VOLTAGE_SCALE1")
                .append(");\n\n");
        b.append("  clk.ClockType = RCC_CLOCKTYPE_HCLK | RCC_CLOCKTYPE_SYSCLK\n");
        b.append("                  | RCC_CLOCKTYPE_PCLK1 | RCC_CLOCKTYPE_PCLK2;\n");
        b.append("  clk.AHBCLKDivider = RCC_SYSCLK_DIV1;\n");
        b.append("  clk.APB1CLKDivider = RCC_HCLK_DIV1;\n");
        b.append("  clk.APB2CLKDivider = RCC_HCLK_DIV1;\n\n");

        if (p.usesPll()) {
            final int pllInMhz = (p.usesHse() ? 24 : 16) / p.pllM;
            final int vcoMhz = pllInMhz * p.pllN;
            final String latency = "FLASH_LATENCY_" + flashLatencyMacro(p.mhz);

            // 首选方案
            b.append("  // ").append(p.usesHse() ? I18n.t("外部 24MHz 晶振 (HSE)") : I18n.t("内部 16MHz (HSI16)"))
                    .append(I18n.t(" → PLL：")).append(pllInMhz).append("MHz × ").append(p.pllN)
                    .append(" = ").append(vcoMhz).append("MHz → /").append(p.pllR).append(" = ").append(p.mhz).append("MHz\n");
            appendPllOsc(b, p);
            b.append("  clk.SYSCLKSource = RCC_SYSCLKSOURCE_PLLCLK;\n");
            if (p.usesHse()) {
                b.append("  if (HAL_RCC_OscConfig(&osc) == HAL_OK && HAL_RCC_ClockConfig(&clk, ").append(latency).append(") == HAL_OK) {\n");
                b.append("    g_clockIsHse = true;\n");
                b.append("    return;\n");
                b.append("  }\n\n");
                // HSE 失败 → 回退到核心默认的 HSI16 → PLL 170MHz
                b.append(I18n.t("  // 外部晶振没起振 → 自动退回核心默认的 HSI16 → PLL 170MHz，板子照样能跑（g_clockIsHse 保持 0）\n"));
                b.append("  osc.OscillatorType = RCC_OSCILLATORTYPE_HSI | RCC_OSCILLATORTYPE_HSI48;\n");
                b.append("  osc.HSIState = RCC_HSI_ON;\n");
                b.append("  osc.HSICalibrationValue = RCC_HSICALIBRATION_DEFAULT;\n");
                b.append("  osc.HSI48State = RCC_HSI48_ON;\n");
                b.append("  osc.PLL.PLLState = RCC_PLL_ON;\n");
                b.append("  osc.PLL.PLLSource = RCC_PLLSOURCE_HSI;\n");
                b.append("  osc.PLL.PLLM = RCC_PLLM_DIV4;\n");
                b.append("  osc.PLL.PLLN = 85;\n");
                b.append("  osc.PLL.PLLP = RCC_PLLP_DIV2;\n");
                b.append("  osc.PLL.PLLQ = RCC_PLLQ_DIV4;\n");
                b.append("  osc.PLL.PLLR = RCC_PLLR_DIV2;\n");
                b.append("  clk.SYSCLKSource = RCC_SYSCLKSOURCE_PLLCLK;\n");
                b.append("  if (HAL_RCC_OscConfig(&osc) != HAL_OK) Error_Handler();\n");
                b.append("  if (HAL_RCC_ClockConfig(&clk, FLASH_LATENCY_8) != HAL_OK) Error_Handler();\n");
            } else {
                b.append("  if (HAL_RCC_OscConfig(&osc) != HAL_OK) Error_Handler();\n");
                b.append("  if (HAL_RCC_ClockConfig(&clk, ").append(latency).append(") != HAL_OK) Error_Handler();\n");
            }
        } else {
            // 不走 PLL：源直接作 SYSCLK
            b.append(I18n.t("  // 不走 PLL：")).append(p.usesHse() ? I18n.t("外部 24MHz 晶振 (HSE) 直接作主频") : I18n.t("内部 16MHz (HSI16) 直接作主频")).append("\n");
            appendDirectOsc(b, p.usesHse());
            b.append("  clk.SYSCLKSource = ").append(p.usesHse() ? "RCC_SYSCLKSOURCE_HSE" : "RCC_SYSCLKSOURCE_HSI").append(";\n");
            if (p.usesHse()) {
                b.append("  if (HAL_RCC_OscConfig(&osc) == HAL_OK && HAL_RCC_ClockConfig(&clk, FLASH_LATENCY_0) == HAL_OK) {\n");
                b.append("    g_clockIsHse = true;\n");
                b.append("    return;\n");
                b.append("  }\n\n");
                b.append(I18n.t("  // 外部晶振没起振 → 退回内部 HSI16 16MHz，板子照样能跑（g_clockIsHse 保持 0）\n"));
                b.append("  osc.OscillatorType = RCC_OSCILLATORTYPE_HSI | RCC_OSCILLATORTYPE_HSI48;\n");
                b.append("  osc.HSIState = RCC_HSI_ON;\n");
                b.append("  osc.HSICalibrationValue = RCC_HSICALIBRATION_DEFAULT;\n");
                b.append("  osc.HSI48State = RCC_HSI48_ON;\n");
                b.append("  osc.PLL.PLLState = RCC_PLL_NONE;\n");
                b.append("  clk.SYSCLKSource = RCC_SYSCLKSOURCE_HSI;\n");
                b.append("  if (HAL_RCC_OscConfig(&osc) != HAL_OK) Error_Handler();\n");
                b.append("  if (HAL_RCC_ClockConfig(&clk, FLASH_LATENCY_0) != HAL_OK) Error_Handler();\n");
            } else {
                b.append("  if (HAL_RCC_OscConfig(&osc) != HAL_OK) Error_Handler();\n");
                b.append("  if (HAL_RCC_ClockConfig(&clk, FLASH_LATENCY_0) != HAL_OK) Error_Handler();\n");
            }
        }
        b.append("}\n");
        return b.toString();
    }

    /** 在 b 末尾追加：源 + PLL 振荡器配置（PLLM/PLLN/PLLP/PLLQ/PLLR）。 */
    private static void appendPllOsc(StringBuilder b, Preset p) {
        boolean hse = p.usesHse();
        if (hse) {
            b.append("  osc.OscillatorType = RCC_OSCILLATORTYPE_HSE | RCC_OSCILLATORTYPE_HSI48;\n");
            b.append("  osc.HSEState = RCC_HSE_ON;\n");
            b.append("  osc.HSI48State = RCC_HSI48_ON;\n");
        } else {
            b.append("  osc.OscillatorType = RCC_OSCILLATORTYPE_HSI | RCC_OSCILLATORTYPE_HSI48;\n");
            b.append("  osc.HSIState = RCC_HSI_ON;\n");
            b.append("  osc.HSICalibrationValue = RCC_HSICALIBRATION_DEFAULT;\n");
            b.append("  osc.HSI48State = RCC_HSI48_ON;\n");
        }
        b.append("  osc.PLL.PLLState = RCC_PLL_ON;\n");
        b.append("  osc.PLL.PLLSource = ").append(hse ? "RCC_PLLSOURCE_HSE" : "RCC_PLLSOURCE_HSI").append(";\n");
        b.append("  osc.PLL.PLLM = ").append(divMacro("RCC_PLLM_DIV", p.pllM)).append(";\n");
        b.append("  osc.PLL.PLLN = ").append(p.pllN).append(";\n");
        b.append("  osc.PLL.PLLP = RCC_PLLP_DIV2;\n");
        b.append("  osc.PLL.PLLQ = ").append(divMacro("RCC_PLLQ_DIV", p.pllQ)).append(";\n");
        b.append("  osc.PLL.PLLR = ").append(divMacro("RCC_PLLR_DIV", p.pllR)).append(";\n");
    }

    /** 在 b 末尾追加：不走 PLL 的振荡器配置（源直接作 SYSCLK）。 */
    private static void appendDirectOsc(StringBuilder b, boolean hse) {
        if (hse) {
            b.append("  osc.OscillatorType = RCC_OSCILLATORTYPE_HSE | RCC_OSCILLATORTYPE_HSI48;\n");
            b.append("  osc.HSEState = RCC_HSE_ON;\n");
            b.append("  osc.HSI48State = RCC_HSI48_ON;\n");
        } else {
            b.append("  osc.OscillatorType = RCC_OSCILLATORTYPE_HSI | RCC_OSCILLATORTYPE_HSI48;\n");
            b.append("  osc.HSIState = RCC_HSI_ON;\n");
            b.append("  osc.HSICalibrationValue = RCC_HSICALIBRATION_DEFAULT;\n");
            b.append("  osc.HSI48State = RCC_HSI48_ON;\n");
        }
        b.append("  osc.PLL.PLLState = RCC_PLL_NONE;\n");
    }

    /** 生成文件夹主文件 <folder>.ino 的内容（占位 setup/loop）。 */
    public static String mainCode(Preset p) {
        return "// " + p.folder + I18n.t(" · 主文件（必须与文件夹同名，Arduino 的要求）\n")
                + I18n.t("// 本文件夹已放好时钟配置：clock_config.ino（") + p.shortName() + I18n.t("）\n")
                + I18n.t("// 编译这个文件夹时，里面的 .ino 会自动合并一起编译。\n")
                + I18n.t("// 写程序：点文件夹右侧的「＋」→ 新建文件 / 导入文件；或点抽屉底部「导入文件」。\n")
                + "void setup() {\n"
                + I18n.t("  // 在这里写初始化代码\n")
                + "}\n\n"
                + "void loop() {\n"
                + I18n.t("  // 在这里写主循环代码\n")
                + "}\n";
    }
}