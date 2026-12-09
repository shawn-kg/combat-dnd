-- Players can play an NPC instead of their character, and ask the DM to switch to another one.

-- Who plays this NPC (null: the DM). Unique, like character.player_id: one NPC per player.
-- A player has one seat in total (a character or an NPC); the app enforces that across the two tables.
alter table npc add column player_id uuid unique references player (id) on delete set null;

-- The DM lets players pick this NPC. Off by default, so nobody grabs the villain.
alter table npc add column pickable boolean not null default false;

-- Whether the player who plays it sees its AC and HP. Separate from stats_visible (the rest of the party),
-- and off by default, so ticking "players can pick" never reveals anything on its own.
alter table npc add column player_sees_stats boolean not null default false;

-- A player asking the DM to switch to another character or NPC. At most one waiting request per player;
-- a new one replaces the old. target_id points at character or npc depending on target_kind, so it has no
-- foreign key: the app checks the target still exists (and is free) when the DM approves.
create table switch_request (
    id          uuid primary key default gen_random_uuid(),
    campaign_id uuid        not null references campaign (id) on delete cascade,
    player_id   uuid        not null unique references player (id) on delete cascade,
    target_kind text        not null check (target_kind in ('CHARACTER', 'NPC')),
    target_id   uuid        not null,
    created_at  timestamptz not null default now()
);
create index switch_request_campaign_idx on switch_request (campaign_id);
