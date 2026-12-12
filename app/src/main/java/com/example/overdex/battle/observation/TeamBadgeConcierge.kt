package com.example.overdex.battle.observation

import kotlinx.serialization.Serializable

@Serializable
internal enum class BadgeAlarmOutcome {
    PUBLISHED, NO_CROP, NOT_DECODED, NO_READABLE_COUNT, NO_CONFIRMATION, CONFIRMED_NOT_PUBLISHED,
}

/** Acquisition diagnostics only: none of these receipts can testify to a battle event. */
@Serializable
internal data class BadgeAlarmReceipt(
    val crop: String,
    val reason: String,
    val cueAt: Long,
    val wakeAt: Long,
    val firstCropAt: Long?,
    val firstReadableAt: Long?,
    val confirmedSourceAt: Long?,
    val confirmedAt: Long?,
    val publishedAtMillis: Long?,
    val publicationReceivedAtNanos: Long?,
    val visibleCount: Int?,
    val closedAt: Long,
    val closedBy: String,
    val outcome: BadgeAlarmOutcome,
    val cueCropArticleId: String? = null,
    val cueRecognizedAtNanos: Long? = null,
)

/** Mirrors existing gate decisions. All calls are serialized by TeamResourceSnapshotGate. */
internal class TeamBadgeConcierge(private val report: (BadgeAlarmReceipt) -> Unit) {
    private data class Alarm(
        val crop: String,
        val reason: String,
        val cueAt: Long,
        val wakeAt: Long,
        var until: Long,
        var firstCrop: Long? = null,
        var firstReadable: Long? = null,
        var anyRead: Boolean = false,
        var confirmedSourceAt: Long? = null,
        var confirmedAt: Long? = null,
        val cue: AcceptedChargeCaptureCue? = null,
    )
    private val active = mutableMapOf<String, Alarm>()
    private val publishing = linkedMapOf<Pair<String, Long>, Alarm>()

    fun open(crop: String, reason: String, cueAt: Long, wakeAt: Long, until: Long,
             cue: AcceptedChargeCaptureCue? = null) {
        active.remove(crop)?.let { finish(it, wakeAt, if (wakeAt >= it.until) "expired" else "superseded") }
        active[crop] = Alarm(crop, reason, cueAt, wakeAt, until, cue = cue)
    }

    fun extend(crop: String, until: Long) {
        active[crop]?.until = until
    }

    fun capture(crop: String, at: Long) {
        val alarm = active[crop] ?: return
        if (at in alarm.wakeAt until alarm.until) alarm.firstCrop = minOf(alarm.firstCrop ?: at, at)
    }

    fun read(crop: String, at: Long, readable: Boolean, confirmedSourceAt: Long?, now: Long) {
        val alarm = active[crop] ?: return
        if (at !in alarm.wakeAt until alarm.until) return
        // The reader can receive a persisted crop before the capture callback runs.
        alarm.firstCrop = minOf(alarm.firstCrop ?: at, at)
        alarm.anyRead = true
        if (readable) alarm.firstReadable = minOf(alarm.firstReadable ?: at, at)
        if (confirmedSourceAt == null || confirmedSourceAt !in alarm.wakeAt until alarm.until) return
        alarm.confirmedSourceAt = confirmedSourceAt
        alarm.confirmedAt = now
        active.remove(crop)
        publishing[crop to confirmedSourceAt] = alarm
        if (publishing.size > 24) {
            val oldest = publishing.keys.first()
            publishing.remove(oldest)?.let { finish(it, now, "publication_backlog") }
        }
    }

    fun published(crop: String, sourceAt: Long, now: Long, recordedAtMillis: Long, count: Int) {
        // An old confirmed result can publish while a newer request is gathering a pair.
        publishing.remove(crop to sourceAt)?.let { finish(it, now, "published", recordedAtMillis, count) }
    }

    fun sweep(crop: String, now: Long) {
        val alarm = active[crop] ?: return
        // Existing capture may allow a late decode to earn a bounded confirmation tail.
        val deadline = if (alarm.firstCrop == null) alarm.until else
            maxOf(alarm.until, alarm.wakeAt + 2 * TeamBadgeCaptureWindow.NANOS)
        if (now >= deadline) active.remove(crop)?.let { finish(it, now, "expired") }
    }

    fun close(now: Long, reason: String) {
        active.values.forEach { finish(it, now, reason) }
        publishing.values.forEach { finish(it, now, reason) }
        active.clear()
        publishing.clear()
    }

    private fun finish(alarm: Alarm, now: Long, closedBy: String, publishedAt: Long? = null, count: Int? = null) {
        val result = when {
            publishedAt != null -> BadgeAlarmOutcome.PUBLISHED
            alarm.confirmedAt != null -> BadgeAlarmOutcome.CONFIRMED_NOT_PUBLISHED
            alarm.firstCrop == null -> BadgeAlarmOutcome.NO_CROP
            !alarm.anyRead -> BadgeAlarmOutcome.NOT_DECODED
            alarm.firstReadable == null -> BadgeAlarmOutcome.NO_READABLE_COUNT
            else -> BadgeAlarmOutcome.NO_CONFIRMATION
        }
        report(BadgeAlarmReceipt(alarm.crop, alarm.reason, alarm.cueAt, alarm.wakeAt, alarm.firstCrop,
            alarm.firstReadable, alarm.confirmedSourceAt, alarm.confirmedAt, publishedAt, now.takeIf { publishedAt != null }, count, now, closedBy, result,
            alarm.cue?.cropArticleId, alarm.cue?.recognizedAtNanos))
    }
}

internal object TeamBadgeCaptureWindow {
    const val NANOS = 3_000_000_000L
}

/** A match-local copy for the archive worker. No I/O or Timeline work on capture threads. */
internal class BadgeAlarmJournal {
    @Serializable
    data class Snapshot(val total: Long, val recent: List<BadgeAlarmReceipt>, val retentionLimit: Int = LIMIT)

    private var total = 0L
    private val recent = ArrayDeque<BadgeAlarmReceipt>()

    @Synchronized fun record(receipt: BadgeAlarmReceipt) {
        total++
        if (recent.size == LIMIT) recent.removeFirst()
        recent.addLast(receipt)
    }

    @Synchronized fun snapshot() = Snapshot(total, recent.toList())
    private companion object { const val LIMIT = 128 }
}
