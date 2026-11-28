package com.termux.view

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalGeometryTest {
    private fun emulator() = TerminalEmulator(object : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {}
        override fun titleChanged(oldTitle: String?, newTitle: String?) {}
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() {}
    }, 10, 3, 1, 1, 100, null)

    @Test fun firstCellPaintStartsAtTheTopWithoutAnExtraBlankStrip() {
        for (size in listOf(16, 28, 42)) {
            val renderer = TerminalRenderer(size, Typeface.MONOSPACE)
            val terminal = emulator()
            val bytes = "\u001b[?25l\u001b[41m ".toByteArray()
            terminal.append(bytes, bytes.size)
            val bitmap = Bitmap.createBitmap(480, 240, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.BLACK)
                renderer.render(terminal, Canvas(bitmap), 0, -1, -1, -1, -1)
                val red = terminal.mColors.mCurrentColors[1]
                assertEquals("First cell must paint y=0 at text size $size", red, bitmap.getPixel(0, 0))
                assertEquals(red, bitmap.getPixel(0, renderer.fontLineSpacing - 1))
                assertEquals(Color.BLACK, bitmap.getPixel(0, renderer.fontLineSpacing))
            } finally { bitmap.recycle() }
        }
    }

    @Test fun selectionHitTestingAndHandlesUseTheSameRowsAtEveryFontSize() {
        for (size in listOf(16, 28, 42)) {
            val view = TerminalView(RuntimeEnvironment.getApplication(), null)
            view.setTextSize(size)
            view.mEmulator = emulator()
            view.topRow = -3
            val rowHeight = view.getPointY(-2) - view.getPointY(-3)
            assertTrue(rowHeight > 0)
            assertEquals(-3, view.getCursorY(0f))
            for (row in -3..0) assertEquals(row, view.getCursorY(view.getPointY(row) + rowHeight / 2f))
            assertEquals(-4, view.getCursorY(-1f))
        }
    }
}
