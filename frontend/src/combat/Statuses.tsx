import { useEffect, useState } from 'react'
import type { CombatantView, EncounterView, StatusRequestView } from '../api/types'
import { chipText, helpsToGo, STATUSES, statusDef } from './statuses'
import type { Act } from './Tracker'

/** The current time, ticking while `active`, for countdowns. */
function useNow(active: boolean) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    if (!active) return
    const t = window.setInterval(() => setNow(Date.now()), 250)
    return () => window.clearInterval(t)
  }, [active])
  return now
}

// Capped at 10: network delay and clock differences can make the first tick read 11.
const secondsLeft = (r: StatusRequestView, now: number) => Math.min(10, Math.max(0, Math.ceil((r.expiresAt - now) / 1000)))

/** What a request asks for, e.g. "advantage on next attack", "no longer poisoned", "exhaustion 2". */
function asking(r: StatusRequestView) {
  if (statusDef(r.status).maxLevel) return `${r.label.toLowerCase()} ${r.level}`
  return r.level === 0 ? `no longer ${r.label.toLowerCase()}` : r.label.toLowerCase()
}

/**
 * DM only: players' requests for statuses that help them. Each counts down; if the DM doesn't answer,
 * the server allows it when time runs out.
 */
export function StatusRequests({ view, act }: { view: EncounterView; act: Act }) {
  const now = useNow(view.statusRequests.length > 0)
  if (!view.viewerIsDm || view.statusRequests.length === 0) return null
  return (
    <div className="requests" role="region" aria-label="Status requests">
      {view.statusRequests.map((r) => {
        const left = secondsLeft(r, now)
        return (
          <div key={r.id} className="request" role="alert">
            <span>
              <b>{r.combatantName}</b> wants <b>{asking(r)}</b>.{' '}
              <span className="muted small">{left > 0 ? `Allowed in ${left}s unless you say no.` : 'Allowing…'}</span>
            </span>
            <span className="countdown" aria-hidden="true">
              <i style={{ width: `${Math.min(100, (left / 10) * 100)}%` }} />
            </span>
            <span className="spacer" />
            <button type="button" className="btn small primary" onClick={() => act({ type: 'AnswerStatusRequest', requestId: r.id, allow: true })}>
              Allow
            </button>
            <button type="button" className="btn small danger" onClick={() => act({ type: 'AnswerStatusRequest', requestId: r.id, allow: false })}>
              Deny
            </button>
          </div>
        )
      })}
    </div>
  )
}

/**
 * A row's statuses as chips. Whoever may change them (the DM, or the player who runs this combatant) gets an ×
 * on each; flanked stays the DM's. A player's own waiting requests show as dashed chips with their countdown.
 */
export function StatusChips({ c, dm, view, act }: { c: CombatantView; dm: boolean; view: EncounterView; act: Act }) {
  const pending = view.statusRequests.filter((r) => r.combatantId === c.id)
  const now = useNow(pending.length > 0)
  const canEdit = dm || c.controlledByViewer
  return (
    <>
      {c.statuses.map((s) => {
        const def = statusDef(s.status)
        const kind = def.neutral ? 'neutral' : def.helps ? 'good' : 'bad'
        const removable = canEdit && (dm || !def.dmOnly)
        return (
          <span key={s.status} className={`status ${kind}`}>
            {chipText(s.label, s.status, s.level)}
            {removable && (
              <button
                type="button"
                className="x"
                aria-label={def.maxLevel ? `Lower ${s.label} for ${c.name}` : `Remove ${s.label} from ${c.name}`}
                title={def.maxLevel ? 'Lower by one' : 'Remove'}
                onClick={() => act({ type: 'SetStatus', id: c.id, status: s.status, level: def.maxLevel ? s.level - 1 : 0 })}
              >
                {def.maxLevel ? '−' : '×'}
              </button>
            )}
          </span>
        )
      })}
      {!dm &&
        pending.map((r) => (
          <span key={r.id} className="status waiting" title="Waiting for the DM">
            {asking(r)}? {secondsLeft(r, now) > 0 ? `${secondsLeft(r, now)}s` : '…'}
          </span>
        ))}
    </>
  )
}

/** The status picker under a row: tap a status to put it on or take it off. Exhaustion has − and +. */
export function StatusPicker({ c, dm, act, onClose }: { c: CombatantView; dm: boolean; act: Act; onClose: () => void }) {
  const levelOf = (s: string) => c.statuses.find((x) => x.status === s)?.level ?? 0
  const set = (status: string, level: number) => act({ type: 'SetStatus', id: c.id, status, level })
  return (
    <div className="picker" role="group" aria-label={`Statuses for ${c.name}`}>
      <div className="lrow">
        <span className="k">Statuses · {c.name}</span>
        <span className="spacer" />
        <button type="button" className="btn small" onClick={onClose}>
          Done
        </button>
      </div>
      {!dm && <p className="muted small">★ helps you, so it goes to the DM first. It’s allowed after 10 seconds if the DM doesn’t answer. So does taking a bad one off.</p>}
      <div className="pchips">
        {STATUSES.filter((d) => dm || !d.dmOnly).map((d) => {
          const lvl = levelOf(d.status)
          const star = !dm && !d.neutral && d.helps ? ' ★' : ''
          if (d.maxLevel) {
            return (
              <span key={d.status} className="chip stepper" aria-pressed={lvl > 0}>
                {d.label} {lvl}
                <button type="button" className="x" aria-label={`Lower ${d.label}`} disabled={lvl === 0} onClick={() => set(d.status, lvl - 1)}>
                  −
                </button>
                <button type="button" className="x" aria-label={`Raise ${d.label}`} disabled={lvl >= d.maxLevel} onClick={() => set(d.status, lvl + 1)}>
                  +
                </button>
              </span>
            )
          }
          const next = lvl > 0 ? 0 : 1
          const needsOk = !dm && helpsToGo(d, lvl, next)
          return (
            <button
              key={d.status}
              type="button"
              className="chip"
              aria-pressed={lvl > 0}
              title={needsOk ? 'Asks the DM first' : undefined}
              onClick={() => set(d.status, next)}
            >
              {d.label}
              {star}
            </button>
          )
        })}
      </div>
    </div>
  )
}
