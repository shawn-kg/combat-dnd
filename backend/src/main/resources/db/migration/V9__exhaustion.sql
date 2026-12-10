-- Exhaustion lasts between fights (a long rest only lowers it by one), so like HP it's saved on the
-- character or NPC when a fight ends and put back on them when the next one starts. Every other status
-- only lasts for the fight. 0 means none; 6 is the most there is.
alter table character add column exhaustion int not null default 0 check (exhaustion between 0 and 6);
alter table npc add column exhaustion int not null default 0 check (exhaustion between 0 and 6);
