package io.github.ankur17nith.fling

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HoldTileTest {
    private var held = 0
    private var taps = 0
    private val tile = HoldTile(
        Robolectric.buildActivity(Activity::class.java).setup().get().apply { setTheme(R.style.Theme_Fling) },
    ).apply {
        (context as Activity).setContentView(this)
        onHeld = { held++ }
        setOnClickListener { taps++ }
    }

    private fun touch(action: Int, x: Float = 50f) {
        val now = SystemClock.uptimeMillis()
        tile.onTouchEvent(MotionEvent.obtain(now, now, action, x, 50f, 0))
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Test fun sendsOnceAfterFourSeconds() {
        touch(MotionEvent.ACTION_DOWN)
        idle(3900)
        assertEquals(0, held)
        idle(200)
        assertEquals(1, held)
        idle(9000)
        touch(MotionEvent.ACTION_UP)
        assertEquals(1, held)
        assertEquals(0, taps)
    }

    @Test fun lettingGoEarlyDoesNothing() {
        touch(MotionEvent.ACTION_DOWN)
        idle(3000)
        touch(MotionEvent.ACTION_UP)
        idle(5000)
        assertEquals(0, held)
        assertEquals(0, taps)
    }

    @Test fun movingOrScrollingCancels() {
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_MOVE, 300f)
        idle(5000)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_CANCEL)
        idle(5000)
        assertEquals(0, held)
    }

    @Test fun shortTouchIsATap() {
        touch(MotionEvent.ACTION_DOWN)
        idle(80)
        touch(MotionEvent.ACTION_UP)
        assertEquals(1, taps)
    }
}
