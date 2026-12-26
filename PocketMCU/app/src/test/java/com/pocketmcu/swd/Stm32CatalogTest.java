package com.pocketmcu.swd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** STM32 通用目录表：芯片 ID → 名称/家族/编译目标/是否可烧录。 */
public class Stm32CatalogTest {

    @Test public void g431MapsToNucleoG431Fqbn() {
        Stm32Catalog.Profile p = Stm32Catalog.find(0x468);
        assertNotNull(p);
        assertEquals(Stm32Catalog.Family.G4, p.family);
        assertEquals(2048, p.pageSize);
        assertEquals("STMicroelectronics:stm32:Nucleo_64:pnum=NUCLEO_G431RB", p.fqbn);
        assertTrue(p.flashable);
    }

    @Test public void commonFamiliesHaveFqbnAndFlashSupport() {
        int[] ids = {0x444, 0x440, 0x448, 0x412, 0x410, 0x414, 0x422, 0x438, 0x439, 0x446,
                0x413, 0x419, 0x423, 0x431, 0x433, 0x441, 0x463, 0x457, 0x425, 0x417, 0x447,
                0x416, 0x429, 0x466, 0x460, 0x456, 0x468, 0x469, 0x479};
        for (int id : ids) {
            Stm32Catalog.Profile p = Stm32Catalog.find(id);
            assertNotNull("DEV_ID 0x" + Integer.toHexString(id), p);
            assertTrue(p.name + " 应可烧录", p.flashable);
            assertNotNull(p.name + " 应有编译 FQBN", p.fqbn);
            assertTrue(p.family != Stm32Catalog.Family.UNSUPPORTED);
            assertTrue(p.flashSizeReg != 0);
        }
    }

    @Test public void f4IsSectorBased() {
        Stm32Catalog.Profile p = Stm32Catalog.find(0x413);
        assertEquals(Stm32Catalog.Family.F4, p.family);
        assertEquals(0, p.pageSize);
        assertEquals(0x1FFF7A22, p.flashSizeReg);
    }

    @Test public void f7RecognisedButNotFlashable() {
        Stm32Catalog.Profile p = Stm32Catalog.find(0x449);
        assertNotNull(p);
        assertEquals(Stm32Catalog.Family.UNSUPPORTED, p.family);
        assertFalse(p.flashable);
        assertNull(p.fqbn);
        assertEquals(0x449, p.devId);
    }

    @Test public void unknownDevIdIsNull() {
        assertNull(Stm32Catalog.find(0x111));
        assertNull(Stm32Catalog.fqbnFor(0x111));
    }
}
