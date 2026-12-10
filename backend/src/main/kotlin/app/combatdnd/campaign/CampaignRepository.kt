package app.combatdnd.campaign

import app.combatdnd.auth.PlayerStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

data class CampaignRow(val id: UUID, val name: String, val joinCode: String)

data class PlayerRow(val id: UUID, val campaignId: UUID, val name: String, val status: PlayerStatus)

data class TemplateRow(val id: UUID, val campaignId: UUID, val name: String, val portraitKey: String?, val ac: Int, val maxHp: Int)

data class NpcRow(
    val id: UUID,
    val name: String,
    val portraitKey: String?,
    val ac: Int,
    val maxHp: Int,
    val hp: Int,
    val statsVisible: Boolean,
    /** The player who plays it; null when the DM does. */
    val playerId: UUID? = null,
    /** Players may pick it as their seat. */
    val pickable: Boolean = false,
    /** Its player sees its AC and HP (the rest of the party goes by statsVisible). */
    val playerSeesStats: Boolean = false,
    /** 0 to 6; carries over between fights like HP. */
    val exhaustion: Int = 0,
)

enum class SeatKind { CHARACTER, NPC }

/** A player asking the DM to switch to another character or NPC. */
data class SwitchRequestRow(val id: UUID, val playerId: UUID, val kind: SeatKind, val targetId: UUID)

data class CharacterRow(
    val id: UUID,
    val campaignId: UUID,
    val playerId: UUID?,
    val name: String,
    val portraitKey: String?,
    val ac: Int,
    val maxHp: Int,
    val hp: Int,
    val dndBeyondUrl: String? = null,
    /** 0 to 6; carries over between fights like HP. */
    val exhaustion: Int = 0,
)

@Repository
class CampaignRepository(private val jdbc: JdbcClient) {

    // ---------- campaigns ----------

    /** A new campaign, with the creating browser as its first DM device. */
    fun create(name: String, joinCode: String, dmTokenHash: String): UUID {
        val id = jdbc.sql("insert into campaign (name, join_code) values (?, ?) returning id")
            .params(name, joinCode).query(UUID::class.java).single()
        addDmDevice(id, dmTokenHash)
        return id
    }

    // ---------- DM devices and the DM sign-in link ----------

    fun addDmDevice(campaignId: UUID, tokenHash: String) {
        jdbc.sql("insert into dm_device (campaign_id, token_hash) values (?, ?)").params(campaignId, tokenHash).update()
    }

    fun dmDeviceCount(campaignId: UUID): Int =
        jdbc.sql("select count(*) from dm_device where campaign_id = ?").param(campaignId).query(Int::class.java).single()

    /** Signs out every DM device except the one with this hash. Returns how many were signed out. */
    fun removeOtherDmDevices(campaignId: UUID, keepHash: String): Int =
        jdbc.sql("delete from dm_device where campaign_id = ? and token_hash <> ?").params(campaignId, keepHash).update()

    fun setDmLink(campaignId: UUID, linkHash: String) {
        jdbc.sql("update campaign set dm_link_hash = ? where id = ?").params(linkHash, campaignId).update()
    }

    fun hasDmLink(campaignId: UUID): Boolean =
        jdbc.sql("select dm_link_hash is not null from campaign where id = ?").param(campaignId).query(Boolean::class.java).single()

    fun campaignByDmLink(linkHash: String): CampaignRow? =
        jdbc.sql("select id, name, join_code from campaign where dm_link_hash = ?").param(linkHash).query(::campaignRow).optional().orElse(null)

    fun campaign(id: UUID): CampaignRow? =
        jdbc.sql("select id, name, join_code from campaign where id = ?").param(id).query(::campaignRow).optional().orElse(null)

    fun campaignByCode(code: String): CampaignRow? =
        jdbc.sql("select id, name, join_code from campaign where join_code = ?").param(code).query(::campaignRow).optional().orElse(null)

    fun setJoinCode(id: UUID, code: String) {
        jdbc.sql("update campaign set join_code = ? where id = ?").params(code, id).update()
    }

    fun codeTaken(code: String): Boolean =
        jdbc.sql("select count(*) from campaign where join_code = ?").param(code).query(Long::class.java).single() > 0

    private fun campaignRow(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) =
        CampaignRow(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("join_code"))

    // ---------- players ----------

    fun players(campaignId: UUID): List<PlayerRow> =
        jdbc.sql("select id, campaign_id, display_name, status from player where campaign_id = ? and status <> 'REMOVED' order by created_at")
            .param(campaignId).query(::playerRow).list()

    fun player(campaignId: UUID, playerId: UUID): PlayerRow? =
        jdbc.sql("select id, campaign_id, display_name, status from player where campaign_id = ? and id = ?")
            .params(campaignId, playerId).query(::playerRow).optional().orElse(null)

    fun createPlayer(campaignId: UUID, name: String, tokenHash: String): UUID =
        jdbc.sql("insert into player (campaign_id, display_name, token_hash, status) values (?, ?, ?, 'PENDING') returning id")
            .params(campaignId, name, tokenHash).query(UUID::class.java).single()

    /** A returning player on a new browser: a new secret, and back to PENDING until the DM approves again. */
    fun resetPlayer(playerId: UUID, tokenHash: String) {
        jdbc.sql("update player set token_hash = ?, status = 'PENDING' where id = ?").params(tokenHash, playerId).update()
    }

    fun setStatus(playerId: UUID, status: PlayerStatus) {
        jdbc.sql("update player set status = ? where id = ?").params(status.name, playerId).update()
    }

    /**
     * Locks the player's row until the transaction ends. Everything that changes a player's seat takes this
     * first, so two requests at once (say, picking a character and an NPC in two tabs) run one after the other
     * and the "one seat per player" check can't be raced.
     */
    fun lockPlayer(playerId: UUID) {
        jdbc.sql("select id from player where id = ? for update").param(playerId).query(UUID::class.java).optional()
    }

    /** Removed players lose their sign-in, their character or NPC goes back to unclaimed, and any switch request goes. */
    fun removePlayer(playerId: UUID) {
        releaseSeat(playerId)
        jdbc.sql("delete from switch_request where player_id = ?").param(playerId).update()
        jdbc.sql("update player set status = 'REMOVED', token_hash = null where id = ?").param(playerId).update()
    }

    private fun playerRow(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = PlayerRow(
        rs.getObject("id", UUID::class.java), rs.getObject("campaign_id", UUID::class.java),
        rs.getString("display_name"), PlayerStatus.valueOf(rs.getString("status")),
    )

    // ---------- characters ----------

    private val characterCols = "id, campaign_id, player_id, name, portrait_key, ac, max_hp, current_hp, dndbeyond_url, exhaustion"

    fun characters(campaignId: UUID): List<CharacterRow> =
        jdbc.sql("select $characterCols from character where campaign_id = ? order by name").param(campaignId).query(::characterRow).list()

    fun character(campaignId: UUID, id: UUID): CharacterRow? =
        jdbc.sql("select $characterCols from character where campaign_id = ? and id = ?").params(campaignId, id)
            .query(::characterRow).optional().orElse(null)

    fun characterOf(playerId: UUID): CharacterRow? =
        jdbc.sql("select $characterCols from character where player_id = ?").param(playerId).query(::characterRow).optional().orElse(null)

    fun createCharacter(campaignId: UUID, name: String, portraitKey: String?, ac: Int, maxHp: Int, hp: Int): UUID =
        jdbc.sql(
            "insert into character (campaign_id, name, portrait_key, ac, max_hp, current_hp) values (?, ?, ?, ?, ?, ?) returning id",
        ).params(listOf(campaignId, name, portraitKey, ac, maxHp, hp)).query(UUID::class.java).single()

    fun updateCharacter(id: UUID, name: String, portraitKey: String?, ac: Int, maxHp: Int, hp: Int) {
        jdbc.sql("update character set name = ?, portrait_key = ?, ac = ?, max_hp = ?, current_hp = ? where id = ?")
            .params(listOf(name, portraitKey, ac, maxHp, hp, id)).update()
    }

    fun setHp(id: UUID, hp: Int) {
        jdbc.sql("update character set current_hp = ? where id = ?").params(hp, id).update()
    }

    fun setStats(id: UUID, ac: Int, maxHp: Int, hp: Int) {
        jdbc.sql("update character set ac = ?, max_hp = ?, current_hp = ? where id = ?").params(ac, maxHp, hp, id).update()
    }

    fun setExhaustion(id: UUID, level: Int) {
        jdbc.sql("update character set exhaustion = ? where id = ?").params(level, id).update()
    }

    fun setDndBeyondUrl(id: UUID, url: String?) {
        jdbc.sql("update character set dndbeyond_url = ? where id = ?").params(listOf(url, id)).update()
    }

    fun deleteCharacter(id: UUID) {
        jdbc.sql("delete from character where id = ?").param(id).update()
    }

    /** Claims only if still unclaimed; false when someone got there first. */
    fun claim(characterId: UUID, playerId: UUID): Boolean =
        jdbc.sql("update character set player_id = ? where id = ? and player_id is null").params(playerId, characterId).update() == 1

    fun unassign(characterId: UUID) {
        jdbc.sql("update character set player_id = null where id = ?").param(characterId).update()
    }

    /** Frees whatever the player plays: their character, or their NPC. */
    fun releaseSeat(playerId: UUID) {
        jdbc.sql("update character set player_id = null where player_id = ?").param(playerId).update()
        jdbc.sql("update npc set player_id = null where player_id = ?").param(playerId).update()
    }

    // ---------- NPCs ----------

    private val npcCols = "id, name, portrait_key, ac, max_hp, current_hp, stats_visible, player_id, pickable, player_sees_stats, exhaustion"

    fun npcs(campaignId: UUID): List<NpcRow> =
        jdbc.sql("select $npcCols from npc where campaign_id = ? order by name").param(campaignId).query(::npcRow).list()

    fun npc(campaignId: UUID, id: UUID): NpcRow? =
        jdbc.sql("select $npcCols from npc where campaign_id = ? and id = ?").params(campaignId, id).query(::npcRow).optional().orElse(null)

    fun npcOf(playerId: UUID): NpcRow? =
        jdbc.sql("select $npcCols from npc where player_id = ?").param(playerId).query(::npcRow).optional().orElse(null)

    fun createNpc(campaignId: UUID, name: String, portraitKey: String?, ac: Int, maxHp: Int, hp: Int, statsVisible: Boolean, pickable: Boolean, playerSeesStats: Boolean): UUID =
        jdbc.sql(
            "insert into npc (campaign_id, name, portrait_key, ac, max_hp, current_hp, stats_visible, pickable, player_sees_stats) values (?, ?, ?, ?, ?, ?, ?, ?, ?) returning id",
        ).params(listOf(campaignId, name, portraitKey, ac, maxHp, hp, statsVisible, pickable, playerSeesStats)).query(UUID::class.java).single()

    fun updateNpc(id: UUID, name: String, portraitKey: String?, ac: Int, maxHp: Int, hp: Int, statsVisible: Boolean, pickable: Boolean, playerSeesStats: Boolean) {
        jdbc.sql("update npc set name = ?, portrait_key = ?, ac = ?, max_hp = ?, current_hp = ?, stats_visible = ?, pickable = ?, player_sees_stats = ? where id = ?")
            .params(listOf(name, portraitKey, ac, maxHp, hp, statsVisible, pickable, playerSeesStats, id)).update()
    }

    fun setNpcHp(id: UUID, hp: Int) {
        jdbc.sql("update npc set current_hp = ? where id = ?").params(hp, id).update()
    }

    fun setNpcStats(id: UUID, ac: Int, maxHp: Int, hp: Int) {
        jdbc.sql("update npc set ac = ?, max_hp = ?, current_hp = ? where id = ?").params(ac, maxHp, hp, id).update()
    }

    fun setNpcExhaustion(id: UUID, level: Int) {
        jdbc.sql("update npc set exhaustion = ? where id = ?").params(level, id).update()
    }

    /** Claims only if the NPC is still free; false when someone got there first. Whether it's pickable is checked by the caller. */
    fun claimNpc(npcId: UUID, playerId: UUID): Boolean =
        jdbc.sql("update npc set player_id = ? where id = ? and player_id is null").params(playerId, npcId).update() == 1

    fun unassignNpc(npcId: UUID) {
        jdbc.sql("update npc set player_id = null where id = ?").param(npcId).update()
    }

    // ---------- switch requests ----------

    /** A player's new request replaces their old one. */
    fun saveSwitchRequest(campaignId: UUID, playerId: UUID, kind: SeatKind, targetId: UUID) {
        jdbc.sql(
            """
            insert into switch_request (campaign_id, player_id, target_kind, target_id) values (?, ?, ?, ?)
            on conflict (player_id) do update set target_kind = excluded.target_kind, target_id = excluded.target_id, created_at = now()
            """.trimIndent(),
        ).params(campaignId, playerId, kind.name, targetId).update()
    }

    fun switchRequests(campaignId: UUID): List<SwitchRequestRow> =
        jdbc.sql("select id, player_id, target_kind, target_id from switch_request where campaign_id = ? order by created_at")
            .param(campaignId).query(::switchRow).list()

    fun switchRequest(campaignId: UUID, id: UUID): SwitchRequestRow? =
        jdbc.sql("select id, player_id, target_kind, target_id from switch_request where campaign_id = ? and id = ?")
            .params(campaignId, id).query(::switchRow).optional().orElse(null)

    fun deleteSwitchRequest(id: UUID) {
        jdbc.sql("delete from switch_request where id = ?").param(id).update()
    }

    fun deleteSwitchRequestOf(playerId: UUID) {
        jdbc.sql("delete from switch_request where player_id = ?").param(playerId).update()
    }

    /** When a character or NPC is deleted, requests to switch to it go too. */
    fun deleteSwitchRequestsFor(targetId: UUID) {
        jdbc.sql("delete from switch_request where target_id = ?").param(targetId).update()
    }

    private fun switchRow(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = SwitchRequestRow(
        rs.getObject("id", UUID::class.java), rs.getObject("player_id", UUID::class.java),
        SeatKind.valueOf(rs.getString("target_kind")), rs.getObject("target_id", UUID::class.java),
    )

    fun deleteNpc(id: UUID) {
        jdbc.sql("delete from npc where id = ?").param(id).update()
    }

    private fun npcRow(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = NpcRow(
        rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("portrait_key"),
        rs.getInt("ac"), rs.getInt("max_hp"), rs.getInt("current_hp"), rs.getBoolean("stats_visible"),
        rs.getObject("player_id", UUID::class.java), rs.getBoolean("pickable"), rs.getBoolean("player_sees_stats"),
        rs.getInt("exhaustion"),
    )

    // ---------- monster templates ----------

    fun templates(campaignId: UUID): List<TemplateRow> =
        jdbc.sql("select id, campaign_id, name, portrait_key, ac, max_hp from monster_template where campaign_id = ? order by name")
            .param(campaignId).query(::templateRow).list()

    fun template(campaignId: UUID, id: UUID): TemplateRow? =
        jdbc.sql("select id, campaign_id, name, portrait_key, ac, max_hp from monster_template where campaign_id = ? and id = ?")
            .params(campaignId, id).query(::templateRow).optional().orElse(null)

    fun createTemplate(campaignId: UUID, name: String, portraitKey: String?, ac: Int, maxHp: Int): UUID =
        jdbc.sql("insert into monster_template (campaign_id, name, portrait_key, ac, max_hp) values (?, ?, ?, ?, ?) returning id")
            .params(listOf(campaignId, name, portraitKey, ac, maxHp)).query(UUID::class.java).single()

    fun updateTemplate(id: UUID, name: String, portraitKey: String?, ac: Int, maxHp: Int) {
        jdbc.sql("update monster_template set name = ?, portrait_key = ?, ac = ?, max_hp = ? where id = ?")
            .params(listOf(name, portraitKey, ac, maxHp, id)).update()
    }

    fun deleteTemplate(id: UUID) {
        jdbc.sql("delete from monster_template where id = ?").param(id).update()
    }

    private fun templateRow(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = TemplateRow(
        rs.getObject("id", UUID::class.java), rs.getObject("campaign_id", UUID::class.java), rs.getString("name"),
        rs.getString("portrait_key"), rs.getInt("ac"), rs.getInt("max_hp"),
    )

    private fun characterRow(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = CharacterRow(
        id = rs.getObject("id", UUID::class.java),
        campaignId = rs.getObject("campaign_id", UUID::class.java),
        playerId = rs.getObject("player_id", UUID::class.java),
        name = rs.getString("name"),
        portraitKey = rs.getString("portrait_key"),
        ac = rs.getInt("ac"),
        maxHp = rs.getInt("max_hp"),
        hp = rs.getInt("current_hp"),
        dndBeyondUrl = rs.getString("dndbeyond_url"),
        exhaustion = rs.getInt("exhaustion"),
    )
}
