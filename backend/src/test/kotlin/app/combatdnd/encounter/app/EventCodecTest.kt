package app.combatdnd.encounter.app

import app.combatdnd.encounter.domain.AttackId
import app.combatdnd.encounter.domain.Combatant
import app.combatdnd.encounter.domain.CombatantId
import app.combatdnd.encounter.domain.Controller
import app.combatdnd.encounter.domain.Event
import app.combatdnd.encounter.domain.PlayerId
import app.combatdnd.encounter.domain.Side
import app.combatdnd.encounter.domain.Status
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals

class EventCodecTest {
    private val codec = EventCodec(JsonMapper.builder().addModule(KotlinModule.Builder().build()).build())

    @Test
    fun `every event type survives a round trip through JSON`() {
        val lyra = CombatantId("lyra")
        val events: List<Event> = listOf(
            Event.CombatantAdded(
                Combatant(lyra, "Lyra", Side.PARTY, Controller.Player(PlayerId("p1")), 15, 15, 22, 27, portraitKey = "img/l.webp"),
            ),
            Event.CombatantAdded(Combatant(CombatantId("boss"), "Goblin Boss", Side.ENEMY, Controller.Dm, 21, 15, 30, 30, hidden = true)),
            Event.CombatantAdded(Combatant(CombatantId("mira"), "Mira", Side.NPC, Controller.Dm, 12, 14, 20, 24, statsVisible = true)),
            Event.AttackLogged(AttackId("a1"), 3, lyra, CombatantId("boss"), hit = true, damage = 9),
            Event.AttackEdited(AttackId("a1"), hit = false, damage = 0),
            Event.AttackDeleted(AttackId("a1")),
            Event.TurnChanged(lyra, 3),
            Event.CombatantRemoved(lyra),
            Event.CombatantRevealed(lyra),
            Event.DefeatedSet(lyra, true),
            Event.CombatantEdited(lyra, "Lyra the Bold", null, 16, null, 20, null),
            Event.CombatantEdited(CombatantId("mira"), null, null, null, null, null, null, statsVisible = false),
            Event.Reordered(listOf(lyra, CombatantId("boss"))),
            Event.InitiativeRolled(lyra, 14),
            Event.InitiativesSet(mapOf(lyra to 15, CombatantId("boss") to 21)),
            Event.StatusSet(lyra, Status.EXHAUSTION, 2),
            Event.StatusSet(lyra, Status.ADVANTAGE_NEXT_ATTACK, 0, used = true),
            Event.StatusRequested("s1", lyra, Status.INVISIBLE, 1, PlayerId("p1"), 1_700_000_010_000),
            Event.StatusRequestAnswered("s1", allowed = true, timedOut = true),
            Event.CombatantAdded(Combatant(CombatantId("vex"), "Vex", Side.ENEMY, Controller.Dm, 10, 16, 40, 40, statuses = mapOf(Status.PRONE to 1, Status.EXHAUSTION to 3))),
        )
        val covered = events.map { it::class }.toSet()
        assertEquals(Event::class.sealedSubclasses.toSet(), covered, "add new event types to this test")
        events.forEach { e -> assertEquals(e, codec.decode(codec.typeOf(e), codec.encode(e))) }
    }

    @Test
    fun `fights saved before NPCs existed still load`() {
        // Stored before Combatant.statsVisible and CombatantEdited.statsVisible were added.
        val added = codec.decode(
            "CombatantAdded",
            """{"combatant":{"id":"boss","name":"Goblin Boss","side":"ENEMY","controller":{"kind":"dm"},"initiative":21,"ac":15,"hp":30,"maxHp":30,"portraitKey":null,"hidden":false,"defeated":false}}""",
        ) as Event.CombatantAdded
        assertEquals(false, added.combatant.statsVisible)
        assertEquals(false, added.combatant.playerSeesStats) // added later still: an old fight reveals nothing
        assertEquals(emptyMap(), added.combatant.statuses) // and has no statuses
        val edited = codec.decode(
            "CombatantEdited",
            """{"id":"boss","name":null,"portraitKey":null,"initiative":null,"ac":null,"hp":12,"maxHp":null}""",
        ) as Event.CombatantEdited
        assertEquals(null, edited.statsVisible)
        assertEquals(12, edited.hp)
    }

    @Test
    fun `ids are stored as plain strings`() {
        val json = codec.encode(Event.TurnChanged(CombatantId("lyra"), 3))
        assertEquals("""{"currentId":"lyra","round":3}""", json)
    }
}
