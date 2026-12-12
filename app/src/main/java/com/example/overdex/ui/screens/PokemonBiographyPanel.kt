package com.example.overdex.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.overdex.data.LocalSpriteProvider
import com.example.overdex.ui.theme.TerminalBlack
import com.example.overdex.ui.theme.TerminalGreen
import com.example.overdex.ui.theme.TerminalPurple
import kotlinx.coroutines.launch

@Composable
internal fun BiographyRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .border(1.dp, if (selected) TerminalGreen else TerminalGreen.copy(alpha = 0.25f), shape)
            .background(TerminalGreen.copy(alpha = if (selected) 0.12f else 0.04f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { expanded?.let { stateDescription = if (it) "Expanded" else "Collapsed" } }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.weight(1f), color = if (expanded == null) TerminalGreen else TerminalPurple,
            fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(when (expanded) { true -> "−"; false -> "+"; null -> "›" }, color = TerminalGreen, fontSize = 18.sp)
    }
}

internal data class GalleryImage(val label: String, val uri: String, val isArtwork: Boolean = false)

internal fun LocalSpriteProvider.biographyGalleryImages(speciesId: Int): List<GalleryImage> = buildList {
    if (exists(speciesId)) add(GalleryImage("Front", getSpriteUrl(speciesId)))
    if (backSpriteExists(speciesId)) add(GalleryImage("Back", getBackSpriteUrl(speciesId)))
    if (exists(speciesId, isShiny = true)) add(GalleryImage("Shiny", getSpriteUrl(speciesId, isShiny = true)))
    getArtworkUrl(speciesId)?.let { add(GalleryImage("Artwork", it, isArtwork = true)) }
    val frontForms = getFormSpriteUrls(speciesId, back = false)
    val backForms = getFormSpriteUrls(speciesId, back = true)
    (frontForms.keys + backForms.keys).sorted().forEach { form ->
        val label = form.replace('-', ' ').replaceFirstChar(Char::titlecase)
        frontForms[form]?.let { add(GalleryImage("$label front", it)) }
        backForms[form]?.let { add(GalleryImage("$label back", it)) }
        getArtworkUrl(speciesId, form)?.let { add(GalleryImage("$label artwork", it, isArtwork = true)) }
    }
}

@Composable
internal fun PokemonImageGallery(speciesName: String, images: List<GalleryImage>, onClose: () -> Unit) {
    val pager = rememberPagerState { images.size }
    val scope = rememberCoroutineScope()
    fun step(direction: Int) {
        val page = pager.currentPage
        val target = Math.floorMod(page + direction, images.size)
        scope.launch {
            if (kotlin.math.abs(target - page) <= 1) pager.animateScrollToPage(target)
            else pager.scrollToPage(target)
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(TerminalBlack).safeDrawingPadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(speciesName, Modifier.weight(1f), color = TerminalGreen, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Close", color = TerminalGreen) }
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f)) { index ->
                val image = images[index]
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val description = if (image.isArtwork) image.label else "${image.label} sprite"
                    AsyncImage(model = image.uri, contentDescription = "$speciesName · $description",
                        modifier = Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit,
                        filterQuality = if (image.isArtwork) FilterQuality.Medium else FilterQuality.None)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (images.size > 1) TextButton(onClick = { step(-1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Previous", color = TerminalGreen)
                }
                Text("${images[pager.currentPage].label} · ${pager.currentPage + 1}/${images.size}", Modifier.weight(1f),
                    textAlign = TextAlign.Center, color = TerminalGreen, fontSize = 16.sp)
                if (images.size > 1) TextButton(onClick = { step(1) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Next", color = TerminalGreen)
                }
            }
        }
    }
}
