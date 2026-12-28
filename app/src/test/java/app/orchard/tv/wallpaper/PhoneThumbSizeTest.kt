package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneThumbSizeTest {

    @Test
    fun portraitScreensKeepTheLongSideVertical() {
        assertEquals(288 to 640, PhoneServer.phoneThumbSize(1080f / 2400f))
        assertEquals(360 to 640, PhoneServer.phoneThumbSize(900f / 1600f))
    }

    @Test
    fun landscapeScreensKeepTheLongSideHorizontal() {
        assertEquals(640 to 360, PhoneServer.phoneThumbSize(1600f / 900f))
        assertEquals(640 to 400, PhoneServer.phoneThumbSize(2560f / 1600f))
    }

    @Test
    fun extremeRatiosAreClamped() {
        assertEquals(192 to 640, PhoneServer.phoneThumbSize(0.1f))
        assertEquals(640 to 183, PhoneServer.phoneThumbSize(10f))
    }
}
