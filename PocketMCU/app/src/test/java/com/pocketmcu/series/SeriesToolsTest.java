package com.pocketmcu.series;

import static org.junit.Assert.*;

import com.pocketmcu.flash.BoardTarget;
import org.junit.Test;

/** 4.0.0 系列分包路由：选哪个系列就调哪个系列工具。 */
public class SeriesToolsTest {

    @Test public void ct117eRoutesToCt117eToolOnly() {
        assertSame(SeriesTools.ct117e(), SeriesTools.forBoard(BoardTarget.CT117E));
        assertTrue(SeriesTools.ct117e().handles(BoardTarget.CT117E));
        assertFalse(SeriesTools.ct117e().handles(BoardTarget.STM32));
        assertFalse(SeriesTools.ct117e().handles(BoardTarget.ESP32));
        assertFalse(SeriesTools.ct117e().usesSerial());
    }

    @Test public void stm32GenericRoutesToStm32Tool() {
        assertSame(SeriesTools.stm32(), SeriesTools.forBoard(BoardTarget.STM32));
        assertTrue(SeriesTools.stm32().handles(BoardTarget.STM32));
        assertFalse(SeriesTools.stm32().handles(BoardTarget.CT117E));
        assertFalse(SeriesTools.stm32().usesSerial());
    }

    @Test public void esp32FamilyAllRoutesToEsp32Tool() {
        BoardTarget[] esps = {BoardTarget.ESP32, BoardTarget.ESP32S2, BoardTarget.ESP32S3,
                BoardTarget.ESP32C3, BoardTarget.ESP32C6};
        for (BoardTarget b : esps) {
            assertSame("board " + b.key, SeriesTools.esp32(), SeriesTools.forBoard(b));
            assertTrue(SeriesTools.esp32().handles(b));
            assertTrue(SeriesTools.esp32().usesSerial());
        }
        assertFalse(SeriesTools.esp32().handles(BoardTarget.STM32));
    }

    @Test public void everyBoardHasExactlyOneOwningTool() {
        for (BoardTarget b : BoardTarget.values()) {
            SeriesTool owner = SeriesTools.forBoard(b);
            int owners = 0;
            if (SeriesTools.esp32().handles(b)) owners++;
            if (SeriesTools.stm32().handles(b)) owners++;
            if (SeriesTools.ct117e().handles(b)) owners++;
            assertEquals("board " + b.key + " 应只归属一个系列工具", 1, owners);
            assertSame("board " + b.key, owner, SeriesTools.esp32().handles(b) ? SeriesTools.esp32()
                    : SeriesTools.ct117e().handles(b) ? SeriesTools.ct117e() : SeriesTools.stm32());
            assertNotNull(owner.title());
            assertNotNull(owner.compiler());
            assertNotNull(owner.id());
        }
    }
}
