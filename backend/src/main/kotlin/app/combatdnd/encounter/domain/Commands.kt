package app.combatdnd.encounter.domain

/** Something an actor is trying to do. `decide` turns it into events or a rejection. */
sealed interface Command {
    /** Log one attack. On a hit, the damage comes off the target's HP right away. */
    data class LogAttack(
        val attackerId: CombatantId,
        val targetId: CombatantId,
        val hit: Boolean,
        val damage: Int = 0,
    ) : Command

    /** Correct a logged attack. HP is adjusted by the difference. */
    data class EditAttack(val attackId: AttackId, val hit: Boolean, val damage: Int) : Command

    /** Remove a logged attack. Its damage is given back. */
    data class DeleteAttack(val attackId: AttackId) : Command

    data object NextTurn : Command

    data object PreviousTurn : Command

    /** DM only from here down. */
    data class AddCombatant(val combatant: Combatant) : Command

    /** Several at once ("Goblin × 3"), so one Undo removes them all. */
    data class AddCombatants(val combatants: List<Combatant>) : Command

    data class RemoveCombatant(val id: CombatantId) : Command

    data class RevealCombatant(val id: CombatantId) : Command

    data class SetDefeated(val id: CombatantId, val defeated: Boolean) : Command

    /** Any field the DM wants to change. Null means "leave as is". Changing initiative re-sorts the list. */
    data class EditCombatant(
        val id: CombatantId,
        val name: String? = null,
        val portraitKey: String? = null,
        val initiative: Int? = null,
        val ac: Int? = null,
        val hp: Int? = null,
        val maxHp: Int? = null,
        /** NPCs: show or hide AC and HP from players. */
        val statsVisible: Boolean? = null,
    ) : Command

    /**
     * Everyone's initiative at once (the initiative step), then the list is sorted by it, highest first.
     * Ties keep their current order, so the DM can break them afterwards with Reorder.
     */
    data class SetInitiatives(val initiatives: Map<CombatantId, Int>) : Command

    /**
     * One combatant's initiative roll, typed by their player (or the DM) before round 1. Unlike EditCombatant
     * it doesn't re-sort, so rows don't jump while the DM is typing; the DM sorts when everyone's in.
     */
    data class RollInitiative(val id: CombatantId, val initiative: Int) : Command

    /**
     * Put a status on, change its level, or take it off (level 0). The DM may do this for anyone; a player for
     * combatants they control, where a change that helps them becomes a request the DM answers instead.
     */
    data class SetStatus(val id: CombatantId, val status: Status, val level: Int = 1) : Command

    /** DM only: allow or deny a player's status request. `timedOut` when the server allows it after the countdown. */
    data class AnswerStatusRequest(val requestId: String, val allow: Boolean, val timedOut: Boolean = false) : Command

    /** Manual order, e.g. to break an initiative tie. Must list every combatant once. */
    data class Reorder(val order: List<CombatantId>) : Command
}
