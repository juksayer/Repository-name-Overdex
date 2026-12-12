package com.example.overdex.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.platform.app.InstrumentationRegistry
import coil.size.Size
import com.example.overdex.battle.replay.ReplayCombatant
import com.example.overdex.ui.screens.observatory.ReplaySpriteSmoothing
import com.example.overdex.ui.screens.observatory.prepareReplaySpriteArt
import com.example.overdex.ui.screens.observatory.replaySpriteVisibleBounds
import com.example.overdex.ui.screens.observatory.spriteArtKey
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReplaySpriteSmoothingDeviceTest {
    @Test fun preparationLoadsBothViewsAndLaterAppearancesWithTheirVisibleBounds() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lead = ReplayCombatant("Turtonator", 776, 0L)
        val replacement = ReplayCombatant("Camerupt", 323, 42_000_000_000L)
        val prepared = prepareReplaySpriteArt(context, listOf(lead, replacement) to listOf(replacement))
        val assets = mapOf(
            lead.spriteArtKey(back = true) to "back/776.png",
            replacement.spriteArtKey(back = true) to "back/323.png",
            replacement.spriteArtKey(back = false) to "323.png",
        )
        assertEquals(assets.keys, prepared.keys)
        for ((key, filename) in assets) {
            val art = prepared.getValue(requireNotNull(key))
            val original = context.assets.open("sprites/pokemon/$filename").use { BitmapFactory.decodeStream(it) }
            val expected = ReplaySpriteSmoothing.transform(original, Size.ORIGINAL)
            assertTrue("Prepared art differs from $filename", expected.sameAs(art.image.asAndroidBitmap()))
            assertEquals(replaySpriteVisibleBounds(expected), art.bounds)
            if (expected !== original) expected.recycle()
            original.recycle()
        }
    }

    @Test fun realSpritesPreserveAnchorsAndProduceComparison() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = Bitmap.createBitmap(608, 608, Bitmap.Config.ARGB_8888)
        val draw = Canvas(result)
        draw.drawColor(Color.rgb(22, 55, 33))
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for ((row, filename) in listOf("back/323.png", "776.png").withIndex()) {
            val original = context.assets.open("sprites/pokemon/$filename").use { BitmapFactory.decodeStream(it) }
            val before = replaySpriteVisibleBounds(original)
            val smooth = ReplaySpriteSmoothing.transform(original, Size.ORIGINAL)
            val after = replaySpriteVisibleBounds(smooth)
            assertEquals(original.width * 3, smooth.width)
            assertEquals(original.height * 3, smooth.height)
            assertEquals(before.top, after.top, .004f)
            assertEquals(before.bottom, after.bottom, .004f)
            assertEquals(before.left, after.left, .004f)
            assertEquals(before.right, after.right, .004f)
            for ((section, bitmap) in listOf(original, smooth).withIndex()) {
                val x = 16f + section * 304f
                for (pose in 0..1) {
                    val y = 8f + row * 304f + pose * 152f
                    val node = if (row == 0) 155f else 125f
                    draw.save()
                    if (row == 1) draw.scale(-1f, 1f, x + node / 2, y + node / 2)
                    if (pose == 1) draw.rotate(18f, x + node / 2, y + node / 2)
                    paint.alpha = if (pose == 1) 165 else 255
                    draw.drawBitmap(bitmap, null, RectF(x, y, x + node, y + node), paint)
                    draw.restore()
                }
            }
            smooth.recycle()
            original.recycle()
        }
        File(context.cacheDir, "finch-replay-sprite-ab.png").outputStream().use {
            assertTrue(result.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        result.recycle()
    }
}
