package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DailyLockPortraitTest {
    @Test
    fun portraitUrlUsesBingPortraitCut() {
        assertEquals(
            "https://cn.bing.com/th?id=OHR.SantaStockings_ZH-CN9883648008_1080x1920.jpg",
            bingLockPortraitUrl("/th?id=OHR.SantaStockings_ZH-CN9883648008"),
        )
    }

    @Test
    fun portraitUrlRequiresRootRelativeBase() {
        assertThrows(IllegalArgumentException::class.java) {
            bingLockPortraitUrl("th?id=OHR.example")
        }
    }
}
