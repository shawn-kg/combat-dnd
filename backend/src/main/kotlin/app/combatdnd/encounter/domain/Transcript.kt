package app.combatdnd.encounter.domain

/**
 * One line of a fight's story. `turn` lines start a turn; the rest sit under the turn they happened in.
 * `notes` are later changes to this line's attack (corrections, removal), kept beside it rather than
 * further down the story, e.g. "corrected in round 3: hit, 6 damage (Goblin 1 1/7)".
 */
data class TranscriptLine(val round: Int, val text: String, val turn: Boolean = false, val notes: List<String> = emptyList())

/** One attack as it finally stands (corrections applied, deleted ones gone), with the target's HP right after it. */
data class TranscriptAttack(
    val round: Int,
    val attacker: String,
    val target: String,
    val hit: Boolean,
    val damage: Int,
    val targetHp: Int,
    val targetMaxHp: Int,
    val corrected: Boolean,
)

data class Transcript(val lines: List<TranscriptLine>, val attacks: List<TranscriptAttack>, val final: EncounterState)

/**
 * Replays a fight's events (undone ones already left out) and writes down what each one did, in plain words,
 * with HP as it was at that moment. This is the history: an attack's line stays as it was logged, and any
 * later correction or removal is attached to it as a note (with the round it happened in and HP right after).
 * Setup before round 1 (adding combatants, rolling initiative) is summed up as the starting order.
 */
fun transcript(events: List<Event>): Transcript {
    var state = EncounterState(round = 0, order = emptyList(), currentId = null, combatants = emptyMap())
    val lines = mutableListOf<TranscriptLine>()
    val attacks = linkedMapOf<AttackId, TranscriptAttack>()
    val lineOf = mutableMapOf<AttackId, Int>() // where each attack's line is, so changes can be noted beside it
    fun note(id: AttackId, text: String) {
        val i = lineOf[id] ?: return
        lines[i] = lines[i].copy(notes = lines[i].notes + text)
    }

    for (event in events) {
        val before = state
        val after = evolve(before, event)
        val started = before.currentId != null || before.round > 0
        fun name(id: CombatantId) = before.combatants[id]?.name ?: after.combatants[id]?.name ?: "Someone"
        fun hpOf(s: EncounterState, id: CombatantId) = s.combatants[id]?.let { "${it.hp}/${it.maxHp}" } ?: "removed"
        fun line(text: String) = lines.add(TranscriptLine(after.round, text))

        when (event) {
            is Event.TurnChanged -> {
                if (!started) {
                    val order = after.order.map(after::combatant).joinToString(" · ") { c ->
                        val tags = listOfNotNull(c.side.takeIf { it != Side.PARTY }?.label(), "hidden".takeIf { c.hidden }).joinToString(", ")
                        "${c.name} ${c.initiative}" + if (tags.isEmpty()) "" else " ($tags)"
                    }
                    line("Initiative order: $order")
                }
                lines.add(TranscriptLine(event.round, "${name(event.currentId)}’s turn", turn = true))
            }

            is Event.AttackLogged -> {
                val target = after.combatant(event.targetId)
                line("${name(event.attackerId)} → ${target.name}: ${result(event.hit, event.damage)} (${target.name} ${hpOf(after, target.id)})")
                lineOf[event.id] = lines.lastIndex
                attacks[event.id] = TranscriptAttack(
                    event.round, name(event.attackerId), target.name, event.hit, event.damage, target.hp, target.maxHp, corrected = false,
                )
            }

            is Event.AttackEdited -> {
                val entry = before.attack(event.id)!!
                val t = name(entry.targetId)
                note(event.id, "corrected in round ${after.round}: ${result(event.hit, event.damage)} ($t ${hpOf(after, entry.targetId)})")
                attacks[event.id]?.let { a ->
                    val target = after.combatants[entry.targetId]
                    attacks[event.id] = a.copy(
                        hit = event.hit, damage = event.damage, corrected = true,
                        targetHp = target?.hp ?: a.targetHp, targetMaxHp = target?.maxHp ?: a.targetMaxHp,
                    )
                }
            }

            is Event.AttackDeleted -> {
                note(event.id, "removed in round ${after.round}")
                attacks.remove(event.id)
            }

            is Event.CombatantAdded -> if (started) {
                val c = event.combatant
                line("${c.name} joined the fight (${c.side.label()}, initiative ${c.initiative}${if (c.hidden) ", hidden" else ""})")
            }

            is Event.CombatantRemoved -> if (started) line("${name(event.id)} left the fight")
            is Event.CombatantRevealed -> if (started) line("${name(event.id)} revealed to players")
            is Event.DefeatedSet -> if (started) line(if (event.defeated) "${name(event.id)} defeated" else "${name(event.id)} back in the fight")

            is Event.CombatantEdited -> if (started) {
                val old = before.combatant(event.id)
                val new = after.combatant(event.id)
                if (new.name != old.name) line("${old.name} renamed to ${new.name}")
                if (new.hp != old.hp || new.maxHp != old.maxHp) line("${new.name}’s HP set to ${new.hp}/${new.maxHp} (was ${old.hp}/${old.maxHp})")
                if (new.ac != old.ac) line("${new.name}’s AC set to ${new.ac} (was ${old.ac})")
                if (new.initiative != old.initiative) line("${new.name} moved to initiative ${new.initiative}")
                if (new.statsVisible != old.statsVisible) {
                    line(if (new.statsVisible) "${new.name}’s AC and HP shown to players" else "${new.name}’s AC and HP hidden from players")
                }
            }

            is Event.Reordered -> if (started) line("Turn order changed")
            is Event.InitiativeRolled, is Event.InitiativesSet -> if (started) line("Initiative changed")

            is Event.StatusSet -> when {
                event.used -> note(after.attacks.last().id, "${name(event.id)} used ${event.status.label.lowercase()}")
                else -> line(statusLine(name(event.id), event.status, event.level))
            }
            is Event.StatusRequested ->
                line("${name(event.id)}’s player asked: ${statusLine(name(event.id), event.status, event.level)}")
            is Event.StatusRequestAnswered -> {
                val r = before.statusRequest(event.requestId)!!
                line(
                    when {
                        event.timedOut -> "Allowed (the DM didn’t answer in time): ${statusLine(name(r.combatantId), r.status, r.level)}"
                        event.allowed -> "The DM allowed it: ${statusLine(name(r.combatantId), r.status, r.level)}"
                        else -> "The DM said no to ${name(r.combatantId)}’s ${r.status.label.lowercase()}"
                    },
                )
            }
        }
        state = after
    }
    return Transcript(lines, attacks.values.toList(), state)
}

private fun statusLine(who: String, status: Status, level: Int) = when {
    status.maxLevel > 1 -> "$who’s ${status.label.lowercase()} set to $level"
    level == 0 -> "$who no longer has ${status.label.lowercase()}"
    else -> "$who gets ${status.label.lowercase()}"
}

private fun result(hit: Boolean, damage: Int) = if (hit) "hit, $damage damage" else "miss"

fun Side.label() = when (this) {
    Side.PARTY -> "party"
    Side.ENEMY -> "enemy"
    Side.NPC -> "NPC"
}
