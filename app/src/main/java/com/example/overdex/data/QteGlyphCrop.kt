package com.example.overdex.data

import com.example.overdex.model.AnchorRegion

enum class QteGlyphCrop(val label: String, val storageKey: String, val defaultRegion: AnchorRegion) {
    LEFT("Left", "qte_glyph_left", AnchorRegion(0f, .19f, .36f, .65f)),
    MIDDLE("Middle", "qte_glyph_middle", AnchorRegion(.12f, .36f, .71f, .46f)),
    RIGHT("Right", "qte_glyph_right", AnchorRegion(.64f, .44f, .36f, .42f)),
    LOW_CENTER("Low center", "qte_glyph_low_center", AnchorRegion(.28f, .71f, .41f, .22f)),
}
