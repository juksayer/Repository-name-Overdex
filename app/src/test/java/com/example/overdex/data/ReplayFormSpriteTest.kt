package com.example.overdex.data

import com.example.overdex.battle.observation.ObservedOpponentSpecies
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayFormSpriteTest {
    @Test fun hudCanChangeTheFrontSpriteWhileTheBadgeNameAndDexNumberStayTheSame() {
        fun front(card: ObservedOpponentSpecies) =
            replayFormSpriteUrl(requireNotNull(card.speciesId), card.referenceName, back = false)
        val badge = ObservedOpponentSpecies("Ninetales", 38)
        val resolved = badge.copy(resolvedFormName = "Ninetales (Alolan)")
        assertNull(front(badge))
        assertEquals("Ninetales", resolved.speciesName)
        assertEquals("file:///android_asset/sprites/pokemon/forms/38-alolan.png", front(resolved))
        assertEquals(front(resolved), front(resolved.copy(isFainted = true)))
        assertNull(front(resolved.copy(resolvedFormName = null)))
    }

    @Test fun bothViewsUseTheBundledRegionalArtOnlyForAnEstablishedForm() {
        for ((dex, name) in listOf(38 to "Ninetales", 26 to "Raichu")) {
            for (back in listOf(false, true)) {
                val view = if (back) "back/" else ""
                val path = "sprites/pokemon/forms/${view}$dex-alolan.png"
                assertEquals("file:///android_asset/$path", replayFormSpriteUrl(dex, "$name (Alolan)", back))
                assertNotNull(ImageIO.read(File("src/main/assets", path)))
                assertNull(replayFormSpriteUrl(dex, name, back))
                assertNull(replayFormSpriteUrl(dex, "$name (Shadow)", back))
            }
        }
        assertNull(replayFormSpriteUrl(37, "Vulpix (Alolan)", false))
    }
}
