import type { CombatantView, StatusName } from '../api/types'

/** Mirrors the Status enum in backend/.../encounter/domain/Model.kt (the server checks every rule again). */
export interface StatusDef {
  status: StatusName
  label: string
  /** Good for whoever has it: a player adding it (or taking a bad one off) needs the DM's OK. */
  helps?: boolean
  maxLevel?: number
  /** Depends on where everyone stands, which only the DM knows. */
  dmOnly?: boolean
  /** Bookkeeping: neither helps nor hurts. */
  neutral?: boolean
}

export const STATUSES: StatusDef[] = [
  { status: 'ADVANTAGE_NEXT_ATTACK', label: 'Advantage on next attack', helps: true },
  { status: 'DISADVANTAGE_NEXT_ATTACK', label: 'Disadvantage on next attack' },
  { status: 'ADVANTAGE_SAVES', label: 'Advantage on saving throws', helps: true },
  { status: 'DISADVANTAGE_SAVES', label: 'Disadvantage on saving throws' },
  { status: 'BLINDED', label: 'Blinded' },
  { status: 'CHARMED', label: 'Charmed' },
  { status: 'CONCENTRATING', label: 'Concentrating', neutral: true },
  { status: 'DEAFENED', label: 'Deafened' },
  { status: 'EXHAUSTION', label: 'Exhaustion', maxLevel: 6 },
  { status: 'FLANKED', label: 'Flanked', dmOnly: true },
  { status: 'FRIGHTENED', label: 'Frightened' },
  { status: 'GRAPPLED', label: 'Grappled' },
  { status: 'HASTED', label: 'Hasted', helps: true },
  { status: 'INCAPACITATED', label: 'Incapacitated' },
  { status: 'INVISIBLE', label: 'Invisible', helps: true },
  { status: 'PARALYZED', label: 'Paralyzed' },
  { status: 'PETRIFIED', label: 'Petrified' },
  { status: 'POISONED', label: 'Poisoned' },
  { status: 'PRONE', label: 'Prone' },
  { status: 'RESTRAINED', label: 'Restrained' },
  { status: 'STUNNED', label: 'Stunned' },
  { status: 'UNCONSCIOUS', label: 'Unconscious' },
]

export const statusDef = (s: StatusName) => STATUSES.find((d) => d.status === s)!

/** Whether going from `from` to `to` (0 = off) helps whoever has it, so a player's change waits for the DM. */
export function helpsToGo(def: StatusDef, from: number, to: number) {
  if (def.neutral) return false
  return def.helps ? to > from : to < from
}

/** "Exhaustion 2", "Prone". */
export const chipText = (label: string, status: StatusName, level: number) => (statusDef(status).maxLevel ? `${label} ${level}` : label)

const has = (c: CombatantView, s: StatusName) => c.statuses.some((x) => x.status === s)
const level = (c: CombatantView, s: StatusName) => c.statuses.find((x) => x.status === s)?.level ?? 0

/**
 * Reminders for the log panel: what the attacker's and target's statuses mean for this attack, by the 5e
 * rules. Only hints: nothing is rolled or applied for you.
 */
export function attackHints(attacker: CombatantView, target: CombatantView | undefined): string[] {
  const out: string[] = []
  const a = attacker.name
  if (has(attacker, 'ADVANTAGE_NEXT_ATTACK')) out.push(`${a} has advantage on this attack (used up when you log it).`)
  if (has(attacker, 'DISADVANTAGE_NEXT_ATTACK')) out.push(`${a} has disadvantage on this attack (used up when you log it).`)
  if (has(attacker, 'INVISIBLE')) out.push(`${a} is invisible: advantage.`)
  const worse = (['BLINDED', 'POISONED', 'PRONE', 'RESTRAINED'] as StatusName[]).filter((s) => has(attacker, s))
  if (worse.length) out.push(`${a} is ${worse.map((s) => statusDef(s).label.toLowerCase()).join(' and ')}: disadvantage.`)
  if (has(attacker, 'FRIGHTENED')) out.push(`${a} is frightened: disadvantage while they can see what frightens them.`)
  if (level(attacker, 'EXHAUSTION') >= 3) out.push(`${a} has exhaustion ${level(attacker, 'EXHAUSTION')}: disadvantage on attack rolls.`)
  if (!target) return out
  const t = target.name
  const easier = (['BLINDED', 'PARALYZED', 'PETRIFIED', 'RESTRAINED', 'STUNNED', 'UNCONSCIOUS'] as StatusName[]).filter((s) => has(target, s))
  if (easier.length) out.push(`${t} is ${easier.map((s) => statusDef(s).label.toLowerCase()).join(' and ')}: attacks against them have advantage.`)
  if (has(target, 'PARALYZED') || has(target, 'UNCONSCIOUS')) out.push(`A hit on ${t} from within 5 feet is a critical hit.`)
  if (has(target, 'PRONE')) out.push(`${t} is prone: melee attacks within 5 feet have advantage, ranged attacks disadvantage.`)
  if (has(target, 'FLANKED')) out.push(`${t} is flanked: melee attacks have advantage.`)
  if (has(target, 'INVISIBLE')) out.push(`${t} is invisible: disadvantage.`)
  return out
}

/** A hit on someone concentrating: the Constitution save they need to keep their spell. */
export function concentrationHint(target: CombatantView | undefined, damage: number): string | null {
  if (!target || !has(target, 'CONCENTRATING') || !(damage > 0)) return null
  return `${target.name} is concentrating: if this hits, they make a Constitution save, DC ${Math.max(10, Math.floor(damage / 2))}, to keep the spell.`
}
