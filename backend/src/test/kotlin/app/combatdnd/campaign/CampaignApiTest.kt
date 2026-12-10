package app.combatdnd.campaign

import app.combatdnd.encounter.app.EncounterRepository
import app.combatdnd.encounter.app.EncounterService
import app.combatdnd.encounter.domain.Actor
import app.combatdnd.encounter.domain.Combatant
import app.combatdnd.encounter.domain.CombatantId
import app.combatdnd.encounter.domain.Command
import app.combatdnd.encounter.domain.Controller
import app.combatdnd.encounter.domain.PlayerId
import app.combatdnd.encounter.domain.Side
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.CookieManager
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Campaigns, joining and characters over real HTTP, with each "browser" keeping its own cookies.
 * Needs Postgres, so it only runs with RUN_DB_TESTS=true (CI provides one).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["combat.join-limit=1000", "combat.status-countdown-ms=400"])
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "RUN_DB_TESTS", matches = "true")
class CampaignApiTest(
    @Autowired private val env: Environment,
    @Autowired private val json: ObjectMapper,
    @Autowired private val encounters: EncounterRepository,
    @Autowired private val encounterService: EncounterService,
) {
    /** One browser: its own cookie jar. */
    inner class Browser {
        private val http = HttpClient.newBuilder().cookieHandler(CookieManager()).build()

        fun call(method: String, path: String, body: String? = null): HttpResponse<String> {
            val req = HttpRequest.newBuilder(URI("http://localhost:${env.getProperty("local.server.port")}$path"))
                .header("Content-Type", "application/json")
                .header("X-Requested-With", "combat-dnd")
                .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
                .build()
            return http.send(req, HttpResponse.BodyHandlers.ofString())
        }

        fun get(path: String) = call("GET", path)
        fun post(path: String, body: String? = null) = call("POST", path, body)
        fun read(path: String): JsonNode = get(path).also { assertEquals(200, it.statusCode(), it.body()) }.let { json.readTree(it.body()) }
    }

    private fun HttpResponse<String>.json(): JsonNode = json.readTree(body())

    /** A DM with a fresh campaign and two characters. */
    private inner class Table {
        val dm = Browser()
        val created = dm.post("/api/campaigns", """{"name":"Tuesday Group"}""").also { assertEquals(201, it.statusCode(), it.body()) }.json()
        val id: String = created.get("id").asString()
        val code: String = created.get("joinCode").asString()
        val lyra = dm.post("/api/campaigns/$id/characters", """{"name":"Lyra","ac":15,"maxHp":27}""").json().get("id").asString()
        val bram = dm.post("/api/campaigns/$id/characters", """{"name":"Bram","ac":16,"maxHp":31,"hp":19}""").json().get("id").asString()

        /** A new browser that joins and is approved by the DM. */
        fun approvedPlayer(name: String): Pair<Browser, String> {
            val b = Browser()
            val playerId = b.post("/api/join/$code", """{"name":"$name"}""").json().get("playerId").asString()
            assertEquals(204, dm.post("/api/campaigns/$id/players/$playerId/approve").statusCode())
            return b to playerId
        }
    }

    @Test
    fun `join, wait for approval, then choose a character once`() {
        val t = Table()
        assertEquals("DM", t.dm.read("/api/campaigns/${t.id}").get("role").asString())
        assertEquals(t.code, t.dm.read("/api/campaigns/${t.id}").get("joinCode").asString())

        val sam = Browser()
        assertEquals("Tuesday Group", sam.read("/api/join/${t.code}").get("campaignName").asString())
        val samId = sam.post("/api/join/${t.code}", """{"name":"Sam"}""").json().get("playerId").asString()

        val waiting = sam.read("/api/campaigns/${t.id}")
        assertEquals("PENDING", waiting.get("me").get("status").asString())
        assertEquals(0, waiting.get("characters").size()) // nothing to see until approved
        assertTrue(waiting.get("joinCode").isNull)
        assertEquals(403, sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim").statusCode())

        assertEquals(204, t.dm.post("/api/campaigns/${t.id}/players/$samId/approve").statusCode())
        assertEquals(2, sam.read("/api/campaigns/${t.id}").get("characters").size())
        assertEquals(204, sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim").statusCode())
        assertEquals(409, sam.post("/api/campaigns/${t.id}/characters/${t.bram}/claim").statusCode()) // once only

        val (jordan, _) = t.approvedPlayer("Jordan")
        val taken = jordan.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")
        assertEquals(409, taken.statusCode())
        assertEquals(204, jordan.post("/api/campaigns/${t.id}/characters/${t.bram}/claim").statusCode())

        val dmView = t.dm.read("/api/campaigns/${t.id}")
        val lyra = dmView.get("characters").first { it.get("id").asString() == t.lyra }
        assertEquals("Sam", lyra.get("playerName").asString())
        assertEquals(t.lyra, sam.read("/api/campaigns/${t.id}").get("me").get("characterId").asString())
    }

    @Test
    fun `only the DM manages the campaign`() {
        val t = Table()
        val (sam, samId) = t.approvedPlayer("Sam")
        assertEquals(403, sam.post("/api/campaigns/${t.id}/players/$samId/approve").statusCode())
        assertEquals(403, sam.post("/api/campaigns/${t.id}/characters", """{"name":"X","ac":10,"maxHp":5}""").statusCode())
        assertEquals(403, sam.post("/api/campaigns/${t.id}/join-code/rotate").statusCode())
        assertEquals(401, Browser().get("/api/campaigns/${t.id}").statusCode())

        val newCode = t.dm.post("/api/campaigns/${t.id}/join-code/rotate").json().get("joinCode").asString()
        assertEquals(404, Browser().get("/api/join/${t.code}").statusCode()) // the old link stops working
        assertEquals(200, Browser().get("/api/join/$newCode").statusCode())
    }

    @Test
    fun `removed players lose access and their character`() {
        val t = Table()
        val (sam, samId) = t.approvedPlayer("Sam")
        sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")
        assertEquals(204, t.dm.post("/api/campaigns/${t.id}/players/$samId/remove").statusCode())
        val gone = sam.get("/api/campaigns/${t.id}")
        assertEquals(401, gone.statusCode())
        assertEquals("You're no longer in this campaign. Ask the DM for the join link to rejoin.", gone.json().get("message").asString())
        assertEquals("Join the campaign first.", Browser().get("/api/campaigns/${t.id}").json().get("message").asString())
        val lyra = t.dm.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == t.lyra }
        assertTrue(lyra.get("playerId").isNull)
    }

    @Test
    fun `rejoining from a new browser needs the DM again, and the old browser is signed out`() {
        val t = Table()
        val (oldLaptop, samId) = t.approvedPlayer("Sam")
        oldLaptop.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")

        val newLaptop = Browser()
        assertTrue(newLaptop.read("/api/join/${t.code}").get("players").any { it.get("name").asString() == "Sam" })
        newLaptop.post("/api/join/${t.code}", """{"returningPlayerId":"$samId"}""")
        assertEquals("PENDING", newLaptop.read("/api/campaigns/${t.id}").get("me").get("status").asString())
        assertEquals(401, oldLaptop.get("/api/campaigns/${t.id}").statusCode())

        t.dm.post("/api/campaigns/${t.id}/players/$samId/approve")
        assertEquals(t.lyra, newLaptop.read("/api/campaigns/${t.id}").get("me").get("characterId").asString()) // character kept
    }

    @Test
    fun `players set their own HP, nobody else's`() {
        val t = Table()
        val (sam, _) = t.approvedPlayer("Sam")
        sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")
        assertEquals(204, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/hp", """{"hp":20}""").statusCode())
        assertEquals(400, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/hp", """{"hp":99}""").statusCode())
        assertEquals(403, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.bram}/hp", """{"hp":1}""").statusCode())
        assertEquals(204, t.dm.call("PATCH", "/api/campaigns/${t.id}/characters/${t.bram}/hp", """{"hp":31}""").statusCode())
        val chars = t.dm.read("/api/campaigns/${t.id}").get("characters")
        assertEquals(20, chars.first { it.get("id").asString() == t.lyra }.get("hp").asInt())
        assertEquals(31, chars.first { it.get("id").asString() == t.bram }.get("hp").asInt())
    }

    @Test
    fun `D&D Beyond links - players link their own sheet, the DM any, and only real character links`() {
        val t = Table()
        val (sam, _) = t.approvedPlayer("Sam")
        sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")
        fun link(b: Browser, character: String, url: String?) =
            b.call("PATCH", "/api/campaigns/${t.id}/characters/$character/dndbeyond", if (url == null) "{}" else """{"url":"$url"}""")
        fun linkOf(character: String) = t.dm.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == character }.get("dndBeyondUrl")

        // Sam links Lyra's sheet; it's tidied to the standard form, and everyone in the campaign sees it.
        val r = link(sam, t.lyra, "dndbeyond.com/characters/987654321/builder")
        assertEquals(200, r.statusCode(), r.body())
        assertEquals("https://www.dndbeyond.com/characters/987654321", linkOf(t.lyra).asString())
        assertEquals("https://www.dndbeyond.com/characters/987654321",
            sam.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == t.lyra }.get("dndBeyondUrl").asString())

        // Not someone else's character, and nothing but a D&D Beyond character page.
        assertEquals(403, link(sam, t.bram, "https://www.dndbeyond.com/characters/1").statusCode())
        val bad = link(sam, t.lyra, "https://evil.example/characters/987654321")
        assertEquals(400, bad.statusCode())
        assertTrue(bad.body().contains("isn't a D&D Beyond character link"))
        assertEquals(401, Browser().call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/dndbeyond", "{}").statusCode())

        // The DM can set anyone's, and anyone allowed can remove it.
        assertEquals(200, link(t.dm, t.bram, "https://www.dndbeyond.com/characters/555").statusCode())
        assertEquals("https://www.dndbeyond.com/characters/555", linkOf(t.bram).asString())
        assertEquals(200, link(sam, t.lyra, null).statusCode())
        assertTrue(linkOf(t.lyra).isNull)
    }

    @Test
    fun `the tracker signs people in by cookie`() {
        val t = Table()
        val (sam, samId) = t.approvedPlayer("Sam")
        val pending = Browser().also { it.post("/api/join/${t.code}", """{"name":"Riley"}""") }
        val encounter = encounters.createEncounter(UUID.fromString(t.id), "Cookie test")
        encounterService.handle(
            encounter, Actor.Dm,
            Command.AddCombatant(Combatant(CombatantId("lyra"), "Lyra", Side.PARTY, Controller.Player(PlayerId(samId)), 15, 15, 27, 27)),
            null,
        )

        val forSam = sam.read("/api/encounters/$encounter/state")
        assertTrue(forSam.get("combatants").first().get("controlledByViewer").asBoolean())
        assertTrue(!forSam.get("viewerIsDm").asBoolean())
        assertTrue(t.dm.read("/api/encounters/$encounter/state").get("viewerIsDm").asBoolean())
        assertEquals(403, pending.get("/api/encounters/$encounter/state").statusCode())
        assertEquals(401, Browser().get("/api/encounters/$encounter/state").statusCode())
    }

    @Test
    fun `the DM signs in on another device with their DM sign-in link`() {
        val t = Table()
        val view = t.dm.read("/api/campaigns/${t.id}")
        assertEquals(false, view.get("dmLinkMade").asBoolean())
        assertEquals(1, view.get("dmDevices").asInt())

        // Only the DM makes the link.
        val stranger = Browser()
        assertEquals(403, stranger.post("/api/campaigns/${t.id}/dm-link").statusCode())
        val code = t.dm.post("/api/campaigns/${t.id}/dm-link").json().get("code").asString()
        assertTrue(t.dm.read("/api/campaigns/${t.id}").get("dmLinkMade").asBoolean())

        // A second laptop opens it and is the DM, alongside the first.
        val laptop = Browser()
        assertEquals("Tuesday Group", laptop.read("/api/dm-sign-in/$code").get("campaignName").asString())
        assertEquals(t.id, laptop.post("/api/dm-sign-in/$code").json().get("campaignId").asString())
        assertEquals("DM", laptop.read("/api/campaigns/${t.id}").get("role").asString())
        assertEquals("DM", t.dm.read("/api/campaigns/${t.id}").get("role").asString())
        assertEquals(2, t.dm.read("/api/campaigns/${t.id}").get("dmDevices").asInt())
        assertTrue(laptop.read("/api/me/campaigns").any { it.get("id").asString() == t.id && it.get("role").asString() == "DM" })
        // Opening it again on the same browser doesn't add another device.
        laptop.post("/api/dm-sign-in/$code")
        assertEquals(2, t.dm.read("/api/campaigns/${t.id}").get("dmDevices").asInt())

        // A new link replaces the old one; devices already signed in stay in.
        val newCode = t.dm.post("/api/campaigns/${t.id}/dm-link").json().get("code").asString()
        assertEquals(404, Browser().get("/api/dm-sign-in/$code").statusCode())
        assertEquals(404, Browser().post("/api/dm-sign-in/$code").statusCode())
        assertEquals("DM", laptop.read("/api/campaigns/${t.id}").get("role").asString())

        // The laptop signs out every other device: the first browser loses DM access.
        assertEquals(1, laptop.post("/api/campaigns/${t.id}/dm-devices/sign-out-others").json().get("signedOut").asInt())
        assertEquals(401, t.dm.get("/api/campaigns/${t.id}").statusCode())
        assertEquals("DM", laptop.read("/api/campaigns/${t.id}").get("role").asString())
        // ...and gets back in with the current link.
        t.dm.post("/api/dm-sign-in/$newCode")
        assertEquals("DM", t.dm.read("/api/campaigns/${t.id}").get("role").asString())
    }

    @Test
    fun `handing the campaign to another DM, then joining it as a player`() {
        val t = Table()
        // The person who set it up hands it over: the real DM signs in with the link and signs the others out.
        val code = t.dm.post("/api/campaigns/${t.id}/dm-link").json().get("code").asString()
        val realDm = Browser()
        realDm.post("/api/dm-sign-in/$code")
        assertEquals(1, realDm.post("/api/campaigns/${t.id}/dm-devices/sign-out-others").json().get("signedOut").asInt())
        realDm.post("/api/campaigns/${t.id}/dm-link") // and makes a fresh link only they have

        // The old laptop is no longer the DM, and joins like any player.
        assertEquals(401, t.dm.get("/api/campaigns/${t.id}").statusCode())
        val me = t.dm.post("/api/join/${t.code}", """{"name":"Shawn"}""").json().get("playerId").asString()
        assertEquals(204, realDm.post("/api/campaigns/${t.id}/players/$me/approve").statusCode())
        val view = t.dm.read("/api/campaigns/${t.id}")
        assertEquals("PLAYER", view.get("role").asString())
        assertTrue(t.dm.read("/api/me/campaigns").none { it.get("role").asString() == "DM" })
        assertTrue(t.dm.read("/api/me/campaigns").any { it.get("id").asString() == t.id && it.get("role").asString() == "PLAYER" })
    }

    @Test
    fun `the home page lists this browser's campaigns`() {
        val t = Table()
        val (sam, _) = t.approvedPlayer("Sam")
        assertEquals("DM", t.dm.read("/api/me/campaigns").first { it.get("id").asString() == t.id }.get("role").asString())
        assertEquals("PLAYER", sam.read("/api/me/campaigns").single().get("role").asString())
        assertEquals(0, Browser().read("/api/me/campaigns").size())
        assertNull(sam.read("/api/campaigns/${t.id}").get("joinCode").takeUnless { it.isNull })
    }

    @Test
    fun `players pick a pickable NPC instead of a character, and secret NPCs stay secret`() {
        val t = Table()
        val npc = { body: String -> t.dm.post("/api/campaigns/${t.id}/npcs", body).also { assertEquals(201, it.statusCode(), it.body()) }.json().get("id").asString() }
        val spy = npc("""{"name":"Spy","ac":12,"maxHp":10,"pickable":true}""")
        val villain = npc("""{"name":"Villain","ac":18,"maxHp":90}""")
        val (sam, samId) = t.approvedPlayer("Sam")

        // Sam sees the pickable spy (no stats), never the villain, and can't pick the villain even by id.
        val playable = sam.read("/api/campaigns/${t.id}").get("playableNpcs")
        assertEquals(listOf("Spy"), playable.toList().map { it.get("name").asString() })
        assertTrue(playable[0].get("hp").isNull)
        assertEquals(404, sam.post("/api/campaigns/${t.id}/npcs/$villain/claim").statusCode())

        assertEquals(204, sam.post("/api/campaigns/${t.id}/npcs/$spy/claim").statusCode())
        val me = sam.read("/api/campaigns/${t.id}").get("me")
        assertEquals(spy, me.get("npcId").asString())
        assertTrue(me.get("characterId").isNull)
        // One seat each: no character on top, and nobody else gets the spy.
        assertEquals(409, sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim").statusCode())
        val (jordan, _) = t.approvedPlayer("Jordan")
        assertEquals(0, jordan.read("/api/campaigns/${t.id}").get("playableNpcs").size())
        assertEquals(409, jordan.post("/api/campaigns/${t.id}/npcs/$spy/claim").statusCode())
        assertEquals("Sam", t.dm.read("/api/campaigns/${t.id}").get("npcs").first { it.get("id").asString() == spy }.get("playerName").asString())

        // Its player sees its AC and HP only once the DM ticks "its player sees AC and HP"; then they may set its HP.
        assertEquals(403, sam.call("PATCH", "/api/campaigns/${t.id}/npcs/$spy/hp", """{"hp":4}""").statusCode())
        t.dm.call("PUT", "/api/campaigns/${t.id}/npcs/$spy", """{"name":"Spy","ac":12,"maxHp":10,"pickable":true,"playerSeesStats":true}""")
        assertEquals(10, sam.read("/api/campaigns/${t.id}").get("playableNpcs")[0].get("hp").asInt())
        assertEquals(204, sam.call("PATCH", "/api/campaigns/${t.id}/npcs/$spy/hp", """{"hp":4}""").statusCode())
        assertEquals(403, jordan.call("PATCH", "/api/campaigns/${t.id}/npcs/$spy/hp", """{"hp":1}""").statusCode())

        // Removing Sam frees the spy.
        t.dm.post("/api/campaigns/${t.id}/players/$samId/remove")
        assertEquals(listOf("Spy"), jordan.read("/api/campaigns/${t.id}").get("playableNpcs").toList().map { it.get("name").asString() })
        assertEquals(204, t.dm.post("/api/campaigns/${t.id}/npcs/$spy/unassign").statusCode())
    }

    @Test
    fun `switching needs the DM - a request, then approve or deny`() {
        val t = Table()
        val spy = t.dm.post("/api/campaigns/${t.id}/npcs", """{"name":"Spy","ac":12,"maxHp":10,"pickable":true}""").json().get("id").asString()
        val (sam, samId) = t.approvedPlayer("Sam")
        val ask = { b: Browser, kind: String, id: String -> b.post("/api/campaigns/${t.id}/switch-request", """{"kind":"$kind","targetId":"$id"}""").statusCode() }
        fun requests() = t.dm.read("/api/campaigns/${t.id}").get("switchRequests")

        assertEquals(400, ask(sam, "NPC", spy)) // nothing picked yet: just pick
        sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")
        assertEquals(400, ask(sam, "CHARACTER", t.lyra)) // already Lyra
        assertEquals(204, ask(sam, "CHARACTER", t.bram))
        assertEquals(204, ask(sam, "NPC", spy)) // replaces the request for Bram
        assertEquals(listOf("Spy"), requests().toList().map { it.get("targetName").asString() })
        assertEquals("Spy", sam.read("/api/campaigns/${t.id}").get("switchRequests")[0].get("targetName").asString())
        val first = requests()[0].get("id").asString()
        assertEquals(403, sam.post("/api/campaigns/${t.id}/switch-requests/$first/approve").statusCode())

        // Denied: nothing changes.
        assertEquals(204, t.dm.post("/api/campaigns/${t.id}/switch-requests/$first/deny").statusCode())
        assertEquals(0, requests().size())
        assertEquals(t.lyra, sam.read("/api/campaigns/${t.id}").get("me").get("characterId").asString())

        // Approved: Lyra is free again and Sam plays the spy.
        ask(sam, "NPC", spy)
        assertEquals(204, t.dm.post("/api/campaigns/${t.id}/switch-requests/${requests()[0].get("id").asString()}/approve").statusCode())
        val me = sam.read("/api/campaigns/${t.id}").get("me")
        assertEquals(spy, me.get("npcId").asString())
        assertTrue(me.get("characterId").isNull)
        assertTrue(t.dm.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == t.lyra }.get("playerId").isNull)

        // If the target is taken before the DM approves, the approval fails and Sam keeps the spy.
        ask(sam, "CHARACTER", t.bram)
        val (jordan, _) = t.approvedPlayer("Jordan")
        jordan.post("/api/campaigns/${t.id}/characters/${t.bram}/claim")
        assertEquals(409, t.dm.post("/api/campaigns/${t.id}/switch-requests/${requests()[0].get("id").asString()}/approve").statusCode())
        assertEquals(spy, sam.read("/api/campaigns/${t.id}").get("me").get("npcId").asString())
        assertEquals(409, ask(sam, "CHARACTER", t.bram)) // and a new request for someone taken is refused

        // A player can take their request back; removing a player clears theirs.
        ask(sam, "CHARACTER", t.lyra)
        assertEquals(204, sam.call("DELETE", "/api/campaigns/${t.id}/switch-request").statusCode())
        assertEquals(0, requests().size())
        ask(sam, "CHARACTER", t.lyra)
        t.dm.post("/api/campaigns/${t.id}/players/$samId/remove")
        assertEquals(0, requests().size())
    }

    @Test
    fun `players set their own AC and max HP, and only the DM sets exhaustion between fights`() {
        val t = Table()
        val (sam, _) = t.approvedPlayer("Sam")
        sam.post("/api/campaigns/${t.id}/characters/${t.lyra}/claim")
        assertEquals(204, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/stats", """{"ac":17,"maxHp":20}""").statusCode())
        val lyra = t.dm.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == t.lyra }
        assertEquals(listOf(17, 20, 20), listOf(lyra.get("ac").asInt(), lyra.get("maxHp").asInt(), lyra.get("hp").asInt())) // HP came down to the new max
        assertEquals(400, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/stats", """{"maxHp":0}""").statusCode())
        assertEquals(403, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.bram}/stats", """{"ac":1}""").statusCode())
        assertEquals(403, sam.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/exhaustion", """{"level":0}""").statusCode())
        assertEquals(400, t.dm.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/exhaustion", """{"level":7}""").statusCode())
        assertEquals(204, t.dm.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/exhaustion", """{"level":3}""").statusCode())
        assertEquals(3, sam.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == t.lyra }.get("exhaustion").asInt())

        // An NPC's player changes its stats only if the DM lets them see them.
        val spy = t.dm.post("/api/campaigns/${t.id}/npcs", """{"name":"Spy","ac":12,"maxHp":10,"pickable":true}""").json().get("id").asString()
        val (jo, _) = t.approvedPlayer("Jo")
        jo.post("/api/campaigns/${t.id}/npcs/$spy/claim")
        assertEquals(403, jo.call("PATCH", "/api/campaigns/${t.id}/npcs/$spy/stats", """{"ac":14}""").statusCode())
        t.dm.call("PUT", "/api/campaigns/${t.id}/npcs/$spy", """{"name":"Spy","ac":12,"maxHp":10,"pickable":true,"playerSeesStats":true}""")
        assertEquals(204, jo.call("PATCH", "/api/campaigns/${t.id}/npcs/$spy/stats", """{"ac":14}""").statusCode())
    }
}
