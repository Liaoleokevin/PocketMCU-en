package com.pocketmcu.clock;

import static org.junit.Assert.*;

import org.junit.Test;

/** 4.0.6 切换晶振：预设参数合法 + 生成的时钟配置文件结构正确。 */
public class ClockPresetsTest {

    @Test public void pllPresetsSatisfyG4Constraints() {
        for (ClockPresets.Preset p : ClockPresets.all()) {
            if (!p.usesPll()) continue;
            double src = p.usesHse() ? 24.0 : 16.0;
            double pllIn = src / p.pllM;
            assertTrue(p.key + " PLL 输入 " + pllIn, pllIn >= 2.66 && pllIn <= 16.0);
            int vco = (int) Math.round(pllIn * p.pllN);
            assertTrue(p.key + " VCO " + vco, vco >= 96 && vco <= 344);
            assertEquals(p.key + " 主频", p.mhz, vco / p.pllR);
            assertTrue(p.key + " 主频 ≤170", p.mhz <= 170);
            assertEquals(p.key + " Q 输出 ≤128", true, vco / p.pllQ <= 128);
        }
    }

    @Test public void presetKeysAndFoldersAreUniqueAndValid() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        java.util.Set<String> folders = new java.util.HashSet<>();
        for (ClockPresets.Preset p : ClockPresets.all()) {
            assertTrue("重复 key " + p.key, keys.add(p.key));
            assertTrue("重复 folder " + p.folder, folders.add(p.folder));
            // 与 MainActivity.isValidFolderName 相同规则：字母/数字/下划线，字母或下划线开头，≤32
            assertTrue("非法文件夹名 " + p.folder, p.folder.matches("[A-Za-z_][A-Za-z0-9_]{0,31}"));
            assertSame(p, ClockPresets.find(p.key));
        }
        assertNull(ClockPresets.find("nope"));
    }

    @Test public void generatedConfigOverridesSystemClockAndHasNoSetupLoop() {
        for (ClockPresets.Preset p : ClockPresets.all()) {
            String code = ClockPresets.configCode(p);
            assertTrue(p.key + " 缺 SystemClock_Config", code.contains("extern \"C\" void SystemClock_Config(void)"));
            assertFalse(p.key + " 不应含 setup", code.contains("void setup("));
            assertFalse(p.key + " 不应含 loop", code.contains("void loop("));
            assertTrue(p.key + " 花括号不配对", bracesBalanced(code));
            if (p.usesPll()) {
                assertTrue(p.key + " 缺 PLLM", code.contains("RCC_PLLM_DIV" + p.pllM));
                assertTrue(p.key + " 缺 PLLN", code.contains("osc.PLL.PLLN = " + p.pllN + ";"));
                assertTrue(p.key + " 缺 PLLR", code.contains("RCC_PLLR_DIV" + p.pllR));
                assertTrue(p.key + " 缺 PLL 源", code.contains(p.usesHse() ? "RCC_PLLSOURCE_HSE" : "RCC_PLLSOURCE_HSI"));
            } else {
                assertTrue(p.key + " 应为直出时钟", code.contains("RCC_PLL_NONE"));
            }
            if (p.usesHse()) {
                // 外部晶振失败要能自动退回 HSI，不能卡死
                assertTrue(p.key + " 缺 HSE 回退", code.contains("RCC_PLLSOURCE_HSI") || code.contains("RCC_SYSCLKSOURCE_HSI"));
                assertTrue(p.key + " 缺 HSERDY 置位标记", code.contains("g_clockIsHse = true;"));
            }
        }
    }

    @Test public void generatedMainHasSetupAndLoop() {
        for (ClockPresets.Preset p : ClockPresets.all()) {
            String main = ClockPresets.mainCode(p);
            assertTrue(main.contains("void setup()"));
            assertTrue(main.contains("void loop()"));
            assertTrue(main.contains("clock_config.ino"));
        }
    }

    private static boolean bracesBalanced(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '{') n++;
            else if (s.charAt(i) == '}') { n--; if (n < 0) return false; }
        }
        return n == 0;
    }
}