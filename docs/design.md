# Combat D&D Design Doc

> Snapshot of the living design doc as of 2026-11-22 (prep, initiative and per-attack last turn added). The editable version, with comments, is at
> https://claude.ai/artifact/EvjGJzwvnNzExE1oMbCCAH. Update this file when the design changes.

## Overview

Combat D&D is a live initiative tracker for our remote group: one DM and about 8 players, each on their own laptop. It works like D&D Beyond's encounter tracker. Each combatant is one row with a portrait, initiative, AC, HP out of max, and what happened on their last turn (hit or miss, and damage).

- **The DM runs it** and can edit everything: combatants, portraits, initiative, AC, HP, and any logged turn.
- **Players see the tracker** and log their own turns: target, hit or miss, damage. The DM can correct any entry.
- **Players see less than the DM.** Enemy HP and AC stay hidden, and so do enemies the DM hasn't revealed.
- **Characters carry over** between sessions, and the DM can prepare encounters ahead of time.

Players roll physical dice and type in totals. The app never rolls for anyone.

This replaces an earlier, much larger design with a full attack flow, reactions, conditions and turn planning. That design is in the doc's version history and in this file's git history.

## Principles

1. **The DM can edit everything.** Any number, any portrait, any logged turn. Nothing a player enters is final until the DM leaves it alone.
2. **Players see only what they should, enforced on the server.** Players never receive enemy HP, AC or hidden enemies. The server builds a filtered view for each viewer, so nothing is hidden only in the UI.
3. **Every change is an event.** Changes go into an event log. Undo and the last-turn summaries come from it.
4. **Keep it a tracker.** The app records what happened. It doesn't model action economy, conditions or reactions; the table handles those.

## Scope

| Area | Version 1 | Later |
| --- | --- | --- |
| Campaign | Join link, DM approves players, each player picks a character (or an NPC the DM allows); switching needs the DM | Real accounts |
| Characters | Created by the DM: name, portrait, AC, max HP, current HP; HP carries over | Players editing their own sheet |
| Monsters | Templates with name, portrait, AC, max HP | Import from the free 5e SRD |
| Encounters | Prep ahead, add enemies from templates, hidden enemies, reveal | |
| Combat | Initiative order, current turn, next and previous turn, round counter | |
| Turns | Log attacks (target, hit or miss, damage); damage comes off the target's HP; last-turn summary per row | Healing entries, multi-target spells |
| DM | Edit any field or log entry, undo, reorder, add, remove, reveal | |

Removed from the earlier design: the DM-confirmed attack flow, reactions, send back, advantage and natural 20 toggles, action and bonus tracking, conditions, hints and turn planning.

## User flows

### Joining and choosing a character

1. The DM creates the campaign and its characters, then shares the join link (e.g. `/join/K7QX2`).
2. A player opens the link, types their name and waits in a lobby.
3. The DM approves them.
4. The player picks their character from the ones nobody has claimed yet, or an NPC the DM has marked pickable. The first pick is theirs to make; from then on that character is theirs, and their row shows a "You" tag. To play someone else they press **Switch…** and ask; the DM approves or denies on the Players card. A fight already under way keeps who they were; the switch shows from the next fight.
5. On a new laptop, the player opens the link, picks "I'm returning as…", and the DM approves again. Their character comes with them.

The DM can unassign a character (if someone picked the wrong one), remove a player, or regenerate the join code.

**The DM on other devices:** the DM makes a **DM sign-in link** on the campaign page (shown once; only its hash is stored) and saves it somewhere private. Opening it on any browser signs that browser in as the DM, alongside the others, which also covers a DM who cleared their cookies. Making a new link stops the old one working; **Sign out other devices** signs out every DM browser but the current one.

### Portraits

The DM uploads a picture for each character and monster template. It's cropped to a square and shown as a circle. Without a picture, the row shows the name's initials on a party or enemy colored background.

### Prep before the session

Everything the DM sets up is saved, so starting a fight takes seconds.

- **Party:** the characters persist between sessions. The DM adds characters (each shows "Not claimed yet" until a player picks it) and sets their portrait, AC and max HP. HP carries over from the last fight, and each player can set their own current HP at any time, between fights after a rest or during one, so the DM doesn't have to.
- **Saved encounters:** the DM can keep several ready, for example "Goblin Ambush" and "Wolves at the Bridge". Each one lists which party members are in it (untick anyone who isn't playing tonight) and its enemies from templates, with a count and a hidden option ("Goblin × 2", "Goblin Archer × 1, hidden").
- **NPCs:** the DM's other people, neither party nor monsters (a guide, a rival, a hireling). Saved per campaign with portrait, AC and HP, which carries over between fights like a character's. Each has a **Players see AC and HP** setting (off by default, changeable mid-fight from the ⋯ menu). Players never see the NPC list itself. NPCs are opt-in per encounter, can start hidden, and can be added mid-fight with **+ Add → NPC**. On the tracker they're purple, between the party's teal and the enemies' red, and the DM runs them, unless a player plays one.
- **Playing an NPC:** for a session where the DM wants a player to run an NPC, the DM ticks **Players can pick** on it (off by default). A player then picks it *instead of* their character (one seat per player). Its player sees its AC and HP only if the DM also ticks **Its player sees AC and HP**, a separate setting, off by default; the rest of the party still goes by **Players see AC and HP**. If it starts hidden, its player still sees it (marked "Hidden from the party"). Players only ever see the NPCs they may pick and the one they play, never the rest of the list.
- **Statuses:** the 5e conditions (blinded, charmed, deafened, exhaustion 1–6, frightened, grappled, incapacitated, invisible, paralyzed, petrified, poisoned, prone, restrained, stunned, unconscious) plus advantage/disadvantage on next attack, advantage/disadvantage on saving throws, concentrating, hasted and flanked. They show as chips on each row; everyone sees the statuses of everyone they can see. The DM sets any status on anyone (**+ Status**). A player sets them on combatants they control: a change that hurts them, or concentrating, applies at once; a change that helps them (adding advantage, invisible or hasted, or taking off or lowering a bad one) becomes a request. The DM sees it with a 10-second countdown and Allow / Deny; if the DM doesn't answer, the server allows it. Flanked is the DM's only, since it depends on where everyone stands. "On next attack" statuses are used up by the next attack logged. When logging an attack, the panel lists what the attacker's and target's statuses mean (advantage, disadvantage, automatic crits within 5 feet) and the concentration save DC on a hit; nothing is applied automatically. Exhaustion carries over between fights like HP (the DM changes it on the campaign page between fights); every other status ends with the fight. Statuses, requests and answers are events, so undo and the transcript cover them.
- **Players' own stats:** a player sets their character's HP, AC and max HP on the campaign page and on the tracker (their NPC's too, if they may see its stats). Name, initiative and visibility stay with the DM.
- **D&D Beyond links:** each character can link to its D&D Beyond sheet (set by the DM, or by the player for their own). Only D&D Beyond character pages are accepted, stored as `https://www.dndbeyond.com/characters/<id>`. The tracker shows a **D&D Beyond ↗** link on party rows (**Sheet ↗** in the compact layout) that opens the sheet in a new tab. Nothing is ever fetched from D&D Beyond: it has no public API, and its terms restrict automated access. Players also get a one-time tip in the tracker about keeping it beside D&D Beyond and matching their HP.
- Changes save automatically. Nothing needs to be re-entered at the table.

### Starting combat

1. The DM opens a saved encounter and presses **Start combat**. The roster becomes a list of combatants; repeated enemies are numbered (Goblin 1, Goblin 2).
2. **Initiative:** each player can send their own roll from the "Rolling initiative" screen; it appears on the DM's screen as it comes in. The DM types the rest (and can type over any roll), presses **Sort by initiative**, and uses the up and down arrows to break ties. Once round 1 begins, only the DM can change initiative.
3. **Begin round 1** puts the list in that order and highlights the first combatant who isn't hidden.

### Running combat

1. The current turn's row is highlighted for everyone. **Next turn** and **Previous turn** move it; the round counts up on wrap-around.
2. During the fight the DM can add enemies or a party member who arrives late (with their saved HP, run by their player), reveal hidden ones, remove or mark defeated, and edit any field inline.
3. **End combat** writes the party's HP back to their characters and closes the fight for everyone. Players get a Join the fight banner on the campaign page once a fight starts.

### Damage totals, the summary and transcripts

- **Fight totals:** each row shows "Fight: dealt 34 · taken 12". Damage counts as logged (a 12-damage hit on a 7 HP goblin counts 12 both ways). Players' totals only count attacks they can see, so they can't reveal a hidden combatant.
- **Summary:** when the fight ends, everyone sees a table: dealt, taken, hits, misses, biggest hit, and how each combatant ended (players still see "—" for enemy HP).
- **Transcript (DM only):** download from the tracker, the summary, or next to the encounter on the campaign page. Markdown (round by round, with HP at each moment, then the summary) or CSV (one row per attack). The server builds it by replaying the fight's events, so corrections and HP changes are in the record; undone actions aren't. CSV cells are guarded against spreadsheet formulas.

### Logging a turn

On their turn, a player presses **Log attack** on their row:

1. Pick the target from a list (enemies first).
2. Choose **Hit** or **Miss**.
3. On a hit, type the damage. It comes off the target's HP right away.

They can log several attacks in one turn and remove one they got wrong. **End turn** sits in the same panel as **Log**; if an attack is filled in but not logged yet, ending the turn logs it first.

The row's last-turn line lists every attack from that turn, plus a total when there's more than one, for example "Hit Thorin · 6", "Hit Thorin · 7", "Total 13". The DM logs enemy turns the same way: on every turn, Log attack and End turn sit on the current row. The DM can edit or delete any entry, and the target's HP is corrected to match.

## Data model

Postgres holds everything except image files, which go to object storage. A fight lives entirely in its event log: there is no combatant table, so the tracker can never drift from the log. The server caches each active encounter in memory and rebuilds it from its events after a restart or an undo. One command writes one `batch` of events, and undo marks the latest batch undone. The schema is in `backend/src/main/resources/db/migration/V1__init.sql`.

| Table | Key columns | Notes |
| --- | --- | --- |
| `campaign` | name, join_code, dm_link_hash | One per group; `dm_link_hash` is the DM sign-in link's hash |
| `dm_device` | campaign_id, token_hash | One per browser signed in as the DM |
| `player` | campaign_id, display_name, token_hash, status (PENDING, APPROVED, REMOVED) | No passwords |
| `character` | campaign_id, player_id (null until claimed), name, portrait_key, ac, max_hp, current_hp, dndbeyond_url, exhaustion | Created by the DM; a player claims one; HP carries over |
| `npc` | campaign_id, name, portrait_key, ac, max_hp, current_hp, stats_visible, player_id, pickable, player_sees_stats, exhaustion | The DM's other people; HP carries over; a player may play one the DM marks pickable |
| `switch_request` | campaign_id, player_id (unique), target_kind (CHARACTER, NPC), target_id | One waiting request per player; the DM approves or denies |
| `monster_template` | campaign_id, name, portrait_key, ac, max_hp | Reused across encounters |
| `encounter` | name, status (PREPARING, ROLLING_INITIATIVE, ACTIVE, ENDED), version, locked_batch | `version` guards against conflicting edits; undo never goes back past `locked_batch` (the roster from Start combat) |
| `encounter_event` | encounter_id, seq, batch, actor, type, payload, undone, created_at | Append-only; the fight itself: combatants added, attacks, edits, turn changes |

An encounter's saved roster lives in three more tables: `encounter_party` (encounter_id, character_id, included), `encounter_npc` (encounter_id, npc_id, hidden; a row means the NPC is in) and `encounter_enemy` (encounter_id, monster_template_id, count, hidden). **Start combat** turns the roster into `CombatantAdded` events.

`portrait_key` names a file in object storage. A player has one seat: a character (`character.player_id`) or an NPC (`npc.player_id`). The first pick fills it; after that, changing needs a switch request the DM approves. Approving runs in one transaction that frees the old seat and claims the new one, and fails (leaving everything as it was) if someone took the new one meanwhile. Every seat change locks the player's row first (`select … for update`), so two requests at once can't give someone two seats.

A combatant's **last turn** is not stored as a column. It is every `AttackLogged` event that combatant made during its most recent turn, minus any deleted ones. That way editing or undoing an attack updates the summary and the HP together.

### What each viewer receives

| Data | DM | Player |
| --- | --- | --- |
| Portrait, name, initiative, whose turn, round | Yes | Yes |
| Party AC and HP | Yes | Yes |
| Enemy AC and HP | Yes | Never sent |
| Last-turn summary (hit or miss, damage) | Yes | Yes |
| Hidden enemies | Yes | Not until revealed |
| Defeated enemies | Yes | Shown greyed out |
| Edit controls | Everything | Log attacks on their own turn; set their own HP any time |

## Backend

The backend is Kotlin on Spring Boot 4 (Spring MVC, Java 21 virtual threads), with Spring JDBC and Flyway on Postgres. Commands come in over REST, and updates go out over Server-Sent Events (SSE).

### Tracker rules

```kotlin
fun decide(state: EncounterState, cmd: Command, actor: Actor): Decision
fun evolve(state: EncounterState, event: Event): EncounterState
fun viewFor(state: EncounterState, viewer: Actor): EncounterView
```

- `decide` checks permissions only: the DM may do anything; a player may log attacks for their own character during its turn, and end their own turn. A player may also set their own character's current HP at any time, but not their AC, max HP or anyone else's numbers.
- Current state is `events.fold(initial, ::evolve)`. Undo marks the last event undone and replays.
- Commands: `LogAttack` (target, hit, damage), `EditAttack`, `DeleteAttack`, `NextTurn`, `PreviousTurn`, `AddCombatant`, `AddCombatants` (several as one undoable action), `RemoveCombatant`, `RevealCombatant`, `SetDefeated`, `EditCombatant` (name, portrait, initiative, AC, HP, max HP), `RollInitiative` (one roll, no re-sort; players may send their own before round 1), `SetInitiatives` (everyone's roll at once, then a stable sort, so ties keep their order), `Reorder`, `Undo`.
- **Nobody at 0 HP can log an attack** (not even the DM for them). Their turn still comes up, for death saves and End turn, and healing them above 0 (`+7` on their HP) lets them attack again.
- `LogAttack` with a hit takes the damage off the target's HP, never below 0. `EditAttack` and `DeleteAttack` apply the difference, so HP always matches the log.
- Party HP is written back to `character.current_hp` when the fight ends, so it carries over to the next one.

Starting and ending a fight are DM-only endpoints rather than tracker commands, because they change the encounter's status:

- **Start** (`POST /api/encounters/{id}/start`, PREPARING → ROLLING_INITIATIVE) builds combatants from the saved roster and writes them as the fight's first batch. Party combatants use the character's id, so HP can be written back; a claimed character (or an NPC a player plays) is controlled by its player. Everyone starts at initiative 0. The batch is locked (`encounter.locked_batch`), so Undo can't take the roster back off.
- **Begin** (`POST .../begin`, → ACTIVE) runs `NextTurn`: round 1, the first combatant who isn't hidden or defeated.
- **End** (`POST .../end`, → ENDED) writes party HP back in the same transaction. Commands and undo on a PREPARING or ENDED encounter are rejected.

A player sets their own HP with `PATCH /api/campaigns/{id}/characters/{cid}/hp` between fights; during a fight they edit the HP on their own row. Roster edits during prep are plain CRUD: `PUT /api/encounters/{id}/prep`, only while PREPARING.

### API

| Method and path | Purpose |
| --- | --- |
| `POST /api/campaigns` | Create a campaign; sets the DM cookie |
| `GET` and `POST /api/join/{code}` | The join page: campaign name and returning players, then join or rejoin (rate limited) |
| `GET /api/campaigns/{id}`, `GET /api/me/campaigns` | The campaign page for the DM or a player, refreshed every 3 seconds so the lobby updates by itself; the browser's campaigns |
| `POST /api/campaigns/{id}/players/{pid}/approve`, `/deny`, `/remove` | DM manages players |
| `POST /api/campaigns/{id}/characters/{cid}/claim`, `/npcs/{nid}/claim` | A player's first pick: a character, or a pickable NPC |
| `PATCH /api/campaigns/{id}/characters/{cid}/stats`, `…/npcs/{nid}/stats` | HP, AC and max HP: the DM, or the player who plays it |
| `PATCH …/characters/{cid}/exhaustion`, `…/npcs/{nid}/exhaustion` | DM: exhaustion between fights |
| `POST` and `DELETE /api/campaigns/{id}/switch-request` | A player asks to switch (replacing any earlier request), or takes it back |
| `POST /api/campaigns/{id}/switch-requests/{rid}/approve`, `/deny` | DM decides a switch |
| `POST /api/campaigns/{id}/npcs/{nid}/unassign`, `PATCH …/npcs/{nid}/hp` | DM frees an NPC; the DM or its player (if allowed to see its stats) sets its HP |
| `GET, POST, PUT, DELETE /api/campaigns/{id}/characters` and `/monster-templates` | DM CRUD |
| `POST /api/campaigns/{id}/portraits` | DM uploads a portrait; returns its key |
| `POST /api/campaigns/{id}/encounters`, `DELETE /api/encounters/{id}` | DM creates or deletes an encounter (the campaign page lists them; players only see ones under way) |
| `GET` and `PUT /api/encounters/{id}/prep` | DM: the saved roster (party with included flags, enemies with count and hidden) |
| `POST /api/encounters/{id}/start`, `/begin`, `/end` | DM: start combat, begin round 1, end combat |
| `GET /api/encounters/{id}/state` | This viewer's filtered tracker, including the encounter's `status` |
| `POST /api/encounters/{id}/commands`, `/undo` | Every tracker command, with `expectedVersion`; DM undo |
| `GET /api/encounters/{id}/stream` | SSE: this viewer's filtered tracker after every change |

### Request lifecycle

1. Resolve the actor from the cookie.
2. Lock the encounter (one in-memory lock per encounter).
3. Reject with 409 if `expectedVersion` is stale.
4. Run `decide`; reject with 403 and a reason.
5. In one transaction, insert the events, bump the version and write party HP.
6. Fold the events into the cached state, unlock, then send each viewer their filtered snapshot.

Image uploads are limited to 5 MB, JPEG or PNG, and resized to 256 × 256 on the server before storing. Portraits are served at `/api/portraits/<key>`. Keys are random and never reused, so knowing one is the permission and browsers cache them for a year. A character or monster can only use a portrait uploaded to its own campaign.

## Frontend

One React app (Vite, TypeScript, React Router, TanStack Query), served by Spring as static files.

### Routes

- `/join/:code`: join or rejoin, the lobby, then choosing a character.
- `/c/:campaignId`: campaign home. The DM manages players, characters, templates, portraits and encounters.
- `/c/:campaignId/encounters/:id`: encounter prep (DM).
- `/combat/:id`: the tracker, rendered by role.

### Tracker components

- `TrackerHeader`: encounter name, round, whose turn; DM gets Previous, Next, Undo, Add enemy.
- `TrackerRow`: portrait, initiative, name, AC, HP bar with numbers, last-turn line. The DM's row has inline editing on every field and a menu with Reveal, Mark defeated and Remove.
- `LogAttackDialog`: target list, Hit or Miss, damage. Opens from your own row on your turn, and from any row for the DM.
- `TurnLog` (DM): the current and previous turns' entries, each with Edit and Delete.

The screen renders from the latest snapshot the server pushed; there are no optimistic updates.

## Visual design

The tracker is one list of rows in initiative order, like D&D Beyond. Dark is the default, with a light theme. The fantasy shows only in the type (Cinzel for names and headings) and a gold highlight on the current turn.

```
┌────────────────────────────────────────────────────────────────────┐
│ 21  (◯) Goblin Boss        AC 15   22/30 ▓▓▓▓▓░░   Hit Thorin · 6 │  enemy: red edge
┃ 15  (◯) Lyra  YOU  ▸TURN  AC 15   22/27 ▓▓▓▓▓▓░   2 hits · 17    ┃  current: gold
│ 12  (◯) Goblin 1           —        —               Miss            │  player view of an enemy
└────────────────────────────────────────────────────────────────────┘
```

- **Portrait**: a 48 px circle, with a party (teal) or enemy (red) ring. Initials when there's no picture.
- **Side**: a colored left edge plus the ring color, never color alone; party and enemies keep a shield or skull icon.
- **HP**: numbers plus a bar that turns amber below 50% and red below 25%. Players see a dash for enemy AC and HP.
- **Last turn**: one line per attack ("Hit Goblin 2 · 9", "Miss Goblin 1"), with a total when there are several. Hits in green, misses muted, damage in red.
- **Current turn**: gold border and glow; the list scrolls to it on each turn change.
- **Defeated**: greyed out with a strikethrough. **Hidden** (DM only): dashed border and an eye-off icon.
- **Compact layout** (windows 520 px wide or less, e.g. beside D&D Beyond, or a phone): each row keeps initiative, portrait, name, AC and HP on one line, with the last turn and the turn buttons on a second line under the name only when there's something to show. DM buttons shrink to icons with Next turn on the right. **Pop out** (wider windows only) opens the tracker in its own 440 × 900 window to keep beside D&D Beyond.
- The color tokens from the earlier design stay the same (`frontend/src/styles/tokens.css`).

## Infrastructure

Free: one Docker image on a Render free web service, with Neon's free Postgres. Portraits are stored in Postgres too. Setup steps are in `docs/deploy.md`.

| Piece | Choice | Cost |
| --- | --- | --- |
| App | Render free web service (512 MB, 0.1 CPU), built from the Dockerfile | $0 |
| Database | Neon free Postgres (1 GB, 100 compute-hours a month, sleeps after 5 idle minutes) | $0 |
| Portraits | A `portrait` table in Postgres: 256 × 256 JPEGs of a few KB each | $0 |
| Domain | `combat-dnd.onrender.com` (or similar) with TLS included | $0 |
| Backups | Nightly `pg_dump` in GitHub Actions, kept as an artifact for 30 days; plus Neon's 6-hour restore window | $0 |

- **Sleeping:** the free web service sleeps after 15 minutes without incoming requests, and the first visit after that takes about a minute while it starts. Nothing is lost: every fight is rebuilt from its events. Open the site a minute before the session. While a tracker is open and visible, the page sends a tiny request every 10 minutes so a quiet stretch doesn't put it to sleep.
- **Why not a local folder or R2 for portraits:** the free host's disk is wiped on every restart, and portraits are small enough that Postgres is simpler and they're included in backups.
- **Build:** a three-stage Dockerfile (Node builds the frontend, Gradle builds the jar with it inside, a Java 21 JRE runs it), with JVM settings sized for 512 MB (about 180 MB used in testing). Flyway migrates on startup.
- **CI and deploys:** GitHub Actions runs backend tests (against Postgres), frontend lint, tests and build, and a Docker image build on every push and pull request. Render deploys `main` only after those checks pass. Don't merge mid-session: a deploy restarts the server.
- **One instance,** because the encounter cache and SSE connections live in memory.
- **Database URL:** `DATABASE_URL` can be pasted exactly as Neon shows it (`postgresql://user:password@host/db?sslmode=require`); the app converts it for JDBC.
- **Locally:** `./scripts/dev.sh` starts Postgres in Docker, the backend and the frontend.
- **Security:** tokens are 32 random bytes, stored hashed, in `HttpOnly; Secure; SameSite=Lax` cookies; POSTs require an `X-Requested-With` header; the join endpoint is rate limited by the client address the host's proxy reports; the database URL is a secret in Render and GitHub, never in the repo.
- **If free stops being enough:** Render's paid Starter instance removes sleeping; Fly.io is the other option. The Docker image works on either.

## Roadmap and open questions

1. Rework the repo for the tracker: rules, schema and tests. Done.
2. Tracker API and screen: persistence, version checks, SSE, rows, DM inline editing, Log attack, turn log. Done.
3. Campaigns: join and approval, choosing a character, characters and monster templates, portrait uploads. Done.
4. Prep and initiative: saved encounters, Start combat, the initiative step, Begin round 1, End combat with HP carried over. Done.
5. Deploy on free hosting (Render and Neon, portraits in Postgres) with nightly backups. Ready; needs the Render and Neon accounts (docs/deploy.md).
6. A compact layout for a small window beside D&D Beyond (and phones), with Pop out. Done.
7. Polish: light/dark theme toggle, clear messages for missing pages, crashes, a sleeping server and fights you can't open. Done. Next: a real session with the group (`docs/session-day.md`).

Open questions:

- [ ] Should players see a health band for enemies (Healthy, Bloodied, Down) instead of nothing?
- [ ] Should healing be logged like attacks, so the last-turn line can say "Healed Bram · 7"?
