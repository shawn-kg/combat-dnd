package app.combatdnd.encounter.api

import app.combatdnd.encounter.app.EncounterStatus
import app.combatdnd.encounter.app.Header
import app.combatdnd.encounter.domain.AttackId
import app.combatdnd.encounter.domain.AttackView
import app.combatdnd.encounter.domain.Combatant
import app.combatdnd.encounter.domain.CombatantId
import app.combatdnd.encounter.domain.CombatantView
import app.combatdnd.encounter.domain.Command
import app.combatdnd.encounter.domain.Controller
import app.combatdnd.encounter.domain.EncounterView
import app.combatdnd.encounter.domain.LastTurnView
import app.combatdnd.encounter.domain.PlayerId
import app.combatdnd.encounter.domain.Side
import app.combatdnd.encounter.domain.Status
import app.combatdnd.encounter.domain.StatusRequestView
import app.combatdnd.encounter.domain.StatusView
import app.combatdnd.encounter.domain.Totals
import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

// ---------- what the client receives (mirrors frontend/src/api/types.ts) ----------

data class EncounterViewDto(
    val campaignId: String,
    val name: String,
    /** PREPARING, ROLLING_INITIATIVE, ACTIVE or ENDED. */
    val status: EncounterStatus,
    val viewerIsDm: Boolean,
    val round: Int,
    val currentId: String?,
    val version: Long,
    val combatants: List<CombatantViewDto>,
    val attacks: List<AttackViewDto>,
    /** Waiting status requests: all of them for the DM, a player's own for them. */
    val statusRequests: List<StatusRequestDto> = emptyList(),
)

data class StatusRequestDto(
    val id: String,
    val combatantId: String,
    val combatantName: String,
    val status: Status,
    val label: String,
    val level: Int,
    val expiresAt: Long,
)

data class CombatantViewDto(
    val id: String,
    val name: String,
    val side: Side,
    val portraitKey: String?,
    val initiative: Int,
    val isCurrent: Boolean,
    val controlledByViewer: Boolean,
    val runByPlayer: Boolean,
    val ac: Int?,
    val hp: Int?,
    val maxHp: Int?,
    val hidden: Boolean,
    val defeated: Boolean,
    /** NPCs: whether players see AC and HP. */
    val statsVisible: Boolean,
    val lastTurn: LastTurnDto?,
    val totals: Totals,
    val statuses: List<StatusView>,
)

data class LastTurnDto(val round: Int, val hits: Int, val misses: Int, val damage: Int, val attacks: List<AttackViewDto>)

data class AttackViewDto(
    val id: String,
    val round: Int,
    val attackerId: String,
    val targetId: String,
    val targetName: String?,
    val hit: Boolean,
    val damage: Int,
)

fun EncounterView.toDto(h: Header) =
    EncounterViewDto(
        h.campaignId.toString(), h.name, h.status, viewerIsDm, round, currentId?.value, version,
        combatants.map { it.toDto() }, attacks.map { it.toDto() }, statusRequests.map { it.toDto() },
    )

private fun StatusRequestView.toDto() = StatusRequestDto(id, combatantId.value, combatantName, status, label, level, expiresAt)

private fun CombatantView.toDto() = CombatantViewDto(
    id.value, name, side, portraitKey, initiative, isCurrent, controlledByViewer, runByPlayer, ac, hp, maxHp, hidden, defeated, statsVisible, lastTurn?.toDto(), totals, statuses,
)

private fun LastTurnView.toDto() = LastTurnDto(round, hits, misses, damage, attacks.map { it.toDto() })

private fun AttackView.toDto() = AttackViewDto(id.value, round, attackerId.value, targetId.value, targetName, hit, damage)

// ---------- what the client sends: {"type": "LogAttack", ..., "expectedVersion": 12} ----------

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes(
    JsonSubTypes.Type(CommandRequest.LogAttack::class, name = "LogAttack"),
    JsonSubTypes.Type(CommandRequest.EditAttack::class, name = "EditAttack"),
    JsonSubTypes.Type(CommandRequest.DeleteAttack::class, name = "DeleteAttack"),
    JsonSubTypes.Type(CommandRequest.NextTurn::class, name = "NextTurn"),
    JsonSubTypes.Type(CommandRequest.PreviousTurn::class, name = "PreviousTurn"),
    JsonSubTypes.Type(CommandRequest.AddCombatant::class, name = "AddCombatant"),
    JsonSubTypes.Type(CommandRequest.AddCombatants::class, name = "AddCombatants"),
    JsonSubTypes.Type(CommandRequest.RemoveCombatant::class, name = "RemoveCombatant"),
    JsonSubTypes.Type(CommandRequest.RevealCombatant::class, name = "RevealCombatant"),
    JsonSubTypes.Type(CommandRequest.SetDefeated::class, name = "SetDefeated"),
    JsonSubTypes.Type(CommandRequest.EditCombatant::class, name = "EditCombatant"),
    JsonSubTypes.Type(CommandRequest.Reorder::class, name = "Reorder"),
    JsonSubTypes.Type(CommandRequest.SetInitiatives::class, name = "SetInitiatives"),
    JsonSubTypes.Type(CommandRequest.RollInitiative::class, name = "RollInitiative"),
    JsonSubTypes.Type(CommandRequest.SetStatus::class, name = "SetStatus"),
    JsonSubTypes.Type(CommandRequest.AnswerStatusRequest::class, name = "AnswerStatusRequest"),
)
sealed interface CommandRequest {
    val expectedVersion: Long?
    fun toCommand(): Command

    data class LogAttack(
        val attackerId: String,
        val targetId: String,
        val hit: Boolean,
        val damage: Int = 0,
        override val expectedVersion: Long? = null,
    ) : CommandRequest {
        override fun toCommand() = Command.LogAttack(CombatantId(attackerId), CombatantId(targetId), hit, damage)
    }

    data class EditAttack(val attackId: String, val hit: Boolean, val damage: Int = 0, override val expectedVersion: Long? = null) :
        CommandRequest {
        override fun toCommand() = Command.EditAttack(AttackId(attackId), hit, damage)
    }

    data class DeleteAttack(val attackId: String, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.DeleteAttack(AttackId(attackId))
    }

    data class NextTurn(override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.NextTurn
    }

    data class PreviousTurn(override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.PreviousTurn
    }

    data class AddCombatant(
        val id: String,
        val name: String,
        val side: Side,
        /** The player who controls it; null for enemies and DM-run allies. */
        val playerId: String? = null,
        val initiative: Int,
        val ac: Int,
        val hp: Int,
        val maxHp: Int,
        val portraitKey: String? = null,
        val hidden: Boolean = false,
        val statsVisible: Boolean = false,
        override val expectedVersion: Long? = null,
    ) : CommandRequest {
        override fun toCommand() =
            Command.AddCombatant(NewCombatant(id, name, side, playerId, initiative, ac, hp, maxHp, portraitKey, hidden, statsVisible).toCombatant())
    }

    /** Several at once, as one command, so one Undo removes them all. */
    data class AddCombatants(val combatants: List<NewCombatant>, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.AddCombatants(combatants.map { it.toCombatant() })
    }

    data class RemoveCombatant(val id: String, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.RemoveCombatant(CombatantId(id))
    }

    data class RevealCombatant(val id: String, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.RevealCombatant(CombatantId(id))
    }

    data class SetDefeated(val id: String, val defeated: Boolean, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.SetDefeated(CombatantId(id), defeated)
    }

    data class EditCombatant(
        val id: String,
        val name: String? = null,
        val portraitKey: String? = null,
        val initiative: Int? = null,
        val ac: Int? = null,
        val hp: Int? = null,
        val maxHp: Int? = null,
        val statsVisible: Boolean? = null,
        override val expectedVersion: Long? = null,
    ) : CommandRequest {
        override fun toCommand() = Command.EditCombatant(CombatantId(id), name, portraitKey, initiative, ac, hp, maxHp, statsVisible)
    }

    data class Reorder(val order: List<String>, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.Reorder(order.map(::CombatantId))
    }

    /** A player's own roll before round 1: {"type":"RollInitiative","id":"<combatant id>","initiative":17} */
    data class RollInitiative(val id: String, val initiative: Int, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.RollInitiative(CombatantId(id), initiative)
    }

    /** {"type":"SetStatus","id":"<combatant id>","status":"PRONE","level":1}; level 0 takes it off. */
    data class SetStatus(val id: String, val status: Status, val level: Int = 1, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.SetStatus(CombatantId(id), status, level)
    }

    /** DM only: {"type":"AnswerStatusRequest","requestId":"s1","allow":true}. The countdown's own answer comes from the server. */
    data class AnswerStatusRequest(val requestId: String, val allow: Boolean, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.AnswerStatusRequest(requestId, allow)
    }

    /** {"type":"SetInitiatives","initiatives":{"<combatant id>": 17, ...}} */
    data class SetInitiatives(val initiatives: Map<String, Int>, override val expectedVersion: Long? = null) : CommandRequest {
        override fun toCommand() = Command.SetInitiatives(initiatives.mapKeys { CombatantId(it.key) })
    }
}

/** One combatant to add. A plain shape (no "type"), so it can sit inside AddCombatants' list. */
data class NewCombatant(
    val id: String,
    val name: String,
    val side: Side,
    /** The player who controls it; null for enemies and DM-run allies. */
    val playerId: String? = null,
    val initiative: Int,
    val ac: Int,
    val hp: Int,
    val maxHp: Int,
    val portraitKey: String? = null,
    val hidden: Boolean = false,
    val statsVisible: Boolean = false,
) {
    fun toCombatant() = Combatant(
        id = CombatantId(id),
        name = name,
        side = side,
        controller = playerId?.let { Controller.Player(PlayerId(it)) } ?: Controller.Dm,
        initiative = initiative,
        ac = ac,
        hp = hp,
        maxHp = maxHp,
        portraitKey = portraitKey,
        hidden = hidden,
        statsVisible = statsVisible,
    )
}

data class VersionResponse(val version: Long)

data class ErrorResponse(val message: String)
