package app.combatdnd.campaign

import app.combatdnd.auth.PlayerStatus
import app.combatdnd.encounter.app.EncounterSummary
import java.util.UUID

// ---------- requests ----------

data class CreateCampaignRequest(val name: String)

/** Either a new player's name, or the id of a player rejoining from a new browser. */
data class JoinRequest(val name: String? = null, val returningPlayerId: UUID? = null)

data class CharacterRequest(
    val name: String,
    val ac: Int,
    val maxHp: Int,
    /** Defaults to max HP for a new character. */
    val hp: Int? = null,
    val portraitKey: String? = null,
)

data class HpRequest(val hp: Int)

/** Any of HP, AC and max HP; null leaves it as is. Lowering max HP below HP brings HP down with it. */
data class StatsRequest(val hp: Int? = null, val ac: Int? = null, val maxHp: Int? = null)

/** Exhaustion level, 0 (none) to 6. */
data class ExhaustionRequest(val level: Int)

/** A D&D Beyond character link, or null to remove it. */
data class DndBeyondRequest(val url: String? = null)

data class NpcRequest(
    val name: String,
    val ac: Int,
    val maxHp: Int,
    /** Defaults to max HP for a new NPC. */
    val hp: Int? = null,
    val portraitKey: String? = null,
    /** Whether players see its AC and HP on the tracker. */
    val statsVisible: Boolean = false,
    /** Players may pick it to play instead of their character. */
    val pickable: Boolean = false,
    /** The player who plays it sees its AC and HP (separate from statsVisible, which is for everyone else). */
    val playerSeesStats: Boolean = false,
)

/** Ask the DM to switch to another character or NPC. */
data class SwitchRequestBody(val kind: SeatKind, val targetId: UUID)

data class TemplateRequest(val name: String, val ac: Int, val maxHp: Int, val portraitKey: String? = null)

// ---------- responses ----------

data class CampaignCreated(val id: UUID, val joinCode: String)

data class JoinInfo(val campaignId: UUID, val campaignName: String, val players: List<JoinPlayer>)

data class JoinPlayer(val id: UUID, val name: String)

data class Joined(val campaignId: UUID, val playerId: UUID)

data class JoinCode(val joinCode: String)

data class MyCampaign(val id: UUID, val name: String, val role: String)

/** What a player plays: `characterId` or `npcId` (never both), or neither yet. */
data class PlayerDto(val id: UUID, val name: String, val status: PlayerStatus, val characterId: UUID?, val npcId: UUID? = null)

data class CharacterDto(
    val id: UUID,
    val name: String,
    val portraitKey: String?,
    val ac: Int,
    val hp: Int,
    val maxHp: Int,
    val playerId: UUID?,
    val playerName: String?,
    /** Their D&D Beyond sheet, always in the form https://www.dndbeyond.com/characters/<id>. */
    val dndBeyondUrl: String? = null,
    /** 0 to 6; carries over between fights. */
    val exhaustion: Int = 0,
)

data class NpcDto(
    val id: UUID,
    val name: String,
    val portraitKey: String?,
    val ac: Int,
    val hp: Int,
    val maxHp: Int,
    val statsVisible: Boolean,
    val pickable: Boolean = false,
    val playerSeesStats: Boolean = false,
    val playerId: UUID? = null,
    val playerName: String? = null,
    val exhaustion: Int = 0,
)

/**
 * An NPC as a player sees it on the campaign page: the ones they may pick, and the one they play.
 * AC and HP are only filled in for their own NPC, and only if the DM lets its player see them.
 */
data class PlayerNpcDto(
    val id: UUID,
    val name: String,
    val portraitKey: String?,
    val mine: Boolean,
    val ac: Int? = null,
    val hp: Int? = null,
    val maxHp: Int? = null,
    val exhaustion: Int = 0,
)

/** A waiting switch request. `targetName` is what the player wants to play next. */
data class SwitchRequestDto(val id: UUID, val playerId: UUID, val playerName: String, val kind: SeatKind, val targetId: UUID, val targetName: String)

data class TemplateDto(val id: UUID, val name: String, val portraitKey: String?, val ac: Int, val maxHp: Int)

/** What a browser sees on a campaign's home page. `joinCode` and `templates` are only sent to the DM. */
data class CampaignView(
    val id: UUID,
    val name: String,
    val role: String,
    val joinCode: String?,
    /** The DM sees every player; a player sees only themselves. */
    val players: List<PlayerDto>,
    /** Empty for a player who isn't approved yet. */
    val characters: List<CharacterDto>,
    val me: PlayerDto?,
    val templates: List<TemplateDto> = emptyList(),
    /** The DM sees every encounter, newest first; players only see fights that are under way. */
    val encounters: List<EncounterSummary> = emptyList(),
    /** DM only: whether a DM sign-in link exists (it can't be shown again), and how many devices are signed in as DM. */
    val dmLinkMade: Boolean = false,
    val dmDevices: Int = 0,
    /** DM only: NPCs can be secret, so players don't get the list. */
    val npcs: List<NpcDto> = emptyList(),
    /** DM: every waiting switch request. A player: their own, if any. */
    val switchRequests: List<SwitchRequestDto> = emptyList(),
    /** Players only: the NPCs they may pick (free and pickable), plus the one they play. */
    val playableNpcs: List<PlayerNpcDto> = emptyList(),
)

/** The DM sign-in link's secret, shown once. The page builds the URL `/dm/<code>`. */
data class DmLink(val code: String)

data class DmLinkInfo(val campaignId: UUID, val campaignName: String)

data class SignedOutDevices(val signedOut: Int)
