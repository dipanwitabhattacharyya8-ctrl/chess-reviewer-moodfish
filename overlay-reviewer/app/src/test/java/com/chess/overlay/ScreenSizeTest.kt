package com.chess.overlay

import android.content.Context
import android.content.res.Resources
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Test

/** R13: the capture is as large as the whole screen, not the part the app has in split screen or a small window. */
class ScreenSizeTest {
    @Test fun theWholeScreenAlsoWhenTheAppHasOnlyPartOfIt() {
        Context.phone = Context.Phone().apply { res = Resources(1440, 3168, 560) }
        val service = OverlayService()
        val windows = WindowManager(1440, 3168).apply { current = android.graphics.Rect(0, 0, 1440, 1500) }
        OverlayService::class.java.getDeclaredField("windowManager").apply { isAccessible = true }.set(service, windows)
        val size = OverlayService::class.java.getDeclaredMethod("getScreenMetrics").apply { isAccessible = true }.invoke(service) as Triple<*, *, *>
        assertEquals(1440 to 3168, size.first to size.second)
    }
}
