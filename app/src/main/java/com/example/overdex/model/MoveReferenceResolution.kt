package com.example.overdex.model

enum class MoveCategory { FAST, CHARGED }

/** A lookup can identify a current definition without dating the record that prompted it. */
data class MoveReferenceProvenance(
    val consultedCatalogue: GameMasterIdentity,
    /** Known only if supplied independently by the caller. */
    val sourceCatalogue: GameMasterIdentity?,
    /** Null for a name lookup, even when it finds exactly one current move ID. */
    val suppliedMoveId: String?,
)

sealed interface MoveReferenceResolution {
    val provenance: MoveReferenceProvenance

    data class Resolved(
        val move: GameMasterMove,
        override val provenance: MoveReferenceProvenance,
    ) : MoveReferenceResolution

    /** Candidates have equal standing. Their order carries no preference. */
    data class Ambiguous(
        val candidates: List<GameMasterMove>,
        override val provenance: MoveReferenceProvenance,
    ) : MoveReferenceResolution

    data class Unresolved(
        val reason: Reason,
        override val provenance: MoveReferenceProvenance,
    ) : MoveReferenceResolution

    enum class Reason {
        MISSING_IDENTIFIER,
        UNKNOWN_MOVE_ID,
        UNKNOWN_DISPLAY_NAME,
        UNKNOWN_SPECIES_OR_FORM,
        UNKNOWN_MOVE_POOL,
        NO_MATCH_WITHIN_CONSTRAINTS,
    }
}
