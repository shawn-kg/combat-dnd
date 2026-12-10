package app.combatdnd.encounter.prep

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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An encounter from prep to the end of the fight, over real HTTP with each browser keeping its own cookies.
 * Needs Postgres, so it only runs with RUN_DB_TESTS=true (CI provides one).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["combat.join-limit=1000", "combat.status-countdown-ms=400"])
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "RUN_DB_TESTS", matches = "true")
class EncounterLifecycleApiTest(@Autowired private val env: Environment, @Autowired private val json: ObjectMapper) {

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

        fun post(path: String, body: String? = null) = call("POST", path, body)
        fun read(path: String): JsonNode = call("GET", path).also { assertEquals(200, it.statusCode(), it.body()) }.let { json.readTree(it.body()) }
        fun ok(method: String, path: String, body: String? = null): JsonNode? =
            call(method, path, body).also { assertTrue(it.statusCode() in 200..299, "$method $path -> ${it.statusCode()} ${it.body()}") }
                .body().takeIf { it.isNotBlank() }?.let { s -> json.readTree(s) as JsonNode }
    }

    private inner class Table {
        val dm = Browser()
        val id: String = dm.ok("POST", "/api/campaigns", """{"name":"Tuesday Group"}""")!!.get("id").asString()
        val code: String = dm.read("/api/campaigns/$id").get("joinCode").asString()
        val lyra = dm.ok("POST", "/api/campaigns/$id/characters", """{"name":"Lyra","ac":15,"maxHp":27}""")!!.get("id").asString()
        val bram = dm.ok("POST", "/api/campaigns/$id/characters", """{"name":"Bram","ac":16,"maxHp":31,"hp":19}""")!!.get("id").asString()
        val goblin = dm.ok("POST", "/api/campaigns/$id/monster-templates", """{"name":"Goblin","ac":13,"maxHp":7}""")!!.get("id").asString()
        val boss = dm.ok("POST", "/api/campaigns/$id/monster-templates", """{"name":"Goblin Boss","ac":15,"maxHp":30}""")!!.get("id").asString()

        /** A player who joined, was let in, and chose Lyra. */
        val player = Browser().also { b ->
            val pid = b.ok("POST", "/api/join/$code", """{"name":"Sam"}""")!!.get("playerId").asString()
            dm.ok("POST", "/api/campaigns/$id/players/$pid/approve")
            b.ok("POST", "/api/campaigns/$id/characters/$lyra/claim")
        }
    }

    private fun JsonNode.combatant(name: String): JsonNode = get("combatants").first { it.get("name").asString() == name }

    @Test
    fun `prepare, start, roll initiative, fight, and end with HP carried over`() {
        val t = Table()
        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Ambush"}""")!!.get("id").asString()

        // Players don't see encounters that are still being prepared.
        assertEquals(0, t.player.read("/api/campaigns/${t.id}").get("encounters").size())
        assertEquals("PREPARING", t.dm.read("/api/campaigns/${t.id}").get("encounters")[0].get("status").asString())

        // Bram isn't playing tonight; two goblins (one hidden) and the boss.
        t.dm.ok(
            "PUT", "/api/encounters/$enc/prep",
            """{"name":"Road ambush","party":[{"characterId":"${t.bram}","included":false}],
               "enemies":[{"templateId":"${t.goblin}","count":2},{"templateId":"${t.boss}","count":1,"hidden":true}]}""",
        )
        val prep = t.dm.read("/api/encounters/$enc/prep")
        assertEquals("Road ambush", prep.get("name").asString())
        assertEquals(listOf(true, false), listOf(t.lyra, t.bram).map { c -> prep.get("party").first { it.get("characterId").asString() == c }.get("included").asBoolean() })
        assertEquals(listOf(2, 1), prep.get("enemies").toList().map { it.get("count").asInt() })

        // Only the DM preps and starts.
        assertEquals(403, t.player.call("GET", "/api/encounters/$enc/prep").statusCode())
        assertEquals(403, t.player.post("/api/encounters/$enc/start").statusCode())
        assertEquals(400, t.dm.post("/api/encounters/$enc/commands", """{"type":"NextTurn"}""").statusCode())

        t.dm.ok("POST", "/api/encounters/$enc/start")
        val rolling = t.dm.read("/api/encounters/$enc/state")
        assertEquals("ROLLING_INITIATIVE", rolling.get("status").asString())
        assertEquals(setOf("Lyra", "Goblin 1", "Goblin 2", "Goblin Boss"), rolling.get("combatants").toList().map { it.get("name").asString() }.toSet())
        assertTrue(rolling.combatant("Goblin Boss").get("hidden").asBoolean())
        assertEquals(409, t.dm.call("PUT", "/api/encounters/$enc/prep", """{"name":"x"}""").statusCode())
        assertEquals(400, t.dm.post("/api/encounters/$enc/undo").statusCode(), "undo can't take the roster back off")

        // The player now sees the fight on the campaign page, and their own character on the tracker.
        assertEquals(enc, t.player.read("/api/campaigns/${t.id}").get("encounters")[0].get("id").asString())
        assertTrue(t.player.read("/api/encounters/$enc/state").combatant("Lyra").get("controlledByViewer").asBoolean())

        val ids = rolling.get("combatants").associate { it.get("name").asString() to it.get("id").asString() }
        // The player rolls for Lyra; it shows up on the DM's screen. They can't roll for anyone else.
        t.player.ok("POST", "/api/encounters/$enc/commands", """{"type":"RollInitiative","id":"${t.lyra}","initiative":17}""")
        assertEquals(17, t.dm.read("/api/encounters/$enc/state").combatant("Lyra").get("initiative").asInt())
        assertEquals(403, t.player.post("/api/encounters/$enc/commands", """{"type":"RollInitiative","id":"${ids["Goblin 1"]}","initiative":1}""").statusCode())
        val inits = mapOf("Goblin 1" to 12, "Goblin 2" to 20, "Goblin Boss" to 5)
        val body = inits.entries.joinToString(",", "{\"type\":\"SetInitiatives\",\"initiatives\":{", "}}") { "\"${ids[it.key]}\":${it.value}" }
        t.dm.ok("POST", "/api/encounters/$enc/commands", body)
        assertEquals(
            listOf("Goblin 2", "Lyra", "Goblin 1", "Goblin Boss"),
            t.dm.read("/api/encounters/$enc/state").get("combatants").toList().map { it.get("name").asString() },
        )

        t.dm.ok("POST", "/api/encounters/$enc/begin")
        val active = t.dm.read("/api/encounters/$enc/state")
        assertEquals("ACTIVE", active.get("status").asString())
        assertEquals(1, active.get("round").asInt())
        assertEquals(ids["Goblin 2"], active.get("currentId").asString())
        assertEquals(403, t.player.post("/api/encounters/$enc/commands", """{"type":"RollInitiative","id":"${t.lyra}","initiative":30}""").statusCode())

        // Goblin 2 hits Lyra for 5, then it's Lyra's turn.
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"${ids["Goblin 2"]}","targetId":"${t.lyra}","hit":true,"damage":5}""")
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"NextTurn"}""")
        t.player.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"${t.lyra}","targetId":"${ids["Goblin 1"]}","hit":true,"damage":7}""")

        assertEquals(403, t.player.post("/api/encounters/$enc/end").statusCode())
        t.dm.ok("POST", "/api/encounters/$enc/end")
        assertEquals("ENDED", t.dm.read("/api/encounters/$enc/state").get("status").asString())
        assertEquals(400, t.dm.post("/api/encounters/$enc/commands", """{"type":"NextTurn"}""").statusCode())

        // Lyra keeps her wounds; Bram, who sat out, is untouched.
        val chars = t.dm.read("/api/campaigns/${t.id}").get("characters").associate { it.get("name").asString() to it.get("hp").asInt() }
        assertEquals(mapOf("Lyra" to 22, "Bram" to 19), chars)
        assertEquals(0, t.player.read("/api/campaigns/${t.id}").get("encounters").size())
    }

    @Test
    fun `a late arrival joins mid-fight, run by their player, and their HP is saved at the end`() {
        val t = Table()
        // Ana plays Bram, who wasn't in the roster when the fight started.
        val ana = Browser()
        val anaId = ana.ok("POST", "/api/join/${t.code}", """{"name":"Ana"}""")!!.get("playerId").asString()
        t.dm.ok("POST", "/api/campaigns/${t.id}/players/$anaId/approve")
        ana.ok("POST", "/api/campaigns/${t.id}/characters/${t.bram}/claim")

        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Late"}""")!!.get("id").asString()
        t.dm.ok(
            "PUT", "/api/encounters/$enc/prep",
            """{"name":"Late","party":[{"characterId":"${t.bram}","included":false}],"enemies":[{"templateId":"${t.goblin}","count":1}]}""",
        )
        t.dm.ok("POST", "/api/encounters/$enc/start")
        val goblin = t.dm.read("/api/encounters/$enc/state").combatant("Goblin").get("id").asString()
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetInitiatives","initiatives":{"${t.lyra}":15,"$goblin":10}}""")
        t.dm.ok("POST", "/api/encounters/$enc/begin")

        // Bram arrives with his saved HP (19/31) and initiative 12: between Lyra and the goblin.
        t.dm.ok(
            "POST", "/api/encounters/$enc/commands",
            """{"type":"AddCombatant","id":"${t.bram}","name":"Bram","side":"PARTY","playerId":"$anaId",
               "initiative":12,"ac":16,"hp":19,"maxHp":31}""",
        )
        val state = t.dm.read("/api/encounters/$enc/state")
        assertEquals(listOf("Lyra", "Bram", "Goblin"), state.get("combatants").toList().map { it.get("name").asString() })
        assertTrue(ana.read("/api/encounters/$enc/state").combatant("Bram").get("controlledByViewer").asBoolean())
        // Only the DM brings people in, and the same character can't be added twice.
        assertEquals(403, ana.post("/api/encounters/$enc/commands", """{"type":"AddCombatant","id":"x","name":"X","side":"PARTY","initiative":1,"ac":1,"hp":1,"maxHp":1}""").statusCode())
        assertEquals(400, t.dm.post("/api/encounters/$enc/commands", """{"type":"AddCombatant","id":"${t.bram}","name":"Bram","side":"PARTY","initiative":1,"ac":16,"hp":19,"maxHp":31}""").statusCode())

        // Lyra's turn ends, Bram's turn: Ana logs his attack. Then the goblin hits Bram for 4.
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"NextTurn"}""")
        ana.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"${t.bram}","targetId":"$goblin","hit":true,"damage":3}""")
        ana.ok("POST", "/api/encounters/$enc/commands", """{"type":"NextTurn"}""")
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"$goblin","targetId":"${t.bram}","hit":true,"damage":4}""")

        t.dm.ok("POST", "/api/encounters/$enc/end")
        val bram = t.dm.read("/api/campaigns/${t.id}").get("characters").first { it.get("name").asString() == "Bram" }
        assertEquals(15, bram.get("hp").asInt())
    }

    @Test
    fun `NPCs are the DM's alone to manage, in the fight with their stats hidden or shown, and their HP carries over`() {
        val t = Table()
        // Only the DM manages NPCs, and players don't get the list (NPCs can be secret).
        assertEquals(403, t.player.post("/api/campaigns/${t.id}/npcs", """{"name":"Spy","ac":12,"maxHp":10}""").statusCode())
        val mira = t.dm.ok("POST", "/api/campaigns/${t.id}/npcs", """{"name":"Mira","ac":14,"maxHp":24,"hp":20}""")!!.get("id").asString()
        val spy = t.dm.ok("POST", "/api/campaigns/${t.id}/npcs", """{"name":"Spy","ac":12,"maxHp":10}""")!!.get("id").asString()
        assertEquals(listOf("Mira", "Spy"), t.dm.read("/api/campaigns/${t.id}").get("npcs").toList().map { it.get("name").asString() })
        assertEquals(0, t.player.read("/api/campaigns/${t.id}").get("npcs").size())
        assertEquals(400, t.dm.call("PUT", "/api/campaigns/${t.id}/npcs/$spy", """{"name":"Spy","ac":12,"maxHp":10,"hp":11}""").statusCode())

        // Mira is in this fight; the spy isn't. NPCs are opt-in.
        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Escort"}""")!!.get("id").asString()
        assertTrue(t.dm.read("/api/encounters/$enc/prep").get("npcs").none { it.get("included").asBoolean() })
        t.dm.ok("PUT", "/api/encounters/$enc/prep", """{"name":"Escort","npcs":[{"npcId":"$mira"}],"enemies":[{"templateId":"${t.goblin}","count":1}]}""")
        val prep = t.dm.read("/api/encounters/$enc/prep").get("npcs")
        assertEquals(listOf(true, false), listOf(mira, spy).map { id -> prep.first { it.get("npcId").asString() == id }.get("included").asBoolean() })
        t.dm.ok("POST", "/api/encounters/$enc/start")

        val dmView = t.dm.read("/api/encounters/$enc/state")
        assertEquals(setOf("Lyra", "Bram", "Mira", "Goblin"), dmView.get("combatants").toList().map { it.get("name").asString() }.toSet())
        assertEquals("NPC", dmView.combatant("Mira").get("side").asString())
        assertEquals(20, dmView.combatant("Mira").get("hp").asInt())
        // Players see Mira, but not her AC or HP...
        val seen = t.player.read("/api/encounters/$enc/state").combatant("Mira")
        assertTrue(seen.get("hp").isNull)
        assertTrue(seen.get("ac").isNull)
        // ...until the DM shows them. Players can't do that themselves.
        val edit = """{"type":"EditCombatant","id":"$mira","statsVisible":true}"""
        assertEquals(403, t.player.post("/api/encounters/$enc/commands", edit).statusCode())
        t.dm.ok("POST", "/api/encounters/$enc/commands", edit)
        assertEquals(20, t.player.read("/api/encounters/$enc/state").combatant("Mira").get("hp").asInt())

        // The goblin wounds Mira; at the end of the fight her HP is saved.
        val goblin = dmView.combatant("Goblin").get("id").asString()
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetInitiatives","initiatives":{"$goblin":20}}""")
        t.dm.ok("POST", "/api/encounters/$enc/begin")
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"$goblin","targetId":"$mira","hit":true,"damage":6}""")
        t.dm.ok("POST", "/api/encounters/$enc/end")
        val npcs = t.dm.read("/api/campaigns/${t.id}").get("npcs").toList().associate { it.get("name").asString() to it.get("hp").asInt() }
        assertEquals(mapOf("Mira" to 14, "Spy" to 10), npcs)

        // Deleting an NPC removes it from saved encounters too.
        t.dm.ok("DELETE", "/api/campaigns/${t.id}/npcs/$mira")
        assertEquals(1, t.dm.read("/api/campaigns/${t.id}").get("npcs").size())
    }

    @Test
    fun `the DM downloads a transcript, players can't, and there's none before the fight starts`() {
        val t = Table()
        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Road ambush"}""")!!.get("id").asString()
        t.dm.ok("PUT", "/api/encounters/$enc/prep", """{"name":"Road ambush","party":[{"characterId":"${t.bram}","included":false}],"enemies":[{"templateId":"${t.goblin}","count":1}]}""")
        assertEquals(409, t.dm.call("GET", "/api/encounters/$enc/transcript").statusCode())
        t.dm.ok("POST", "/api/encounters/$enc/start")
        val goblin = t.dm.read("/api/encounters/$enc/state").combatant("Goblin").get("id").asString()
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetInitiatives","initiatives":{"${t.lyra}":15,"$goblin":10}}""")
        t.dm.ok("POST", "/api/encounters/$enc/begin")
        t.player.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"${t.lyra}","targetId":"$goblin","hit":true,"damage":9}""")

        // Totals on the tracker: as logged (9, though the goblin had 7).
        val lyraRow = t.player.read("/api/encounters/$enc/state").combatant("Lyra")
        assertEquals(9, lyraRow.get("totals").get("dealt").asInt())
        assertEquals(9, t.dm.read("/api/encounters/$enc/state").combatant("Goblin").get("totals").get("taken").asInt())

        assertEquals(403, t.player.call("GET", "/api/encounters/$enc/transcript").statusCode())
        val md = t.dm.call("GET", "/api/encounters/$enc/transcript?format=md")
        assertEquals(200, md.statusCode(), md.body())
        assertTrue(md.headers().firstValue("Content-Disposition").get().contains("Road-ambush-transcript.md"))
        assertTrue(md.body().contains("Lyra → Goblin: hit, 9 damage (Goblin 0/7)"), md.body())
        assertTrue(md.body().contains("in progress (so far)"), md.body())
        val csv = t.dm.call("GET", "/api/encounters/$enc/transcript?format=csv")
        assertEquals(listOf("round,attacker,target,result,damage,target_hp_after,target_max_hp,corrected", "1,Lyra,Goblin,hit,9,0,7,no"), csv.body().trim().lines())
        assertEquals(400, t.dm.call("GET", "/api/encounters/$enc/transcript?format=pdf").statusCode())

        t.dm.ok("POST", "/api/encounters/$enc/end")
        assertTrue(t.dm.call("GET", "/api/encounters/$enc/transcript").body().contains(" · over"))
    }

    @Test
    fun `the DM deletes an encounter`() {
        val t = Table()
        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Spare"}""")!!.get("id").asString()
        assertEquals(403, t.player.call("DELETE", "/api/encounters/$enc").statusCode())
        t.dm.ok("DELETE", "/api/encounters/$enc")
        assertEquals(404, t.dm.call("GET", "/api/encounters/$enc/prep").statusCode())
        assertEquals(0, t.dm.read("/api/campaigns/${t.id}").get("encounters").size())
    }

    @Test
    fun `a player plays an NPC in the next fight - they run it, the party still can't see its stats`() {
        val t = Table()
        val spy = t.dm.ok("POST", "/api/campaigns/${t.id}/npcs", """{"name":"Spy","ac":12,"maxHp":10,"pickable":true,"playerSeesStats":true}""")!!.get("id").asString()
        val jordan = Browser().also { b ->
            val pid = b.ok("POST", "/api/join/${t.code}", """{"name":"Jordan"}""")!!.get("playerId").asString()
            t.dm.ok("POST", "/api/campaigns/${t.id}/players/$pid/approve")
            b.ok("POST", "/api/campaigns/${t.id}/npcs/$spy/claim")
        }
        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Heist"}""")!!.get("id").asString()
        t.dm.ok("PUT", "/api/encounters/$enc/prep", """{"name":"Heist","npcs":[{"npcId":"$spy"}],"enemies":[{"templateId":"${t.goblin}","count":1}]}""")
        t.dm.ok("POST", "/api/encounters/$enc/start")

        val mine = jordan.read("/api/encounters/$enc/state").combatant("Spy")
        assertTrue(mine.get("controlledByViewer").asBoolean())
        assertTrue(mine.get("runByPlayer").asBoolean())
        assertEquals(10, mine.get("hp").asInt()) // the DM lets its player see
        assertTrue(t.player.read("/api/encounters/$enc/state").combatant("Spy").get("hp").isNull) // Sam doesn't

        // Jordan rolls the spy's initiative and attacks on its turn.
        jordan.ok("POST", "/api/encounters/$enc/commands", """{"type":"RollInitiative","id":"$spy","initiative":25}""")
        val goblin = t.dm.read("/api/encounters/$enc/state").combatant("Goblin").get("id").asString()
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetInitiatives","initiatives":{"$spy":25,"$goblin":3}}""")
        t.dm.ok("POST", "/api/encounters/$enc/begin")
        assertEquals(spy, t.dm.read("/api/encounters/$enc/state").get("currentId").asString())
        jordan.ok("POST", "/api/encounters/$enc/commands", """{"type":"LogAttack","attackerId":"$spy","targetId":"$goblin","hit":true,"damage":3}""")
        assertEquals(4, t.dm.read("/api/encounters/$enc/state").combatant("Goblin").get("hp").asInt())
    }

    @Test
    fun `statuses - a request the DM doesn't answer is allowed when the countdown runs out, and exhaustion carries over`() {
        val t = Table()
        t.dm.call("PATCH", "/api/campaigns/${t.id}/characters/${t.lyra}/exhaustion", """{"level":1}""").also { assertEquals(204, it.statusCode()) }
        val enc = t.dm.ok("POST", "/api/campaigns/${t.id}/encounters", """{"name":"Ambush"}""")!!.get("id").asString()
        t.dm.ok("PUT", "/api/encounters/$enc/prep", """{"name":"Ambush","enemies":[{"templateId":"${t.goblin}","count":1}]}""")
        t.dm.ok("POST", "/api/encounters/$enc/start")
        fun lyra(b: Browser) = b.read("/api/encounters/$enc/state").combatant("Lyra")
        fun statuses(b: Browser) = lyra(b).get("statuses").toList().associate { it.get("status").asString() to it.get("level").asInt() }
        assertEquals(mapOf("EXHAUSTION" to 1), statuses(t.player)) // from the last fight

        // Sam asks for advantage: it waits, the DM sees the request, and it's allowed once the countdown (400 ms in tests) runs out.
        t.player.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetStatus","id":"${t.lyra}","status":"ADVANTAGE_NEXT_ATTACK"}""")
        assertEquals(mapOf("EXHAUSTION" to 1), statuses(t.player))
        val request = t.dm.read("/api/encounters/$enc/state").get("statusRequests").single()
        assertEquals("Advantage on next attack", request.get("label").asString())
        assertEquals("Lyra", request.get("combatantName").asString())
        val deadline = System.currentTimeMillis() + 5000
        while (statuses(t.player)["ADVANTAGE_NEXT_ATTACK"] == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertEquals(1, statuses(t.player)["ADVANTAGE_NEXT_ATTACK"])
        assertEquals(0, t.dm.read("/api/encounters/$enc/state").get("statusRequests").size())

        // Answered by the DM before time's up: that answer stands.
        t.player.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetStatus","id":"${t.lyra}","status":"INVISIBLE"}""")
        val id = t.dm.read("/api/encounters/$enc/state").get("statusRequests").single().get("id").asString()
        t.dm.ok("POST", "/api/encounters/$enc/commands", """{"type":"AnswerStatusRequest","requestId":"$id","allow":false}""")
        Thread.sleep(700)
        assertEquals(null, statuses(t.player)["INVISIBLE"])
        assertEquals(403, t.player.post("/api/encounters/$enc/commands", """{"type":"SetStatus","id":"${t.lyra}","status":"FLANKED"}""").statusCode())

        // Exhaustion goes up in the fight and is saved at the end; nothing else carries over.
        t.player.ok("POST", "/api/encounters/$enc/commands", """{"type":"SetStatus","id":"${t.lyra}","status":"EXHAUSTION","level":2}""")
        t.dm.ok("POST", "/api/encounters/$enc/end")
        assertEquals(2, t.dm.read("/api/campaigns/${t.id}").get("characters").first { it.get("id").asString() == t.lyra }.get("exhaustion").asInt())
        val transcript = t.dm.call("GET", "/api/encounters/$enc/transcript?format=md").body()
        assertTrue(transcript.contains("Allowed (the DM didn’t answer in time): Lyra gets advantage on next attack"), transcript)
        assertTrue(transcript.contains("The DM said no to Lyra’s invisible"), transcript)
    }
}
