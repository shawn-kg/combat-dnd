// Mirrors EncounterViewDto in backend/.../encounter/api/EncounterDtos.kt.

/** PARTY: player characters. ENEMY: monsters. NPC: the DM's other people. */
export type Side = 'PARTY' | 'ENEMY' | 'NPC'

export interface AttackView {
  id: string
  round: number
  attackerId: string
  targetId: string
  /** Null when the target was removed or is hidden from this viewer. */
  targetName: string | null
  hit: boolean
  damage: number
}

export interface LastTurnView {
  round: number
  hits: number
  misses: number
  damage: number
  attacks: AttackView[]
}

/** Fields the viewer may not see arrive as null (enemy AC and HP for players). */
export interface CombatantView {
  id: string
  name: string
  side: Side
  portraitKey: string | null
  initiative: number
  isCurrent: boolean
  controlledByViewer: boolean
  /** A player runs it, rather than the DM. */
  runByPlayer: boolean
  ac: number | null
  hp: number | null
  maxHp: number | null
  hidden: boolean
  defeated: boolean
  /** NPCs: whether players see AC and HP. */
  statsVisible: boolean
  lastTurn: LastTurnView | null
  /** This fight so far, counted as logged, from the attacks this viewer can see. */
  totals: Totals
  /** In list order. Everyone sees the statuses of everyone they can see. */
  statuses: StatusView[]
}

/** Mirrors the Status enum in backend/.../encounter/domain/Model.kt. */
export type StatusName =
  | 'ADVANTAGE_NEXT_ATTACK'
  | 'DISADVANTAGE_NEXT_ATTACK'
  | 'ADVANTAGE_SAVES'
  | 'DISADVANTAGE_SAVES'
  | 'BLINDED'
  | 'CHARMED'
  | 'CONCENTRATING'
  | 'DEAFENED'
  | 'EXHAUSTION'
  | 'FLANKED'
  | 'FRIGHTENED'
  | 'GRAPPLED'
  | 'HASTED'
  | 'INCAPACITATED'
  | 'INVISIBLE'
  | 'PARALYZED'
  | 'PETRIFIED'
  | 'POISONED'
  | 'PRONE'
  | 'RESTRAINED'
  | 'STUNNED'
  | 'UNCONSCIOUS'

export interface StatusView {
  status: StatusName
  label: string
  /** 1, or 1 to 6 for exhaustion. */
  level: number
}

/** A player's request for a change that helps them. Allowed when `expiresAt` passes unless the DM answers first. */
export interface StatusRequestView {
  id: string
  combatantId: string
  combatantName: string
  status: StatusName
  label: string
  /** 0 means taking it off. */
  level: number
  /** Epoch millis. */
  expiresAt: number
}

export interface Totals {
  dealt: number
  taken: number
  hits: number
  misses: number
  biggestHit: number
}

/** PREPARING: the DM is setting it up. ROLLING_INITIATIVE: on the tracker, initiative going in. ACTIVE: turns running. ENDED: over. */
export type EncounterStatus = 'PREPARING' | 'ROLLING_INITIATIVE' | 'ACTIVE' | 'ENDED'

export interface EncounterView {
  campaignId: string
  name: string
  status: EncounterStatus
  /** Decides which controls to show; the server still checks every command. */
  viewerIsDm: boolean
  round: number
  currentId: string | null
  version: number
  combatants: CombatantView[]
  /** Newest first. */
  attacks: AttackView[]
  /** Waiting status requests: all of them for the DM, your own for a player. */
  statusRequests: StatusRequestView[]
}

/** A tracker command, e.g. { type: 'LogAttack', attackerId, targetId, hit, damage }. */
export type Command = { type: string } & Record<string, unknown>
