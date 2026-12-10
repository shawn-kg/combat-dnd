package app.combatdnd.encounter.domain

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

@JvmInline
value class CombatantId(val value: String)

@JvmInline
value class PlayerId(val value: String)

@JvmInline
value class AttackId(val value: String)

/** PARTY: the players' characters. ENEMY: monsters. NPC: the DM's other people, neither party nor monster. */
enum class Side { PARTY, ENEMY, NPC }

/** Who is sending a command. */
sealed interface Actor {
    data object Dm : Actor
    data class Player(val id: PlayerId) : Actor
}

/**
 * Who controls a combatant: the player who claimed the character, or the DM.
 * Stored in events as {"kind":"dm"} or {"kind":"player","id":"..."}; the annotations are metadata only.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes(JsonSubTypes.Type(Controller.Dm::class, name = "dm"), JsonSubTypes.Type(Controller.Player::class, name = "player"))
sealed interface Controller {
    data object Dm : Controller
    data class Player(val id: PlayerId) : Controller
}

/**
 * Statuses a combatant can have: the 5e conditions plus a few the table tracks by hand.
 * `helps` marks the ones that are good for whoever has them: a player giving themselves one (or taking a
 * bad one off) needs the DM's OK. `dmOnly` ones depend on things only the DM knows (where everyone stands).
 * Stored by name in events, so never rename one (add a new one instead).
 */
enum class Status(
    val label: String,
    val helps: Boolean = false,
    val maxLevel: Int = 1,
    val dmOnly: Boolean = false,
    /** Bookkeeping that neither helps nor hurts (concentrating on a spell): players set it freely either way. */
    val neutral: Boolean = false,
) {
    ADVANTAGE_NEXT_ATTACK("Advantage on next attack", helps = true),
    DISADVANTAGE_NEXT_ATTACK("Disadvantage on next attack"),
    ADVANTAGE_SAVES("Advantage on saving throws", helps = true),
    DISADVANTAGE_SAVES("Disadvantage on saving throws"),
    BLINDED("Blinded"),
    CHARMED("Charmed"),
    CONCENTRATING("Concentrating", neutral = true),
    DEAFENED("Deafened"),
    EXHAUSTION("Exhaustion", maxLevel = 6),
    FLANKED("Flanked", dmOnly = true),
    FRIGHTENED("Frightened"),
    GRAPPLED("Grappled"),
    HASTED("Hasted", helps = true),
    INCAPACITATED("Incapacitated"),
    INVISIBLE("Invisible", helps = true),
    PARALYZED("Paralyzed"),
    PETRIFIED("Petrified"),
    POISONED("Poisoned"),
    PRONE("Prone"),
    RESTRAINED("Restrained"),
    STUNNED("Stunned"),
    UNCONSCIOUS("Unconscious"),
    ;

    /** Used up by the combatant's next attack. */
    val nextAttackOnly get() = this == ADVANTAGE_NEXT_ATTACK || this == DISADVANTAGE_NEXT_ATTACK

    /** Going from `from` to `to` (0 = off; exhaustion counts levels) is good for the one who has it. */
    fun helpsToGo(from: Int, to: Int) = when {
        neutral -> false
        helps -> to > from
        else -> to < from
    }
}

/**
 * A player asking for a change that helps them (see Status.helps). The DM allows or denies it; if the DM
 * doesn't answer by `expiresAt` (epoch millis), it's allowed. `level` 0 means taking the status off.
 */
data class StatusRequest(
    val id: String,
    val combatantId: CombatantId,
    val status: Status,
    val level: Int,
    val playerId: PlayerId,
    val expiresAt: Long,
    val answered: Boolean = false,
)

data class Combatant(
    val id: CombatantId,
    val name: String,
    val side: Side,
    val controller: Controller,
    val initiative: Int,
    val ac: Int,
    val hp: Int,
    val maxHp: Int,
    /** Object-storage key of the portrait; null shows initials. */
    val portraitKey: String? = null,
    val hidden: Boolean = false,
    val defeated: Boolean = false,
    /** NPCs only: whether players see its AC and HP (party members' are always shown, enemies' never). */
    val statsVisible: Boolean = false,
    /**
     * NPCs only: whether the player who plays it sees its AC and HP, separately from everyone else.
     * Defaults to false so events saved before this existed still load and reveal nothing.
     */
    val playerSeesStats: Boolean = false,
    /** Status -> level (1, or 1 to 6 for exhaustion). Absent means off. Defaults to none for older events. */
    val statuses: Map<Status, Int> = emptyMap(),
)

/** One logged attack. `applied` is the HP actually removed (damage is capped at the target's HP). */
data class AttackEntry(
    val id: AttackId,
    val round: Int,
    val attackerId: CombatantId,
    val targetId: CombatantId,
    val hit: Boolean,
    val damage: Int,
    val applied: Int,
    val deleted: Boolean = false,
)

data class EncounterState(
    val round: Int,
    /** Combatant ids in initiative order. */
    val order: List<CombatantId>,
    val currentId: CombatantId?,
    val combatants: Map<CombatantId, Combatant>,
    val attacks: List<AttackEntry> = emptyList(),
    /** Every status request this fight, answered or not, in order. */
    val statusRequests: List<StatusRequest> = emptyList(),
    val version: Long = 0,
) {
    fun statusRequest(id: String): StatusRequest? = statusRequests.find { it.id == id }

    /** Next request id. Deterministic, like attack ids. */
    fun nextStatusRequestId(): String = "s${statusRequests.size + 1}"

    fun combatant(id: CombatantId): Combatant =
        combatants[id] ?: throw IllegalStateException("Unknown combatant ${id.value}")

    fun attack(id: AttackId): AttackEntry? = attacks.find { it.id == id }

    fun update(id: CombatantId, change: (Combatant) -> Combatant): EncounterState =
        copy(combatants = combatants + (id to change(combatant(id))))

    fun updateAttack(id: AttackId, change: (AttackEntry) -> AttackEntry): EncounterState =
        copy(attacks = attacks.map { if (it.id == id) change(it) else it })

    /** Next attack id. Deterministic, so replaying the same events gives the same ids. */
    fun nextAttackId(): AttackId = AttackId("a${attacks.size + 1}")

    /**
     * A combatant's last turn: its attacks in the latest round in which it logged any.
     * Derived from the log, so editing, deleting or undoing an attack updates it.
     */
    fun lastTurn(id: CombatantId): List<AttackEntry> {
        val own = attacks.filter { it.attackerId == id && !it.deleted }
        val latest = own.maxOfOrNull { it.round } ?: return emptyList()
        return own.filter { it.round == latest }
    }
}

fun Actor.controls(c: Combatant): Boolean = when (this) {
    Actor.Dm -> true
    is Actor.Player -> c.controller == Controller.Player(id)
}

/** Initiative order, highest first; ties keep their current relative order. */
fun sortByInitiative(state: EncounterState): List<CombatantId> =
    state.order.sortedByDescending { state.combatant(it).initiative }
