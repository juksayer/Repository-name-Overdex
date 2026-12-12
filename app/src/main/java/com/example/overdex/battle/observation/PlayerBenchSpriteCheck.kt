package com.example.overdex.battle.observation

import com.example.overdex.battle.custody.PlayerBenchHpMeasured
import com.example.overdex.battle.custody.PlayerInactiveSpeciesSpriteFingerprintMeasured
import com.example.overdex.battle.reality.RealityArticle
import java.util.Locale

/** Visual cross-check only. No result from this cache can mutate Team Order. */
internal class PlayerBenchSpriteCheck {
    enum class Verdict { AGREES, CONFLICT, INSUFFICIENT }

    private data class SourceFrame(val at: Long, val cropId: String)
    private data class Reference(val at: Long, val fingerprint: ULong, val cropId: String)
    private data class Cards(val hashes: MutableMap<Int, ULong> = mutableMapOf(), var inconsistent: Boolean = false)
    private val references = mutableMapOf<String, MutableList<Reference>>()
    private val frames = linkedMapOf<SourceFrame, Cards>()

    @Synchronized fun observe(row: RealityArticle) {
        val at = row.monotonicTimeNanos ?: return
        when (val payload = row.payload) {
            is PlayerBenchHpMeasured -> {
                // The HP witness has already required two consistent native CP reads
                // and a unique owned roster member. Never cache a projected owner.
                val expectedSource = when (payload.screenSlot) {
                    0 -> BattleWitnessContracts.playerInactiveUpperHpBar.witnessId
                    1 -> BattleWitnessContracts.playerInactiveLowerHpBar.witnessId
                    else -> return
                }
                if (row.sourceId.id != expectedSource || payload.ownedPokemonId.isBlank() ||
                    (row.evidenceReferences?.distinct()?.size ?: 0) < 3) return
                val hash = usableFingerprint(payload.spriteFingerprint) ?: return
                val cropId = row.evidenceReferences?.firstOrNull() ?: return
                val known = references.getOrPut(key(payload.speciesName)) { mutableListOf() }
                if (known.any { it.fingerprint == hash && it.at <= at }) return
                known.removeAll { it.fingerprint == hash }
                known += Reference(at, hash, cropId)
                known.sortBy { it.at }
                if (known.size > 8) known.removeAt(0)
            }
            is PlayerInactiveSpeciesSpriteFingerprintMeasured -> {
                if (row.sourceId.id != PersistedPlayerBenchSpritePairWitness.SOURCE_ID || payload.slot !in 0..1) return
                val cropId = row.evidenceReferences?.singleOrNull() ?: return
                val hash = usableFingerprint(payload.fingerprint) ?: return
                val cards = frames.getOrPut(SourceFrame(at, cropId)) { Cards() }
                val before = cards.hashes.putIfAbsent(payload.slot, hash)
                if (before != null && before != hash) cards.inconsistent = true
                if (frames.size > 16) frames.keys.minByOrNull { it.at }?.let(frames::remove)
            }
        }
    }

    @Synchronized fun hasReferences(expected: List<String>, before: Long): Boolean =
        expected.size == 2 && expected.map(::key).distinct().size == 2 &&
            expected.all { name -> references[key(name)]?.any { it.at < before } == true }

    @Synchronized fun verdict(expected: List<String>, from: Long, now: Long): Verdict {
        if (expected.size != 2 || expected.map(::key).distinct().size != 2) return Verdict.INSUFFICIENT
        val first = references[key(expected[0])].orEmpty()
        val second = references[key(expected[1])].orEmpty()
        if (first.isEmpty() || second.isEmpty()) return Verdict.INSUFFICIENT
        // A later uncertain frame does not silently clear a real conflict
        // within the same appearance. Only later positive agreement can.
        for ((frame, cards) in frames.entries.sortedByDescending { it.key.at }) {
            if (frame.at !in from..now || cards.inconsistent) continue
            val top = cards.hashes[0] ?: continue
            val bottom = cards.hashes[1] ?: continue
            fun distance(value: ULong, group: List<Reference>): Int = group.asSequence()
                .filter { it.at < frame.at && it.cropId != frame.cropId }
                .minOfOrNull { (it.fingerprint xor value).countOneBits() } ?: 65
            val result = rank(distance(top, first), distance(top, second),
                distance(bottom, first), distance(bottom, second))
            if (result != Verdict.INSUFFICIENT) return result
        }
        return Verdict.INSUFFICIENT
    }

    @Synchronized fun clear() { frames.clear(); references.clear() }

    private fun key(name: String) = name.trim().lowercase(Locale.ROOT)

    companion object {
        // Conservative initial limits, not species recognition confidence scores.
        // One excellent card cannot compensate for a bad second card.
        internal fun rank(topA: Int, topB: Int, bottomA: Int, bottomB: Int): Verdict {
            if (listOf(topA, topB, bottomA, bottomB).any { it !in 0..64 }) return Verdict.INSUFFICIENT
            val expected = topA + bottomB
            val reverse = topB + bottomA
            return when {
                expected + 8 <= reverse && maxOf(topA, bottomB) <= 16 -> Verdict.AGREES
                reverse + 8 <= expected && maxOf(topB, bottomA) <= 16 -> Verdict.CONFLICT
                else -> Verdict.INSUFFICIENT
            }
        }

        private fun usableFingerprint(value: String?): ULong? = value?.takeIf { it.length == 16 }
            ?.toULongOrNull(16)?.takeIf { it.countOneBits() in 4..60 }
    }
}
