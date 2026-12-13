package ru.zf.slushalka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.zf.slushalka.data.Settings
import ru.zf.slushalka.ui.swipeBand
import ru.zf.slushalka.ui.tapZone

/**
 * Листание тапом (08.12.2026, владелец: «поделим страницу напополам: справа - вперёд, слева - назад»).
 * Смахивание с завода не листает на телефоне - жест к другому приложению листал книгу.
 */
class TapZoneTest {

    private val w = 1000f
    private val h = 2000f

    @Test
    fun halvesRightForwardLeftBackTopBars() {
        assertEquals(1, tapZone(Settings.TAPS_HALVES, 520f, 1000f, w, h))
        assertEquals(-1, tapZone(Settings.TAPS_HALVES, 480f, 1000f, w, h))
        // Самый низ страницы - тоже листание, панели только у верха
        assertEquals(1, tapZone(Settings.TAPS_HALVES, 900f, 1990f, w, h))
        assertEquals(0, tapZone(Settings.TAPS_HALVES, 900f, 100f, w, h))
        assertEquals(0, tapZone(Settings.TAPS_HALVES, 100f, 100f, w, h))
    }

    @Test
    fun edgesKeepMiddleForBars() {
        assertEquals(-1, tapZone(Settings.TAPS_EDGES, 100f, 1000f, w, h))
        assertEquals(0, tapZone(Settings.TAPS_EDGES, 500f, 1000f, w, h))
        assertEquals(1, tapZone(Settings.TAPS_EDGES, 900f, 1000f, w, h))
        // 13.12.2026 вечером края шире: треть с лишним с каждой стороны
        assertEquals(-1, tapZone(Settings.TAPS_EDGES, 340f, 1000f, w, h))
        assertEquals(1, tapZone(Settings.TAPS_EDGES, 660f, 1000f, w, h))
        assertEquals(0, tapZone(Settings.TAPS_EDGES, 380f, 1000f, w, h))
        assertEquals(0, tapZone(Settings.TAPS_EDGES, 620f, 1000f, w, h))
        // Край листает во всю высоту - и у самого низа
        assertEquals(1, tapZone(Settings.TAPS_EDGES, 900f, 1990f, w, h))
    }

    /** Смахивание листает только из средней полосы: снизу - жест к приложениям, сверху - шторка. */
    @Test
    fun swipeOnlyFromMiddleBand() {
        assertTrue(swipeBand(1000f, h))
        assertTrue(swipeBand(420f, h))
        assertTrue(swipeBand(1580f, h))
        assertFalse(swipeBand(1900f, h))
        assertFalse(swipeBand(1650f, h))
        assertFalse(swipeBand(50f, h))
        assertFalse(swipeBand(350f, h))
    }

    /** С 13.12.2026 с завода «Края»: середина - панели, у «Половин» её не было. */
    @Test
    fun factoryEdgesAndNoSwipeOnPhone() {
        val phone = Settings.Prefs()
        assertEquals(Settings.TAPS_EDGES, phone.readerTaps)
        assertEquals(Settings.TAPS_EDGES, Settings.TAPS.first())
        assertFalse(phone.readerSwipeOn)
        // Электронная бумага листает смахиванием, как раньше, пока не выбрали иначе
        val eink = phone.copy(readerDevice = Settings.DEVICE_EINK_LOW)
        assertTrue(eink.readerSwipeOn)
        assertFalse(eink.copy(readerSwipe = false).readerSwipeOn)
        assertTrue(phone.copy(readerSwipe = true).readerSwipeOn)
    }
}
