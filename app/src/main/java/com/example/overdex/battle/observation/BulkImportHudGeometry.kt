package com.example.overdex.battle.observation

/** Bulk import coordinates are physical display pixels, not dp or OCR bitmap pixels. */
internal object BulkImportHudGeometry {
    const val DEFAULT_TOP_PX = 350
    private const val MAX_PANEL_HEIGHT_PX = 600

    fun contentHeightLimit(screenHeight: Int): Int =
        minOf(MAX_PANEL_HEIGHT_PX, screenHeight).coerceAtLeast(1)

    fun windowLeft(requestedLeft: Int, width: Int, screenWidth: Int): Int =
        requestedLeft.coerceIn(0, (screenWidth - width).coerceAtLeast(0))

    fun windowTop(requestedTop: Int, height: Int, screenHeight: Int, screenOffsetY: Int): Int {
        val minTop = (-screenOffsetY).coerceAtLeast(0)
        val maxTop = screenHeight - height - screenOffsetY
        return requestedTop.coerceIn(minTop, maxTop.coerceAtLeast(minTop))
    }
}
