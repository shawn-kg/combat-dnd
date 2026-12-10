package app.combatdnd.encounter.domain

/** Something that happened. Stored in encounter_event and folded with `evolve`. */
sealed interface Event {
    data class AttackLogged(
        val id: AttackId,
        val round: Int,
        val attackerId: CombatantId,
        val targetId: CombatantId,
        val hit: Boolean,
        val damage: Int,
    ) : Event

    data class AttackEdited(val id: AttackId, val hit: Boolean, val damage: Int) : Event

    data class AttackDeleted(val id: AttackId) : Event

    data class TurnChanged(val currentId: CombatantId, val round: Int) : Event

    data class CombatantAdded(val combatant: Combatant) : Event

    data class CombatantRemoved(val id: CombatantId) : Event

    data class CombatantRevealed(val id: CombatantId) : Event

    data class DefeatedSet(val id: CombatantId, val defeated: Boolean) : Event

    data class CombatantEdited(
        val id: CombatantId,
        val name: String?,
        val portraitKey: String?,
        val initiative: Int?,
        val ac: Int?,
        val hp: Int?,
        val maxHp: Int?,
        val statsVisible: Boolean? = null, // added later; older events don't have it
    ) : Event

    data class Reordered(val order: List<CombatantId>) : Event

    data class InitiativeRolled(val id: CombatantId, val initiative: Int) : Event

    /** A status set to `level` (0 = off). `used`: an attack used up an "on next attack" status. */
    data class StatusSet(val id: CombatantId, val status: Status, val level: Int, val used: Boolean = false) : Event

    data class StatusRequested(
        val requestId: String,
        val id: CombatantId,
        val status: Status,
        val level: Int,
        val playerId: PlayerId,
        val expiresAt: Long,
    ) : Event

    /** The DM's answer (or the countdown running out: `timedOut`). If allowed, the change happens here. */
    data class StatusRequestAnswered(val requestId: String, val allowed: Boolean, val timedOut: Boolean = false) : Event

    data class InitiativesSet(val initiatives: Map<CombatantId, Int>) : Event
}
