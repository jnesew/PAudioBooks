package io.github.jnesew.paudiobooks.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jnesew.paudiobooks.R
import io.github.jnesew.paudiobooks.library.Book
import io.github.jnesew.paudiobooks.library.BookDetails
import io.github.jnesew.paudiobooks.library.Chapter
import io.github.jnesew.paudiobooks.AudiobookApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real composable without loading audio or modifying the library. */
class PlayerLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation

    private fun bounds(label: String): Rect {
        fun find(node: AccessibilityNodeInfo): Rect? {
            if (node.isVisibleToUser && (node.contentDescription?.toString() == label || node.text?.toString() == label)) {
                return Rect().also { node.getBoundsInScreen(it) }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try { find(child)?.let { return it } } finally { child.recycleIfPooled() }
            }
            return null
        }
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < deadline) {
            automation.rootInActiveWindow?.let { root ->
                try { find(root)?.let { return it } } finally { root.recycleIfPooled() }
            }
            Thread.sleep(80)
        }
        error("Missing visible control: $label")
    }

    @Test fun transportStaysInPlace() {
        val expanded = mutableStateOf(false)
        val args = InstrumentationRegistry.getArguments()
        val density = context.resources.displayMetrics.density
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val config = activity.resources.configuration
                args.getString("expectedWidth")?.let { assertEquals(it.toInt(), config.screenWidthDp) }
                args.getString("expectedFont")?.let { assertEquals(it.toFloat(), config.fontScale, 0.01f) }
                activity.setContent {
                    PaperTheme(dark = args.getString("dark") == "true") {
                        val long = expanded.value
                        val book = Book("layout", if (long) "A very long book title ".repeat(12) else "Glass Harbor",
                            importedAuthor = "Mira Vale")
                        val chapter = Chapter("one", "track", 0, 0, 120000000L,
                            if (long) "An unusually long chapter ".repeat(10) else "The Crossing", "test")
                        val details = BookDetails(book, emptyList(), listOf(chapter), null, emptyList())
                        val state = PlaybackSnapshot(trackId = "track", positionMs = 39000000L, undoAvailable = long)
                        PlayerScreen(details, PlaybackConnection(null, state), remember { BookmarkDrafts() },
                            false, {}, {}, {})
                    }
                }
            }
            val settings = runBlocking { (context.applicationContext as AudiobookApplication).settings.playback.first() }
            fun skip(id: Int, seconds: Int) = context.resources.getQuantityString(id, seconds, seconds)
            val labels = listOf(
                context.getString(R.string.previous_chapter),
                skip(R.plurals.back_by_seconds, settings.skipBackSeconds),
                context.getString(R.string.play),
                skip(R.plurals.forward_by_seconds, settings.skipForwardSeconds),
                context.getString(R.string.next_chapter),
            )
            val before = labels.map(::bounds)
            before.forEach { assertTrue(it.toString(), it.width() >= 48 * density - 1 && it.height() >= 48 * density - 1) }
            assertTrue(before[2].height() >= 64 * density - 1)
            before.forEachIndexed { index, rect ->
                before.drop(index + 1).forEach { assertFalse(Rect.intersects(rect, it)) }
            }
            if (args.getString("capture") == "true") {
                Thread.sleep(350)
                val image = requireNotNull(automation.takeScreenshot())
                try {
                    File(context.cacheDir, "player-layout.png").outputStream().use {
                        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { image.recycle() }
            }
            if (args.getString("checkTimes") == "true") {
                val seek = bounds(context.getString(R.string.seek_position))
                val times = listOf(bounds(mediaTime(39000000L)), bounds("−" + mediaTime(81000000L)))
                times.forEach {
                    assertTrue(it.toString(), it.height() >= 16 * density && it.bottom <= before[2].top)
                    assertTrue(it.top >= seek.bottom - 1)
                }
                assertFalse(Rect.intersects(times.first(), times.last()))
            }
            scenario.onActivity { expanded.value = true }
            bounds(context.getString(R.string.undo_seek))
            assertEquals(before, labels.map(::bounds))
        }
    }
}
