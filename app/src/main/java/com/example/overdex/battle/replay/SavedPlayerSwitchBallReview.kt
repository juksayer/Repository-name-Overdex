package com.example.overdex.battle.replay

import android.graphics.BitmapFactory
import com.example.overdex.battle.archive.openEntries
import com.example.overdex.battle.archive.ArchivedCropCaptured
import com.example.overdex.battle.archive.MatchArchive
import com.example.overdex.battle.archive.PlayerSwitchBallReservation
import com.example.overdex.battle.archive.PlayerSwitchBallReservation.PixelRead
import com.example.overdex.battle.observation.OpponentBattleResourceCounter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Reuse the native badge counter; never read a count from the reconstructed HUD. */
internal suspend fun reviewSavedPlayerSwitchBalls(
    archive: MatchArchive,
    open: () -> InputStream?,
): PlayerSwitchBallReservation.Review = withContext(Dispatchers.IO) {
    val checks = PlayerSwitchBallReservation.checks(archive.articles, archive.matchId)
    if (checks.isEmpty()) return@withContext PlayerSwitchBallReservation.Review(archive)
    val targets = checks.flatMap { it.crops }.map { it.payload as ArchivedCropCaptured }
        .groupBy { it.artifactPath }
    val reads = mutableMapOf<ArchivedCropCaptured, PixelRead>()
    if (targets.isNotEmpty() && archive.mediaIncluded) {
        try {
            val seen = hashSetOf<String>()
            open.openEntries(targets.keys)?.let(::ZipInputStream)?.use { zip ->
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    val candidates = targets[entry.name] ?: continue
                    val length = candidates.first().byteCount
                    if (!seen.add(entry.name) || length !in 1..1_048_576 ||
                        candidates.any { it.byteCount != length }) {
                        candidates.forEach { reads[it] = PixelRead.Failed }
                        continue
                    }
                    val bytes = ByteArray(length.toInt())
                    try {
                        DataInputStream(zip).readFully(bytes)
                    } catch (_: EOFException) {
                        continue
                    }
                    if (zip.read() != -1) continue
                    val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    val verified = candidates.filter {
                        sha == it.sha256 && it.mediaType == "image/png" && options.outMimeType == "image/png" &&
                            options.outWidth in 1..1024 && options.outHeight in 1..512 &&
                            options.outWidth == it.cropRight - it.cropLeft && options.outHeight == it.cropBottom - it.cropTop
                    }
                    if (verified.isEmpty()) continue
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                    try {
                        verified.forEach {
                            reads[it] = PixelRead.Decoded(
                                OpponentBattleResourceCounter.pokeBallCount(bitmap, it.overlayBounds))
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        } catch (_: IOException) {
            reads.clear()
        }
    }
    PlayerSwitchBallReservation.review(archive, checks) { reads[it] ?: PixelRead.Failed }
}
