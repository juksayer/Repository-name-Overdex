package com.example.overdex.ui.screens.observatory

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import com.example.overdex.battle.replay.ReplayCombatant
import com.example.overdex.data.LocalSpriteProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ReplaySpriteArtKey(val speciesId: Int, val speciesName: String, val back: Boolean)

internal data class ReplaySpriteArt(val image: ImageBitmap, val bounds: ReplaySpriteVisibleBounds)

internal fun ReplayCombatant?.spriteArtKey(back: Boolean): ReplaySpriteArtKey? {
    val combatant = this ?: return null
    val id = combatant.speciesId ?: return null
    return ReplaySpriteArtKey(id, combatant.referenceName, back)
}

internal fun replaySpriteRequest(context: Context, url: String): ImageRequest =
    ImageRequest.Builder(context).data(url).allowHardware(false)
        .size(Size.ORIGINAL).transformations(ReplaySpriteSmoothing).build()

/** Hold a small current-match image set so first appearance and seek can draw immediately. */
internal suspend fun prepareReplaySpriteArt(
    context: Context,
    combatants: Pair<List<ReplayCombatant>, List<ReplayCombatant>>,
    alternatePlayerFronts: List<ReplayCombatant> = emptyList(),
): Map<ReplaySpriteArtKey, ReplaySpriteArt> = withContext(Dispatchers.Default) {
    val app = context.applicationContext
    val provider = LocalSpriteProvider(app.assets)
    val loader = app.imageLoader
    val (player, opponent) = combatants
    fun facingKeys(appearances: List<ReplayCombatant>, back: Boolean) =
        appearances.mapNotNull { it.spriteArtKey(back) }.distinct().take(6)
    val keys = (facingKeys(player, back = true) + facingKeys(opponent, back = false) +
        facingKeys(alternatePlayerFronts, back = false)).distinct()
    val loaded = mutableMapOf<String, ReplaySpriteArt?>()
    var remainingBytes = 8 * 1024 * 1024
    buildMap {
        for (key in keys) {
            val url = provider.getReplaySpriteUrl(key.speciesId, key.speciesName, key.back)
            if (url.isEmpty()) continue
            if (url !in loaded) {
                val result = loader.execute(replaySpriteRequest(app, url)) as? SuccessResult
                val bitmap = (result?.drawable as? BitmapDrawable)?.bitmap
                val art = bitmap?.takeIf { !it.isRecycled && it.allocationByteCount <= remainingBytes }?.let {
                    remainingBytes -= it.allocationByteCount
                    ReplaySpriteArt(it.asImageBitmap(), replaySpriteVisibleBounds(it))
                }
                loaded[url] = art
            }
            loaded[url]?.let { put(key, it) }
        }
    }
}
