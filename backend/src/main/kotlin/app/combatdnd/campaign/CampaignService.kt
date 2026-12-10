package app.combatdnd.campaign

import app.combatdnd.auth.NotSignedIn
import app.combatdnd.auth.PlayerStatus
import app.combatdnd.auth.Session
import app.combatdnd.encounter.app.EncounterRepository
import app.combatdnd.portrait.PortraitService
import app.combatdnd.web.BadRequest
import app.combatdnd.web.Conflict
import app.combatdnd.web.Forbidden
import app.combatdnd.web.NotFound
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.util.UUID

@Service
class CampaignService(
    private val repo: CampaignRepository,
    private val session: Session,
    private val portraits: PortraitService,
    private val encounters: EncounterRepository,
) {
    companion object {
        /** No 0/O or 1/I/L, so a code read aloud or typed from a phone gets through. */
        private const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()
    }

    // ---------- who's asking ----------

    private fun campaignOr404(id: UUID) = repo.campaign(id) ?: throw NotFound("No such campaign.")

    private fun requireDm(req: HttpServletRequest, campaignId: UUID) {
        campaignOr404(campaignId)
        if (!session.isDm(req, campaignId)) throw Forbidden("Only the DM can do that.")
    }

    private fun approvedPlayer(req: HttpServletRequest, campaignId: UUID): PlayerRow {
        val me = session.player(req, campaignId) ?: throw session.notInCampaign(req, campaignId)
        if (me.status != PlayerStatus.APPROVED) throw Forbidden("Waiting for the DM to let you in.")
        return PlayerRow(me.id, me.campaignId, me.name, me.status)
    }

    // ---------- campaigns ----------

    @Transactional
    fun create(req: HttpServletRequest, res: HttpServletResponse, name: String): CampaignCreated {
        val clean = name.trim().ifEmpty { throw BadRequest("Give the campaign a name.") }.take(80)
        val token = Session.newToken()
        val code = newJoinCode()
        val id = repo.create(clean, code, Session.hash(token))
        session.signInAsDm(req, res, id, token)
        return CampaignCreated(id, code)
    }

    fun view(req: HttpServletRequest, campaignId: UUID): CampaignView {
        val c = campaignOr404(campaignId)
        val players = repo.players(campaignId)
        val names = players.associate { it.id to it.name }
        val characters = repo.characters(campaignId)
        val npcs = repo.npcs(campaignId)
        val toDto = { ch: CharacterRow -> CharacterDto(ch.id, ch.name, ch.portraitKey, ch.ac, ch.hp, ch.maxHp, ch.playerId, ch.playerId?.let(names::get), ch.dndBeyondUrl, ch.exhaustion) }
        val claimed = characters.filter { it.playerId != null }.associate { it.playerId!! to it.id }
        val playedNpc = npcs.filter { it.playerId != null }.associate { it.playerId!! to it.id }
        val playerDto = { p: PlayerRow -> PlayerDto(p.id, p.name, p.status, claimed[p.id], playedNpc[p.id]) }
        val targetName = { r: SwitchRequestRow ->
            when (r.kind) {
                SeatKind.CHARACTER -> characters.find { it.id == r.targetId }?.name
                SeatKind.NPC -> npcs.find { it.id == r.targetId }?.name
            }
        }
        val requestDto = { r: SwitchRequestRow -> targetName(r)?.let { SwitchRequestDto(r.id, r.playerId, names[r.playerId] ?: "?", r.kind, r.targetId, it) } }
        val requests = repo.switchRequests(campaignId)

        if (session.isDm(req, campaignId)) {
            val templates = repo.templates(campaignId).map { TemplateDto(it.id, it.name, it.portraitKey, it.ac, it.maxHp) }
            return CampaignView(c.id, c.name, "DM", c.joinCode, players.map(playerDto), characters.map(toDto), me = null, templates = templates,
                encounters = encounters.campaignEncounters(campaignId), dmLinkMade = repo.hasDmLink(campaignId), dmDevices = repo.dmDeviceCount(campaignId),
                npcs = npcs.map { npcDto(it, names) }, switchRequests = requests.mapNotNull(requestDto))
        }
        val me = session.player(req, campaignId) ?: throw session.notInCampaign(req, campaignId)
        if (me.status == PlayerStatus.REMOVED) throw NotSignedIn("The DM removed you from this campaign. Ask for the link again.")
        val meDto = PlayerDto(me.id, me.name, me.status, claimed[me.id], playedNpc[me.id])
        if (me.status != PlayerStatus.APPROVED) return CampaignView(c.id, c.name, "PLAYER", null, listOf(meDto), emptyList(), meDto)
        // A player sees the NPCs they may pick and the one they play, never the rest (NPCs can be secret).
        val playable = npcs.filter { it.playerId == me.id || (it.pickable && it.playerId == null) }.map {
            val mine = it.playerId == me.id
            val stats = mine && it.playerSeesStats
            PlayerNpcDto(it.id, it.name, it.portraitKey, mine, it.ac.takeIf { stats }, it.hp.takeIf { stats }, it.maxHp.takeIf { stats }, if (mine) it.exhaustion else 0)
        }
        val fights = encounters.campaignEncounters(campaignId).filter { it.status.running }
        return CampaignView(c.id, c.name, "PLAYER", null, listOf(meDto), characters.map(toDto), meDto, encounters = fights,
            switchRequests = requests.filter { it.playerId == me.id }.mapNotNull(requestDto), playableNpcs = playable)
    }

    /** Campaigns this browser belongs to, for the home page. */
    fun mine(req: HttpServletRequest): List<MyCampaign> =
        session.campaignIds(req).mapNotNull { (id, role) ->
            val c = repo.campaign(id) ?: return@mapNotNull null
            val valid = if (role == "DM") session.isDm(req, id) else session.player(req, id)?.status?.let { it != PlayerStatus.REMOVED } == true
            if (valid) MyCampaign(c.id, c.name, role) else null
        }.distinctBy { it.id to it.role }

    fun rotateJoinCode(req: HttpServletRequest, campaignId: UUID): JoinCode {
        requireDm(req, campaignId)
        return newJoinCode().also { repo.setJoinCode(campaignId, it) }.let(::JoinCode)
    }

    private fun newJoinCode(): String {
        repeat(20) {
            val code = (1..6).map { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] }.joinToString("")
            if (!repo.codeTaken(code)) return code
        }
        throw IllegalStateException("Couldn't find a free join code.")
    }

    // ---------- the DM on other devices ----------

    /** Makes a new DM sign-in link, replacing any old one (which stops working). Devices already signed in stay in. */
    fun makeDmLink(req: HttpServletRequest, campaignId: UUID): DmLink {
        requireDm(req, campaignId)
        val code = Session.newToken()
        repo.setDmLink(campaignId, Session.hash(code))
        return DmLink(code)
    }

    private fun campaignByDmLink(code: String) =
        repo.campaignByDmLink(Session.hash(code)) ?: throw NotFound("That DM sign-in link doesn't work. It may have been replaced by a newer one.")

    fun dmLinkInfo(code: String): DmLinkInfo = campaignByDmLink(code).let { DmLinkInfo(it.id, it.name) }

    /** Opening the DM sign-in link: this browser becomes a DM device of the campaign. */
    @Transactional
    fun useDmLink(req: HttpServletRequest, res: HttpServletResponse, code: String): DmLinkInfo {
        val c = campaignByDmLink(code)
        if (!session.isDm(req, c.id)) {
            val token = Session.newToken()
            repo.addDmDevice(c.id, Session.hash(token))
            session.signInAsDm(req, res, c.id, token)
        }
        return DmLinkInfo(c.id, c.name)
    }

    /** Signs out every other device that's signed in as this campaign's DM. */
    fun signOutOtherDmDevices(req: HttpServletRequest, campaignId: UUID): SignedOutDevices {
        requireDm(req, campaignId)
        val mine = session.dmToken(req, campaignId)!!
        return SignedOutDevices(repo.removeOtherDmDevices(campaignId, Session.hash(mine)))
    }

    // ---------- joining ----------

    fun joinInfo(code: String): JoinInfo {
        val c = repo.campaignByCode(code.uppercase()) ?: throw NotFound("That join link doesn't work. Ask the DM for a new one.")
        val returning = repo.players(c.id).filter { it.status == PlayerStatus.APPROVED }.map { JoinPlayer(it.id, it.name) }
        return JoinInfo(c.id, c.name, returning)
    }

    @Transactional
    fun join(req: HttpServletRequest, res: HttpServletResponse, code: String, body: JoinRequest): Joined {
        val c = repo.campaignByCode(code.uppercase()) ?: throw NotFound("That join link doesn't work. Ask the DM for a new one.")
        val token = Session.newToken()
        val playerId = when {
            body.returningPlayerId != null -> {
                val p = repo.player(c.id, body.returningPlayerId)?.takeIf { it.status != PlayerStatus.REMOVED }
                    ?: throw NotFound("That player isn't in this campaign.")
                repo.resetPlayer(p.id, Session.hash(token))
                p.id
            }
            else -> {
                val name = body.name?.trim().orEmpty().ifEmpty { throw BadRequest("Type your name.") }.take(40)
                repo.createPlayer(c.id, name, Session.hash(token))
            }
        }
        session.signInAsPlayer(req, res, c.id, token)
        return Joined(c.id, playerId)
    }

    // ---------- the DM managing players ----------

    private fun playerOr404(campaignId: UUID, playerId: UUID) = repo.player(campaignId, playerId) ?: throw NotFound("No such player.")

    fun approve(req: HttpServletRequest, campaignId: UUID, playerId: UUID) {
        requireDm(req, campaignId)
        playerOr404(campaignId, playerId)
        repo.setStatus(playerId, PlayerStatus.APPROVED)
    }

    /** Deny a join request, or remove an approved player. Either way they lose access and any claimed character. */
    @Transactional
    fun remove(req: HttpServletRequest, campaignId: UUID, playerId: UUID) {
        requireDm(req, campaignId)
        playerOr404(campaignId, playerId)
        repo.removePlayer(playerId)
    }

    // ---------- characters ----------

    private fun characterOr404(campaignId: UUID, id: UUID) = repo.character(campaignId, id) ?: throw NotFound("No such character.")

    private fun checkPortrait(key: String?, campaignId: UUID) {
        if (key != null && !portraits.belongsTo(key, campaignId)) throw BadRequest("That portrait wasn't uploaded to this campaign.")
    }

    private fun validate(body: CharacterRequest, hp: Int, campaignId: UUID): String {
        checkPortrait(body.portraitKey, campaignId)
        val name = body.name.trim().ifEmpty { throw BadRequest("Give the character a name.") }.take(60)
        if (body.ac < 0) throw BadRequest("AC can't be negative.")
        if (body.maxHp <= 0) throw BadRequest("Max HP must be above 0.")
        if (hp !in 0..body.maxHp) throw BadRequest("HP must be between 0 and ${body.maxHp}.")
        return name
    }

    fun createCharacter(req: HttpServletRequest, campaignId: UUID, body: CharacterRequest): CharacterDto {
        requireDm(req, campaignId)
        val hp = body.hp ?: body.maxHp
        val name = validate(body, hp, campaignId)
        val id = repo.createCharacter(campaignId, name, body.portraitKey, body.ac, body.maxHp, hp)
        return CharacterDto(id, name, body.portraitKey, body.ac, hp, body.maxHp, null, null)
    }

    fun updateCharacter(req: HttpServletRequest, campaignId: UUID, id: UUID, body: CharacterRequest) {
        requireDm(req, campaignId)
        val existing = characterOr404(campaignId, id)
        val hp = body.hp ?: minOf(existing.hp, body.maxHp)
        repo.updateCharacter(id, validate(body, hp, campaignId), body.portraitKey, body.ac, body.maxHp, hp)
    }

    @Transactional
    fun deleteCharacter(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        characterOr404(campaignId, id)
        repo.deleteSwitchRequestsFor(id)
        repo.deleteCharacter(id)
    }

    fun unassign(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        characterOr404(campaignId, id)
        repo.unassign(id)
    }

    // ---------- NPCs (DM only) ----------

    private fun npcDto(n: NpcRow, names: Map<UUID, String>) =
        NpcDto(n.id, n.name, n.portraitKey, n.ac, n.hp, n.maxHp, n.statsVisible, n.pickable, n.playerSeesStats, n.playerId, n.playerId?.let(names::get), n.exhaustion)

    private fun validNpc(body: NpcRequest, hp: Int, campaignId: UUID): String {
        checkPortrait(body.portraitKey, campaignId)
        if (body.ac < 0) throw BadRequest("AC can't be negative.")
        if (body.maxHp <= 0) throw BadRequest("Max HP must be above 0.")
        if (hp !in 0..body.maxHp) throw BadRequest("HP must be between 0 and ${body.maxHp}.")
        return body.name.trim().ifEmpty { throw BadRequest("Give the NPC a name.") }.take(60)
    }

    fun createNpc(req: HttpServletRequest, campaignId: UUID, body: NpcRequest): NpcDto {
        requireDm(req, campaignId)
        val hp = body.hp ?: body.maxHp
        val name = validNpc(body, hp, campaignId)
        val id = repo.createNpc(campaignId, name, body.portraitKey, body.ac, body.maxHp, hp, body.statsVisible, body.pickable, body.playerSeesStats)
        return NpcDto(id, name, body.portraitKey, body.ac, hp, body.maxHp, body.statsVisible, body.pickable, body.playerSeesStats)
    }

    fun updateNpc(req: HttpServletRequest, campaignId: UUID, id: UUID, body: NpcRequest) {
        requireDm(req, campaignId)
        val existing = repo.npc(campaignId, id) ?: throw NotFound("No such NPC.")
        val hp = body.hp ?: minOf(existing.hp, body.maxHp)
        repo.updateNpc(id, validNpc(body, hp, campaignId), body.portraitKey, body.ac, body.maxHp, hp, body.statsVisible, body.pickable, body.playerSeesStats)
    }

    @Transactional
    fun deleteNpc(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        repo.npc(campaignId, id) ?: throw NotFound("No such NPC.")
        repo.deleteSwitchRequestsFor(id)
        repo.deleteNpc(id)
    }

    /** The DM, or the NPC's player when the DM lets them see its stats (you can't sensibly change what you can't see). */
    private fun requireDmOrNpcPlayer(req: HttpServletRequest, campaignId: UUID, npc: NpcRow) {
        if (session.isDm(req, campaignId)) return
        val me = approvedPlayer(req, campaignId)
        if (npc.playerId != me.id) throw Forbidden("You can only change your own NPC.")
        if (!npc.playerSeesStats) throw Forbidden("The DM keeps this NPC's AC and HP to themselves.")
    }

    fun unassignNpc(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        repo.npc(campaignId, id) ?: throw NotFound("No such NPC.")
        repo.unassignNpc(id)
    }

    /**
     * The DM, or the player who plays the NPC, sets its current HP. Its player only if the DM lets them see
     * its HP: you can't sensibly change a number you're not allowed to know.
     */
    fun setNpcHp(req: HttpServletRequest, campaignId: UUID, id: UUID, hp: Int) {
        val npc = repo.npc(campaignId, id) ?: throw NotFound("No such NPC.")
        requireDmOrNpcPlayer(req, campaignId, npc)
        if (hp !in 0..npc.maxHp) throw BadRequest("HP must be between 0 and ${npc.maxHp}.")
        repo.setNpcHp(id, hp)
    }

    // ---------- monster templates (DM only) ----------

    private fun validTemplate(body: TemplateRequest, campaignId: UUID): String {
        checkPortrait(body.portraitKey, campaignId)
        if (body.ac < 0) throw BadRequest("AC can't be negative.")
        if (body.maxHp <= 0) throw BadRequest("HP must be above 0.")
        return body.name.trim().ifEmpty { throw BadRequest("Give the monster a name.") }.take(60)
    }

    fun createTemplate(req: HttpServletRequest, campaignId: UUID, body: TemplateRequest): TemplateDto {
        requireDm(req, campaignId)
        val name = validTemplate(body, campaignId)
        val id = repo.createTemplate(campaignId, name, body.portraitKey, body.ac, body.maxHp)
        return TemplateDto(id, name, body.portraitKey, body.ac, body.maxHp)
    }

    fun updateTemplate(req: HttpServletRequest, campaignId: UUID, id: UUID, body: TemplateRequest) {
        requireDm(req, campaignId)
        repo.template(campaignId, id) ?: throw NotFound("No such monster.")
        repo.updateTemplate(id, validTemplate(body, campaignId), body.portraitKey, body.ac, body.maxHp)
    }

    fun deleteTemplate(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        repo.template(campaignId, id) ?: throw NotFound("No such monster.")
        repo.deleteTemplate(id)
    }

    // ---------- seats: what each player plays ----------
    //
    // A player has one seat: a character, or an NPC the DM lets players pick. The first pick is theirs to make;
    // after that, changing needs the DM (a switch request). Every change locks the player's row first, so two
    // requests at once can't give someone two seats.

    /** What the player plays now, for messages; null if they haven't picked yet. */
    private fun seatName(playerId: UUID): String? = repo.characterOf(playerId)?.name ?: repo.npcOf(playerId)?.name

    private fun requireNoSeat(playerId: UUID) {
        seatName(playerId)?.let { throw Conflict("You already play $it. Use Switch to ask the DM for someone else.") }
    }

    /** A player's first pick: a character. */
    @Transactional
    fun claim(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        val me = approvedPlayer(req, campaignId)
        characterOr404(campaignId, id)
        repo.lockPlayer(me.id)
        requireNoSeat(me.id)
        if (!repo.claim(id, me.id)) throw Conflict("Someone else just chose that character. Pick another.")
    }

    /** NPCs the DM hasn't made pickable look the same as ones that don't exist, so their names stay secret. */
    private fun pickableNpcOr404(campaignId: UUID, id: UUID) =
        repo.npc(campaignId, id)?.takeIf { it.pickable } ?: throw NotFound("No such NPC.")

    /** A player's first pick: an NPC the DM lets players pick. */
    @Transactional
    fun claimNpc(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        val me = approvedPlayer(req, campaignId)
        pickableNpcOr404(campaignId, id)
        repo.lockPlayer(me.id)
        requireNoSeat(me.id)
        if (!repo.claimNpc(id, me.id)) throw Conflict("Someone else just chose that NPC. Pick another.")
    }

    /** A player asks the DM to switch to another free character, or a pickable NPC. Replaces any earlier request. */
    @Transactional
    fun requestSwitch(req: HttpServletRequest, campaignId: UUID, body: SwitchRequestBody) {
        val me = approvedPlayer(req, campaignId)
        repo.lockPlayer(me.id)
        if (seatName(me.id) == null) throw BadRequest("You haven't picked anyone yet, so just pick.")
        val (name, playerId) = when (body.kind) {
            SeatKind.CHARACTER -> characterOr404(campaignId, body.targetId).let { it.name to it.playerId }
            SeatKind.NPC -> pickableNpcOr404(campaignId, body.targetId).let { it.name to it.playerId }
        }
        if (playerId == me.id) throw BadRequest("You already play $name.")
        if (playerId != null) throw Conflict("Someone else plays $name.")
        repo.saveSwitchRequest(campaignId, me.id, body.kind, body.targetId)
    }

    fun cancelSwitch(req: HttpServletRequest, campaignId: UUID) {
        repo.deleteSwitchRequestOf(approvedPlayer(req, campaignId).id)
    }

    private fun switchRequestOr404(campaignId: UUID, id: UUID) = repo.switchRequest(campaignId, id) ?: throw NotFound("That request is gone.")

    /**
     * The DM approves a switch: in one transaction the player lets go of their seat and takes the new one.
     * If the new one was taken (or deleted) in the meantime, nothing changes and the DM is told; they can deny it.
     * A fight that's already running keeps whoever was in it; the switch shows from the next fight.
     */
    @Transactional
    fun approveSwitch(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        val r = switchRequestOr404(campaignId, id)
        repo.lockPlayer(r.playerId)
        repo.releaseSeat(r.playerId)
        val ok = when (r.kind) {
            SeatKind.CHARACTER -> repo.character(campaignId, r.targetId)?.let { repo.claim(it.id, r.playerId) }
            SeatKind.NPC -> repo.npc(campaignId, r.targetId)?.let { repo.claimNpc(it.id, r.playerId) }
        }
        // Throwing rolls the transaction back, so the player keeps their old seat.
        when (ok) {
            null -> throw Conflict("That ${r.kind.name.lowercase()} no longer exists. Deny the request.")
            false -> throw Conflict("Someone else plays them now. Deny the request, or free them first.")
            true -> repo.deleteSwitchRequest(r.id)
        }
    }

    fun denySwitch(req: HttpServletRequest, campaignId: UUID, id: UUID) {
        requireDm(req, campaignId)
        repo.deleteSwitchRequest(switchRequestOr404(campaignId, id).id)
    }

    /** The DM may change any character; a player only their own. */
    private fun requireDmOrOwner(req: HttpServletRequest, campaignId: UUID, ch: CharacterRow, what: String) {
        if (session.isDm(req, campaignId)) return
        val me = approvedPlayer(req, campaignId)
        if (ch.playerId != me.id) throw Forbidden("You can only change your own character's $what.")
    }

    /** Links the character's D&D Beyond sheet (or removes the link). Only D&D Beyond character pages are accepted. */
    fun setDndBeyondUrl(req: HttpServletRequest, campaignId: UUID, id: UUID, url: String?): CharacterDto {
        val ch = characterOr404(campaignId, id)
        requireDmOrOwner(req, campaignId, ch, "D&D Beyond link")
        val clean = url?.takeIf { it.isNotBlank() }?.let {
            dndBeyondCharacterUrl(it)
                ?: throw BadRequest("That isn't a D&D Beyond character link. It looks like https://www.dndbeyond.com/characters/123456789.")
        }
        repo.setDndBeyondUrl(id, clean)
        return CharacterDto(ch.id, ch.name, ch.portraitKey, ch.ac, ch.hp, ch.maxHp, ch.playerId, null, clean)
    }

    /** HP, AC and max HP after a change; checks they make sense together. */
    private fun newStats(body: StatsRequest, ac: Int, maxHp: Int, hp: Int): Triple<Int, Int, Int> {
        val newAc = body.ac ?: ac
        val newMax = body.maxHp ?: maxHp
        val newHp = body.hp ?: minOf(hp, newMax)
        if (newAc < 0) throw BadRequest("AC can't be negative.")
        if (newMax <= 0) throw BadRequest("Max HP must be above 0.")
        if (newHp !in 0..newMax) throw BadRequest("HP must be between 0 and $newMax.")
        return Triple(newAc, newMax, newHp)
    }

    /** The DM, or the player who owns the character: HP, AC and max HP (a level-up, a new shield). */
    fun setStats(req: HttpServletRequest, campaignId: UUID, id: UUID, body: StatsRequest) {
        val ch = characterOr404(campaignId, id)
        requireDmOrOwner(req, campaignId, ch, "stats")
        val (ac, maxHp, hp) = newStats(body, ch.ac, ch.maxHp, ch.hp)
        repo.setStats(id, ac, maxHp, hp)
    }

    /** The DM, or the NPC's player if the DM lets them see its AC and HP. */
    fun setNpcStats(req: HttpServletRequest, campaignId: UUID, id: UUID, body: StatsRequest) {
        val npc = repo.npc(campaignId, id) ?: throw NotFound("No such NPC.")
        requireDmOrNpcPlayer(req, campaignId, npc)
        val (ac, maxHp, hp) = newStats(body, npc.ac, npc.maxHp, npc.hp)
        repo.setNpcStats(id, ac, maxHp, hp)
    }

    /** DM only, between fights (e.g. a long rest takes one level off). During a fight it's a status on the tracker. */
    fun setExhaustion(req: HttpServletRequest, campaignId: UUID, id: UUID, level: Int) {
        requireDm(req, campaignId)
        characterOr404(campaignId, id)
        if (level !in 0..6) throw BadRequest("Exhaustion goes from 0 to 6.")
        repo.setExhaustion(id, level)
    }

    fun setNpcExhaustion(req: HttpServletRequest, campaignId: UUID, id: UUID, level: Int) {
        requireDm(req, campaignId)
        repo.npc(campaignId, id) ?: throw NotFound("No such NPC.")
        if (level !in 0..6) throw BadRequest("Exhaustion goes from 0 to 6.")
        repo.setNpcExhaustion(id, level)
    }

    /** The DM, or the player who owns the character, sets its current HP. */
    fun setHp(req: HttpServletRequest, campaignId: UUID, id: UUID, hp: Int) {
        val ch = characterOr404(campaignId, id)
        requireDmOrOwner(req, campaignId, ch, "HP")
        if (hp !in 0..ch.maxHp) throw BadRequest("HP must be between 0 and ${ch.maxHp}.")
        repo.setHp(id, hp)
    }
}
