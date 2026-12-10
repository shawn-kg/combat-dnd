import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import type { CampaignView, CharacterDto, EncounterSummary, NpcDto, PlayerNpcDto, SeatKind, TemplateDto } from '../api/campaign'
import type { EncounterStatus } from '../api/types'
import { api, ApiError } from '../api/client'
import { DndBeyondField, DndBeyondLink } from '../combat/DndBeyond'
import { TranscriptLinks } from '../combat/FightSummary'
import { applyHpEdit } from '../combat/hpEdit'
import { Portrait } from '../combat/Portrait'
import { PortraitPicker } from '../combat/PortraitPicker'
import './pages.css'

/** A campaign's home: the DM manages players and characters; a player waits, chooses a character, sets their HP. */
export function CampaignPage() {
  const { campaignId = '' } = useParams()
  // Refetched every few seconds so the lobby and the DM's join requests update without reloading.
  const campaign = useQuery({
    queryKey: ['campaign', campaignId],
    queryFn: () => api<CampaignView>('GET', `/campaigns/${campaignId}`),
    refetchInterval: 3000,
    retry: false,
  })

  if (campaign.isPending) return <main className="page muted">Loading…</main>
  if (campaign.error) {
    const e = campaign.error as ApiError
    return (
      <main className="page stack">
        <div className="notice">{e.message}</div>
        <Link to="/">Back to the start</Link>
      </main>
    )
  }
  const c = campaign.data
  return (
    <main className="page stack">
      <h1 className="title">{c.name}</h1>
      {c.role === 'DM' ? <DmView c={c} /> : <PlayerView c={c} />}
    </main>
  )
}

/** Runs a mutation, then refreshes the campaign. Errors come back as `error` for inline display. */
function useCampaignAction<V, R = unknown>(campaignId: string, fn: (v: V) => Promise<R>) {
  const qc = useQueryClient()
  return useMutation({ mutationFn: fn, onSuccess: () => qc.invalidateQueries({ queryKey: ['campaign', campaignId] }) })
}

// ======================= DM =======================

function DmView({ c }: { c: CampaignView }) {
  // Until the DM has a sign-in link, losing this browser's cookies would lock them out, so ask early (at the top).
  // Decided once per visit: moving the card when the link is made would reset it and hide the new link.
  const [devicesFirst] = useState(!c.dmLinkMade)
  return (
    <>
      {devicesFirst && <DmDevices c={c} />}
      <Encounters c={c} />
      <JoinLink c={c} />
      <Players c={c} />
      <Characters c={c} />
      <Npcs c={c} />
      <Monsters c={c} />
      {!devicesFirst && <DmDevices c={c} />}
    </>
  )
}

/** Signing in as the DM on other devices: a secret link shown once, and signing out the others. */
function DmDevices({ c }: { c: CampaignView }) {
  const [link, setLink] = useState<string | null>(null)
  const [copied, setCopied] = useState(false)
  const [confirm, setConfirm] = useState<'new' | 'signout' | null>(null)
  const [signedOut, setSignedOut] = useState<number | null>(null)
  const make = useCampaignAction(c.id, () => api<{ code: string }>('POST', `/campaigns/${c.id}/dm-link`))
  const signOut = useCampaignAction(c.id, () => api<{ signedOut: number }>('POST', `/campaigns/${c.id}/dm-devices/sign-out-others`))
  const error = make.error ?? signOut.error
  const others = c.dmDevices - 1

  const makeLink = () =>
    make.mutate(undefined, {
      onSuccess: (r) => {
        setLink(`${window.location.origin}/dm/${r.code}`)
        setConfirm(null)
      },
    })

  return (
    <section className="card">
      <h3>Your devices</h3>
      <p className="muted small">
        Your DM sign-in link signs any browser in as the DM of this campaign: your other laptop, or this one if you clear its
        cookies. Keep it private, like a password.
      </p>
      {link ? (
        <>
          <div className="lrow">
            <code className="link-box">{link}</code>
            <button
              className="btn"
              onClick={async () => {
                await navigator.clipboard.writeText(link).catch(() => undefined)
                setCopied(true)
                setTimeout(() => setCopied(false), 2000)
              }}
            >
              {copied ? 'Copied ✓' : 'Copy'}
            </button>
          </div>
          <p className="small">
            <b>Save it somewhere safe now</b> (a password manager or a private note). It isn’t shown again; if you lose it, make a
            new one here.
          </p>
        </>
      ) : (
        <div className="lrow">
          {!c.dmLinkMade ? (
            <button className="btn primary" disabled={make.isPending} onClick={makeLink}>
              Make my DM sign-in link
            </button>
          ) : confirm === 'new' ? (
            <>
              <span className="small">The old link stops working. Devices already signed in stay signed in.</span>
              <button className="btn danger" disabled={make.isPending} onClick={makeLink}>
                Make a new link
              </button>
              <button className="btn" onClick={() => setConfirm(null)}>
                Cancel
              </button>
            </>
          ) : (
            <>
              <span className="muted small">You have a DM sign-in link. For safety it can’t be shown again.</span>
              <button className="btn" onClick={() => setConfirm('new')}>
                New link…
              </button>
            </>
          )}
        </div>
      )}
      <div className="lrow add-row">
        <span className="muted small">
          {others <= 0 ? 'Only this device is signed in as the DM.' : `Signed in as the DM here and on ${others} other ${others === 1 ? 'device' : 'devices'}.`}
          {signedOut !== null && ` Signed out ${signedOut}.`}
        </span>
        <span className="spacer" />
        {others > 0 &&
          (confirm === 'signout' ? (
            <>
              <button
                className="btn small danger"
                disabled={signOut.isPending}
                onClick={() =>
                  signOut.mutate(undefined, {
                    onSuccess: (r) => {
                      setSignedOut(r.signedOut)
                      setConfirm(null)
                    },
                  })
                }
              >
                Sign them out
              </button>
              <button className="btn small" onClick={() => setConfirm(null)}>
                Cancel
              </button>
            </>
          ) : (
            <button className="btn small" onClick={() => setConfirm('signout')}>
              Sign out other devices…
            </button>
          ))}
      </div>
      {error && <div className="err">{(error as ApiError).message}</div>}
    </section>
  )
}

const STATUS_LABEL: Record<EncounterStatus, string> = {
  PREPARING: 'Setting up',
  ROLLING_INITIATIVE: 'Rolling initiative',
  ACTIVE: 'In combat',
  ENDED: 'Over',
}

/** Where an encounter opens: its prep page while it's being set up, the tracker after that. */
function encounterLink(campaignId: string, e: EncounterSummary) {
  return e.status === 'PREPARING' ? `/c/${campaignId}/encounters/${e.id}` : `/combat/${e.id}`
}

function Encounters({ c }: { c: CampaignView }) {
  const navigate = useNavigate()
  const [name, setName] = useState('')
  const [deleting, setDeleting] = useState<string | null>(null)
  const create = useCampaignAction(c.id, (n: string) => api<{ id: string }>('POST', `/campaigns/${c.id}/encounters`, { name: n }))
  const remove = useCampaignAction(c.id, (id: string) => api('DELETE', `/encounters/${id}`))
  const error = create.error ?? remove.error

  return (
    <section className="card">
      <h3>Encounters</h3>
      <p className="muted small">Set fights up before the session, then start one when the party walks into it.</p>
      {c.encounters.length > 0 && (
        <div className="list">
          {c.encounters.map((e) => (
            <div key={e.id} className={`list-row${e.status === 'ACTIVE' || e.status === 'ROLLING_INITIATIVE' ? ' live' : ''}`}>
              <Link to={encounterLink(c.id, e)}>
                <b>{e.name}</b>
              </Link>
              <span className={`tag status-${e.status.toLowerCase()}`}>{STATUS_LABEL[e.status]}</span>
              <span className="spacer" />
              {deleting === e.id ? (
                <>
                  <span className="small">Delete it for good?</span>
                  <button className="btn small danger" onClick={() => remove.mutate(e.id, { onSettled: () => setDeleting(null) })}>
                    Delete
                  </button>
                  <button className="btn small" onClick={() => setDeleting(null)}>
                    Cancel
                  </button>
                </>
              ) : (
                <>
                  {e.status !== 'PREPARING' && <TranscriptLinks encounterId={e.id} compact />}
                  <Link className="btn small" to={encounterLink(c.id, e)}>
                    {e.status === 'PREPARING' ? 'Set up' : e.status === 'ENDED' ? 'View' : 'Open'}
                  </Link>
                  <button className="btn small" aria-label={`Delete ${e.name}`} onClick={() => setDeleting(e.id)}>
                    ✕
                  </button>
                </>
              )}
            </div>
          ))}
        </div>
      )}
      <form
        className="lrow add-row"
        onSubmit={(ev) => {
          ev.preventDefault()
          const n = name.trim()
          if (!n) return
          create.mutate(n, { onSuccess: (r) => navigate(`/c/${c.id}/encounters/${r.id}`) })
        }}
      >
        <input className="field w" aria-label="New encounter name" placeholder="e.g. Goblin ambush" value={name} onChange={(e) => setName(e.target.value)} />
        <button className="btn small primary" disabled={!name.trim() || create.isPending}>
          + New encounter
        </button>
      </form>
      {error && <div className="err">{(error as ApiError).message}</div>}
    </section>
  )
}

function JoinLink({ c }: { c: CampaignView }) {
  const [copied, setCopied] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const rotate = useCampaignAction(c.id, () => api('POST', `/campaigns/${c.id}/join-code/rotate`))
  const url = `${window.location.origin}/join/${c.joinCode}`
  return (
    <section className="card">
      <h3>Join link</h3>
      <p className="muted small">Send this to your players. You approve each person before they're in.</p>
      <div className="lrow">
        <code className="link-box">{url}</code>
        <button
          className="btn"
          onClick={async () => {
            await navigator.clipboard.writeText(url).catch(() => undefined)
            setCopied(true)
            setTimeout(() => setCopied(false), 2000)
          }}
        >
          {copied ? 'Copied ✓' : 'Copy'}
        </button>
        {!confirming ? (
          <button className="btn" onClick={() => setConfirming(true)}>
            New link
          </button>
        ) : (
          <>
            <span className="small">The old link stops working.</span>
            <button
              className="btn danger"
              onClick={() => {
                rotate.mutate(undefined)
                setConfirming(false)
              }}
            >
              Make a new one
            </button>
            <button className="btn" onClick={() => setConfirming(false)}>
              Cancel
            </button>
          </>
        )}
      </div>
    </section>
  )
}

function Players({ c }: { c: CampaignView }) {
  const [removing, setRemoving] = useState<string | null>(null)
  const approve = useCampaignAction(c.id, (id: string) => api('POST', `/campaigns/${c.id}/players/${id}/approve`))
  const remove = useCampaignAction(c.id, (id: string) => api('POST', `/campaigns/${c.id}/players/${id}/remove`))
  const decide = useCampaignAction(c.id, ({ id, verdict }: { id: string; verdict: 'approve' | 'deny' }) =>
    api('POST', `/campaigns/${c.id}/switch-requests/${id}/${verdict}`),
  )
  const pending = c.players.filter((p) => p.status === 'PENDING')
  const approved = c.players.filter((p) => p.status === 'APPROVED')
  const plays = (p: (typeof c.players)[number]) => {
    const ch = c.characters.find((x) => x.id === p.characterId)
    if (ch) return `plays ${ch.name}`
    const npc = c.npcs.find((x) => x.id === p.npcId)
    if (npc) return `plays ${npc.name} (NPC)`
    return 'hasn’t picked anyone yet'
  }
  const error = approve.error ?? remove.error ?? decide.error

  return (
    <section className="card">
      <h3>Players</h3>
      {pending.length > 0 && (
        <div className="list">
          {pending.map((p) => (
            <div key={p.id} className="list-row waiting">
              <span>
                <b>{p.name}</b> <span className="muted small">wants to join</span>
              </span>
              <span className="spacer" />
              <button className="btn small primary" onClick={() => approve.mutate(p.id)}>
                Let in
              </button>
              <button className="btn small danger" onClick={() => remove.mutate(p.id)}>
                Deny
              </button>
            </div>
          ))}
        </div>
      )}
      {c.switchRequests.length > 0 && (
        <div className="list">
          {c.switchRequests.map((r) => (
            <div key={r.id} className="list-row waiting">
              <span>
                <b>{r.playerName}</b>{' '}
                <span className="muted small">
                  wants to switch to {r.targetName}
                  {r.kind === 'NPC' ? ' (NPC)' : ''}. From the next fight.
                </span>
              </span>
              <span className="spacer" />
              <button className="btn small primary" disabled={decide.isPending} onClick={() => decide.mutate({ id: r.id, verdict: 'approve' })}>
                Approve
              </button>
              <button className="btn small danger" disabled={decide.isPending} onClick={() => decide.mutate({ id: r.id, verdict: 'deny' })}>
                Deny
              </button>
            </div>
          ))}
        </div>
      )}
      {approved.length === 0 && pending.length === 0 && <p className="muted small">Nobody has joined yet. Send them the link above.</p>}
      <div className="list">
        {approved.map((p) => (
          <div key={p.id} className="list-row">
            <span>
              <b>{p.name}</b> <span className="muted small">{plays(p)}</span>
            </span>
            <span className="spacer" />
            {removing === p.id ? (
              <>
                <span className="small">Remove {p.name}? Whoever they play becomes free.</span>
                <button
                  className="btn small danger"
                  onClick={() => {
                    remove.mutate(p.id)
                    setRemoving(null)
                  }}
                >
                  Remove
                </button>
                <button className="btn small" onClick={() => setRemoving(null)}>
                  Cancel
                </button>
              </>
            ) : (
              <button className="btn small" onClick={() => setRemoving(p.id)}>
                Remove…
              </button>
            )}
          </div>
        ))}
      </div>
      {error && <div className="err">{(error as ApiError).message}</div>}
    </section>
  )
}

type Draft = { name: string; ac: string; hp: string; maxHp: string }
const toDraft = (ch?: CharacterDto | NpcDto): Draft => ({ name: ch?.name ?? '', ac: ch ? String(ch.ac) : '', hp: ch ? String(ch.hp) : '', maxHp: ch ? String(ch.maxHp) : '' })

/** Turns the form into a request, or a reason it isn't ready. */
function fromDraft(d: Draft, isNew: boolean, what = 'character'): { body: Record<string, unknown> } | { error: string } {
  const [ac, maxHp] = [Number(d.ac), Number(d.maxHp)]
  if (!d.name.trim()) return { error: `Give the ${what} a name.` }
  if (d.ac === '' || d.maxHp === '' || !Number.isInteger(ac) || !Number.isInteger(maxHp) || maxHp <= 0) return { error: 'Enter AC and max HP.' }
  const hp = d.hp === '' ? (isNew ? maxHp : undefined) : Number(d.hp)
  if (hp !== undefined && (!Number.isInteger(hp) || hp < 0 || hp > maxHp)) return { error: `HP must be between 0 and ${maxHp}.` }
  return { body: { name: d.name.trim(), ac, maxHp, hp } }
}

function Characters({ c }: { c: CampaignView }) {
  const [editing, setEditing] = useState<string | null>(null)
  const [deleting, setDeleting] = useState<string | null>(null)
  const [draft, setDraft] = useState<Draft>(toDraft())
  const [formError, setFormError] = useState<string | null>(null)
  const save = useCampaignAction(c.id, ({ id, body }: { id?: string; body: Record<string, unknown> }) =>
    id ? api('PUT', `/campaigns/${c.id}/characters/${id}`, body) : api('POST', `/campaigns/${c.id}/characters`, body),
  )
  const unassign = useCampaignAction(c.id, (id: string) => api('POST', `/campaigns/${c.id}/characters/${id}/unassign`))
  const del = useCampaignAction(c.id, (id: string) => api('DELETE', `/campaigns/${c.id}/characters/${id}`))
  const error = save.error ?? unassign.error ?? del.error

  function submit(id?: string) {
    const r = fromDraft(draft, !id)
    if ('error' in r) return setFormError(r.error)
    setFormError(null)
    const portraitKey = id ? c.characters.find((ch) => ch.id === id)?.portraitKey : undefined
    save.mutate(
      { id, body: { ...r.body, portraitKey } },
      {
        onSuccess: () => {
          setEditing(null)
          setDraft(toDraft())
        },
      },
    )
  }

  const fields = (
    <>
      <input className="field grow" aria-label="Name" placeholder="Name" value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
      <input className="field n" type="number" aria-label="AC" placeholder="AC" value={draft.ac} onChange={(e) => setDraft({ ...draft, ac: e.target.value })} />
      <input className="field n" type="number" aria-label="HP" placeholder="HP" value={draft.hp} onChange={(e) => setDraft({ ...draft, hp: e.target.value })} />
      <input className="field n" type="number" aria-label="Max HP" placeholder="Max HP" value={draft.maxHp} onChange={(e) => setDraft({ ...draft, maxHp: e.target.value })} />
    </>
  )

  return (
    <section className="card">
      <h3>Characters</h3>
      <p className="muted small">
        Make one for each player. They pick theirs once they're in. HP carries over from fight to fight. Click a portrait to add a picture.
      </p>
      <div className="list">
        {c.characters.map((ch) =>
          editing === ch.id ? (
            <form
              key={ch.id}
              className="list-row"
              onSubmit={(e) => {
                e.preventDefault()
                submit(ch.id)
              }}
            >
              {fields}
              <button className="btn small primary">Save</button>
              <button type="button" className="btn small" onClick={() => setEditing(null)}>
                Cancel
              </button>
              <DndBeyondField campaignId={c.id} ch={ch} />
            </form>
          ) : (
            <div key={ch.id} className="list-row">
              <PortraitPicker
                campaignId={c.id}
                c={ch}
                onUploaded={(portraitKey) => save.mutate({ id: ch.id, body: { name: ch.name, ac: ch.ac, maxHp: ch.maxHp, hp: ch.hp, portraitKey } })}
              />
              <b>{ch.name}</b>
              <span className="muted small num">
                AC {ch.ac} · {ch.hp}/{ch.maxHp} HP
              </span>
              <ExhaustionStepper campaignId={c.id} path={`characters/${ch.id}`} name={ch.name} level={ch.exhaustion} />
              <span className="small">{ch.playerName ? `Played by ${ch.playerName}` : <span className="muted">Not claimed yet</span>}</span>
              <DndBeyondLink url={ch.dndBeyondUrl} className="small" />
              <span className="spacer" />
              {deleting === ch.id ? (
                <>
                  <span className="small">Delete {ch.name}?</span>
                  <button className="btn small danger" onClick={() => del.mutate(ch.id, { onSuccess: () => setDeleting(null) })}>
                    Delete
                  </button>
                  <button className="btn small" onClick={() => setDeleting(null)}>
                    Cancel
                  </button>
                </>
              ) : (
                <>
                  <button
                    className="btn small"
                    onClick={() => {
                      setDraft(toDraft(ch))
                      setFormError(null)
                      setEditing(ch.id)
                    }}
                  >
                    Edit
                  </button>
                  {ch.playerId && (
                    <button className="btn small" onClick={() => unassign.mutate(ch.id)} title="Lets the player choose again">
                      Unassign
                    </button>
                  )}
                  <button className="btn small danger" onClick={() => setDeleting(ch.id)}>
                    Delete…
                  </button>
                </>
              )}
            </div>
          ),
        )}
      </div>
      {editing === null && (
        <form
          className="lrow add-row"
          onSubmit={(e) => {
            e.preventDefault()
            submit()
          }}
        >
          {fields}
          <button className="btn primary">Add character</button>
        </form>
      )}
      {(formError || error) && <div className="err">{formError ?? (error as ApiError).message}</div>}
    </section>
  )
}

/** DM only: NPCs, the DM's other people. Like characters, each is one person whose HP carries over. */
function Npcs({ c }: { c: CampaignView }) {
  const [editing, setEditing] = useState<string | null>(null)
  const [deleting, setDeleting] = useState<string | null>(null)
  const [draft, setDraft] = useState<Draft>(toDraft())
  const [showStats, setShowStats] = useState(false)
  const [formError, setFormError] = useState<string | null>(null)
  const save = useCampaignAction(c.id, ({ id, body }: { id?: string; body: Record<string, unknown> }) =>
    id ? api('PUT', `/campaigns/${c.id}/npcs/${id}`, body) : api('POST', `/campaigns/${c.id}/npcs`, body),
  )
  const del = useCampaignAction(c.id, (id: string) => api('DELETE', `/campaigns/${c.id}/npcs/${id}`))
  const unassign = useCampaignAction(c.id, (id: string) => api('POST', `/campaigns/${c.id}/npcs/${id}/unassign`))
  const error = save.error ?? del.error ?? unassign.error
  const bodyOf = (n: NpcDto) => ({
    name: n.name,
    ac: n.ac,
    maxHp: n.maxHp,
    hp: n.hp,
    portraitKey: n.portraitKey,
    statsVisible: n.statsVisible,
    pickable: n.pickable,
    playerSeesStats: n.playerSeesStats,
  })

  function submit(id?: string) {
    const r = fromDraft(draft, !id, 'NPC')
    if ('error' in r) return setFormError(r.error)
    setFormError(null)
    // Editing keeps the settings the form doesn't show (portrait, who may pick it).
    const existing = id ? c.npcs.find((n) => n.id === id) : undefined
    const kept = existing ? { portraitKey: existing.portraitKey, pickable: existing.pickable, playerSeesStats: existing.playerSeesStats } : {}
    save.mutate(
      { id, body: { ...r.body, ...kept, statsVisible: showStats } },
      {
        onSuccess: () => {
          setEditing(null)
          setDraft(toDraft())
          setShowStats(false)
        },
      },
    )
  }

  const fields = (
    <>
      <input className="field grow" aria-label="NPC name" placeholder="Name" value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
      <input className="field n" type="number" aria-label="NPC AC" placeholder="AC" value={draft.ac} onChange={(e) => setDraft({ ...draft, ac: e.target.value })} />
      <input className="field n" type="number" aria-label="NPC HP" placeholder="HP" value={draft.hp} onChange={(e) => setDraft({ ...draft, hp: e.target.value })} />
      <input className="field n" type="number" aria-label="NPC max HP" placeholder="Max HP" value={draft.maxHp} onChange={(e) => setDraft({ ...draft, maxHp: e.target.value })} />
      <label className="small">
        <input type="checkbox" checked={showStats} onChange={(e) => setShowStats(e.target.checked)} /> Players see AC and HP
      </label>
    </>
  )

  return (
    <section className="card">
      <h3>NPCs</h3>
      <p className="muted small">
        People who aren’t in the party and aren’t monsters: a guide, a rival, a hireling. You run them in fights, and their HP carries over
        like a character’s. Players only see their AC and HP if you tick the box. Players don’t see this list. To let a player play one
        instead of their character (from the next fight), tick “Players can pick”; whoever plays it only sees its AC and HP if you tick
        “Its player sees AC and HP”.
      </p>
      <div className="list">
        {c.npcs.map((n) =>
          editing === n.id ? (
            <form
              key={n.id}
              className="list-row"
              onSubmit={(e) => {
                e.preventDefault()
                submit(n.id)
              }}
            >
              {fields}
              <button className="btn small primary">Save</button>
              <button type="button" className="btn small" onClick={() => setEditing(null)}>
                Cancel
              </button>
            </form>
          ) : (
            <div key={n.id} className="list-row npc-row">
              <PortraitPicker campaignId={c.id} c={n} onUploaded={(portraitKey) => save.mutate({ id: n.id, body: { ...bodyOf(n), portraitKey } })} />
              <b>{n.name}</b>
              <span className="muted small num">
                AC {n.ac} · {n.hp}/{n.maxHp} HP
              </span>
              <ExhaustionStepper campaignId={c.id} path={`npcs/${n.id}`} name={n.name} level={n.exhaustion} />
              <label className="small" title="Whether players see this NPC's AC and HP on the tracker">
                <input
                  type="checkbox"
                  checked={n.statsVisible}
                  onChange={(e) => save.mutate({ id: n.id, body: { ...bodyOf(n), statsVisible: e.target.checked } })}
                />{' '}
                Players see AC and HP
              </label>
              <label className="small" title="Players may choose to play this NPC instead of their character">
                <input
                  type="checkbox"
                  checked={n.pickable}
                  onChange={(e) => save.mutate({ id: n.id, body: { ...bodyOf(n), pickable: e.target.checked } })}
                />{' '}
                Players can pick
              </label>
              <label className="small" title="Whether the player who plays this NPC sees its AC and HP (the rest of the party goes by the box before)">
                <input
                  type="checkbox"
                  checked={n.playerSeesStats}
                  onChange={(e) => save.mutate({ id: n.id, body: { ...bodyOf(n), playerSeesStats: e.target.checked } })}
                />{' '}
                Its player sees AC and HP
              </label>
              {n.playerName && (
                <span className="small">
                  Played by <b>{n.playerName}</b>{' '}
                  <button className="btn small" onClick={() => unassign.mutate(n.id)} title="Back to you; the player picks again">
                    Unassign
                  </button>
                </span>
              )}
              <span className="spacer" />
              {deleting === n.id ? (
                <>
                  <span className="small">Delete {n.name}?</span>
                  <button className="btn small danger" onClick={() => del.mutate(n.id, { onSuccess: () => setDeleting(null) })}>
                    Delete
                  </button>
                  <button className="btn small" onClick={() => setDeleting(null)}>
                    Cancel
                  </button>
                </>
              ) : (
                <>
                  <button
                    className="btn small"
                    onClick={() => {
                      setDraft(toDraft(n))
                      setShowStats(n.statsVisible)
                      setFormError(null)
                      setEditing(n.id)
                    }}
                  >
                    Edit
                  </button>
                  <button className="btn small danger" onClick={() => setDeleting(n.id)}>
                    Delete…
                  </button>
                </>
              )}
            </div>
          ),
        )}
      </div>
      {editing === null && (
        <form
          className="lrow add-row"
          onSubmit={(e) => {
            e.preventDefault()
            submit()
          }}
        >
          {fields}
          <button className="btn primary">Add NPC</button>
        </form>
      )}
      {(formError || error) && <div className="err">{formError ?? (error as ApiError).message}</div>}
    </section>
  )
}

/** DM only: reusable monsters (portrait, AC, HP). Add enemies in the tracker starts from these. */
function Monsters({ c }: { c: CampaignView }) {
  const [editing, setEditing] = useState<string | null>(null)
  const [deleting, setDeleting] = useState<string | null>(null)
  const [draft, setDraft] = useState({ name: '', ac: '', maxHp: '' })
  const [formError, setFormError] = useState<string | null>(null)
  const save = useCampaignAction(c.id, ({ id, body }: { id?: string; body: Record<string, unknown> }) =>
    id ? api('PUT', `/campaigns/${c.id}/monster-templates/${id}`, body) : api('POST', `/campaigns/${c.id}/monster-templates`, body),
  )
  const del = useCampaignAction(c.id, (id: string) => api('DELETE', `/campaigns/${c.id}/monster-templates/${id}`))
  const error = save.error ?? del.error

  function submit(t?: TemplateDto) {
    const [ac, maxHp] = [Number(draft.ac), Number(draft.maxHp)]
    if (!draft.name.trim()) return setFormError('Give the monster a name.')
    if (draft.ac === '' || draft.maxHp === '' || !Number.isInteger(ac) || !Number.isInteger(maxHp) || maxHp <= 0)
      return setFormError('Enter AC and HP.')
    setFormError(null)
    save.mutate(
      { id: t?.id, body: { name: draft.name.trim(), ac, maxHp, portraitKey: t?.portraitKey } },
      {
        onSuccess: () => {
          setEditing(null)
          setDraft({ name: '', ac: '', maxHp: '' })
        },
      },
    )
  }

  const fields = (
    <>
      <input className="field grow" aria-label="Monster name" placeholder="Name" value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
      <input className="field n" type="number" aria-label="Monster AC" placeholder="AC" value={draft.ac} onChange={(e) => setDraft({ ...draft, ac: e.target.value })} />
      <input className="field n" type="number" aria-label="Monster HP" placeholder="HP" value={draft.maxHp} onChange={(e) => setDraft({ ...draft, maxHp: e.target.value })} />
    </>
  )

  return (
    <section className="card">
      <h3>Monsters</h3>
      <p className="muted small">Save the enemies you use often. In a fight, Add enemies fills in their picture, AC and HP.</p>
      <div className="list">
        {c.templates.map((t) =>
          editing === t.id ? (
            <form
              key={t.id}
              className="list-row monster"
              onSubmit={(e) => {
                e.preventDefault()
                submit(t)
              }}
            >
              {fields}
              <button className="btn small primary">Save</button>
              <button type="button" className="btn small" onClick={() => setEditing(null)}>
                Cancel
              </button>
            </form>
          ) : (
            <div key={t.id} className="list-row monster">
              <PortraitPicker
                campaignId={c.id}
                c={t}
                onUploaded={(portraitKey) => save.mutate({ id: t.id, body: { name: t.name, ac: t.ac, maxHp: t.maxHp, portraitKey } })}
              />
              <b>{t.name}</b>
              <span className="muted small num">
                AC {t.ac} · {t.maxHp} HP
              </span>
              <span className="spacer" />
              {deleting === t.id ? (
                <>
                  <span className="small">Delete {t.name}?</span>
                  <button className="btn small danger" onClick={() => del.mutate(t.id, { onSuccess: () => setDeleting(null) })}>
                    Delete
                  </button>
                  <button className="btn small" onClick={() => setDeleting(null)}>
                    Cancel
                  </button>
                </>
              ) : (
                <>
                  <button
                    className="btn small"
                    onClick={() => {
                      setDraft({ name: t.name, ac: String(t.ac), maxHp: String(t.maxHp) })
                      setFormError(null)
                      setEditing(t.id)
                    }}
                  >
                    Edit
                  </button>
                  <button className="btn small danger" onClick={() => setDeleting(t.id)}>
                    Delete…
                  </button>
                </>
              )}
            </div>
          ),
        )}
      </div>
      {editing === null && (
        <form
          className="lrow add-row"
          onSubmit={(e) => {
            e.preventDefault()
            submit()
          }}
        >
          {fields}
          <button className="btn primary">Add monster</button>
        </form>
      )}
      {(formError || error) && <div className="err">{formError ?? (error as ApiError).message}</div>}
    </section>
  )
}

// ======================= Player =======================

function PlayerView({ c }: { c: CampaignView }) {
  const me = c.me!
  if (me.status === 'PENDING') {
    return (
      <section className="wait-card">
        <b>Waiting for the DM to let you in</b>
        You joined as {me.name}. This page updates by itself.
      </section>
    )
  }
  const mine = c.characters.find((ch) => ch.id === me.characterId)
  const myNpc = c.playableNpcs.find((n) => n.mine)
  if (!mine && !myNpc) return <ChooseCharacter c={c} />
  return (
    <>
      {c.encounters.map((e) => (
        <section key={e.id} className="card fight-on">
          <div className="lrow">
            <span>
              <b>{e.name}</b>{' '}
              <span className="muted small">{e.status === 'ACTIVE' ? 'is under way' : 'is starting: initiative is being rolled'}</span>
            </span>
            <span className="spacer" />
            <Link className="btn primary" to={`/combat/${e.id}`}>
              Join the fight ▶
            </Link>
          </div>
        </section>
      ))}
      {mine ? <MyCharacter c={c} ch={mine} /> : myNpc && <MyNpc c={c} npc={myNpc} />}
      <SwitchCard c={c} />
      <section className="card">
        <h3>The party</h3>
        <div className="list">
          {c.characters
            .filter((ch) => ch.id !== mine?.id)
            .map((ch) => (
              <div key={ch.id} className="list-row">
                <Portrait c={ch} size="mini" />
                <b>{ch.name}</b>
                <span className="muted small num">
                  AC {ch.ac} · {ch.hp}/{ch.maxHp} HP
                </span>
                <span className="small muted">{ch.playerName ?? 'Not claimed yet'}</span>
                <DndBeyondLink url={ch.dndBeyondUrl} className="small" />
              </div>
            ))}
        </div>
      </section>
      {c.encounters.length === 0 && <p className="muted small">When the DM starts a fight, it opens from here.</p>}
    </>
  )
}

/** Free characters and the NPCs the DM lets players pick: the choices for a first pick or a switch. */
function useChoices(c: CampaignView) {
  return {
    characters: c.characters.filter((ch) => !ch.playerId),
    npcs: c.playableNpcs.filter((n) => !n.mine),
  }
}

type Choice = { kind: SeatKind; id: string; name: string }

/** The grid of characters and pickable NPCs. NPCs never show their stats here. */
function PickGrid({ c, picked, onPick }: { c: CampaignView; picked: Choice | null; onPick: (p: Choice) => void }) {
  const { characters, npcs } = useChoices(c)
  return (
    <>
      <div className="pick-grid">
        {characters.map((ch) => (
          <button key={ch.id} className="pick" aria-pressed={picked?.id === ch.id} onClick={() => onPick({ kind: 'CHARACTER', id: ch.id, name: ch.name })}>
            <Portrait c={ch} />
            <b>{ch.name}</b>
            <span className="muted small num">
              AC {ch.ac} · {ch.maxHp} HP
            </span>
          </button>
        ))}
      </div>
      {npcs.length > 0 && (
        <>
          <h4 className="small muted">NPCs the DM lets you play</h4>
          <div className="pick-grid">
            {npcs.map((n) => (
              <button key={n.id} className="pick" aria-pressed={picked?.id === n.id} onClick={() => onPick({ kind: 'NPC', id: n.id, name: n.name })}>
                <Portrait c={n} />
                <b>{n.name}</b>
                <span className="tag">NPC</span>
              </button>
            ))}
          </div>
        </>
      )}
    </>
  )
}

function ChooseCharacter({ c }: { c: CampaignView }) {
  const [picked, setPicked] = useState<Choice | null>(null)
  const claim = useCampaignAction(c.id, (p: Choice) =>
    api('POST', `/campaigns/${c.id}/${p.kind === 'NPC' ? 'npcs' : 'characters'}/${p.id}/claim`),
  )
  const { characters, npcs } = useChoices(c)
  return (
    <section className="card">
      <h3>Choose your character</h3>
      <p className="muted small">Pick who you play. To change later, you ask the DM.</p>
      {characters.length === 0 && npcs.length === 0 && (
        <p className="muted">The DM hasn’t made a character for you yet. This page updates by itself.</p>
      )}
      <PickGrid c={c} picked={picked} onPick={setPicked} />
      {picked && (
        <div className="lrow">
          <span className="spacer" />
          <button className="btn primary" disabled={claim.isPending} onClick={() => claim.mutate(picked)}>
            I’m {picked.name}
          </button>
        </div>
      )}
      {claim.error && <div className="err">{(claim.error as ApiError).message}</div>}
    </section>
  )
}

/** Ask the DM to play someone else, or see (and take back) the request already waiting. */
function SwitchCard({ c }: { c: CampaignView }) {
  const [open, setOpen] = useState(false)
  const [picked, setPicked] = useState<Choice | null>(null)
  const ask = useCampaignAction(c.id, (p: Choice) => api('POST', `/campaigns/${c.id}/switch-request`, { kind: p.kind, targetId: p.id }))
  const cancel = useCampaignAction(c.id, () => api('DELETE', `/campaigns/${c.id}/switch-request`))
  const waiting = c.switchRequests[0]
  const { characters, npcs } = useChoices(c)
  const error = ask.error ?? cancel.error

  if (waiting) {
    return (
      <section className="card">
        <div className="lrow">
          <span>
            Waiting for the DM to let you switch to <b>{waiting.targetName}</b>. It applies from the next fight.
          </span>
          <span className="spacer" />
          <button className="btn small" disabled={cancel.isPending} onClick={() => cancel.mutate(undefined)}>
            Take it back
          </button>
        </div>
        {error && <div className="err">{(error as ApiError).message}</div>}
      </section>
    )
  }
  if (!open) {
    if (characters.length === 0 && npcs.length === 0) return null
    return (
      <div className="lrow">
        <span className="spacer" />
        <button className="btn small" onClick={() => setOpen(true)}>
          Switch…
        </button>
      </div>
    )
  }
  return (
    <section className="card">
      <h3>Switch to someone else</h3>
      <p className="muted small">The DM approves it. A fight that’s already going keeps who you are now; the switch shows from the next one.</p>
      <PickGrid c={c} picked={picked} onPick={setPicked} />
      <div className="lrow">
        <span className="spacer" />
        <button className="btn" onClick={() => setOpen(false)}>
          Cancel
        </button>
        <button
          className="btn primary"
          disabled={!picked || ask.isPending}
          onClick={() => picked && ask.mutate(picked, { onSuccess: () => setOpen(false) })}
        >
          {picked ? `Ask to play ${picked.name}` : 'Pick someone'}
        </button>
      </div>
      {error && <div className="err">{(error as ApiError).message}</div>}
    </section>
  )
}

/** The NPC a player plays. AC and HP only when the DM lets its player see them; then they can set its HP like a character's. */
function MyNpc({ c, npc }: { c: CampaignView; npc: PlayerNpcDto }) {
  const [text, setText] = useState('')
  const setHp = useCampaignAction(c.id, (hp: number) => api('PATCH', `/campaigns/${c.id}/npcs/${npc.id}/hp`, { hp }))
  const known = npc.hp !== null && npc.maxHp !== null
  return (
    <section className="card mine">
      <div className="mine-row">
        <Portrait c={npc} />
        <div className="grow">
          <div className="name-lg">
            {npc.name} <span className="tag">NPC</span> <span className="tag you">You</span>
          </div>
          {known ? (
            <MyStats campaignId={c.id} path={`npcs/${npc.id}`} ac={npc.ac!} maxHp={npc.maxHp!} exhaustion={npc.exhaustion} />
          ) : (
            <div className="muted small">The DM keeps this NPC’s AC and HP to themselves. The party can’t see them either.</div>
          )}
        </div>
        {known && (
          <form
            className="lrow"
            onSubmit={(e) => {
              e.preventDefault()
              const next = applyHpEdit(text, npc.hp!, npc.maxHp!)
              if (next !== null) setHp.mutate(next, { onSuccess: () => setText('') })
            }}
          >
            <span className="num hp-lg">
              {npc.hp}
              <span className="muted">/{npc.maxHp}</span>
            </span>
            <input className="field n" aria-label="Change its HP" placeholder="-5, +3, =20" value={text} onChange={(e) => setText(e.target.value)} />
            <button className="btn small">Set HP</button>
          </form>
        )}
      </div>
      {setHp.error && <div className="err">{(setHp.error as ApiError).message}</div>}
    </section>
  )
}

function MyCharacter({ c, ch }: { c: CampaignView; ch: CharacterDto }) {
  const [text, setText] = useState('')
  const [saved, setSaved] = useState(false)
  const setHp = useCampaignAction(c.id, (hp: number) => api('PATCH', `/campaigns/${c.id}/characters/${ch.id}/hp`, { hp }))
  const pct = Math.round((ch.hp / ch.maxHp) * 100)
  const level = pct > 50 ? 'high' : pct > 25 ? 'mid' : 'low'

  function submit() {
    const next = applyHpEdit(text, ch.hp, ch.maxHp)
    if (next === null) return
    setHp.mutate(next, {
      onSuccess: () => {
        setText('')
        setSaved(true)
        setTimeout(() => setSaved(false), 1500)
      },
    })
  }

  return (
    <section className="card mine">
      <div className="mine-row">
        <Portrait c={ch} />
        <div className="grow">
          <div className="name-lg">
            {ch.name} <span className="tag you">You</span>
          </div>
          <MyStats campaignId={c.id} path={`characters/${ch.id}`} ac={ch.ac} maxHp={ch.maxHp} exhaustion={ch.exhaustion} />
          <div className="hpbar-lg">
            <i className={level} style={{ width: `${pct}%` }} />
          </div>
        </div>
        <form
          className="lrow"
          onSubmit={(e) => {
            e.preventDefault()
            submit()
          }}
        >
          <span className="num hp-lg">
            {ch.hp}
            <span className="muted">/{ch.maxHp}</span>
          </span>
          <input className="field n" aria-label="Change your HP" placeholder="-5, +3, =20" value={text} onChange={(e) => setText(e.target.value)} />
          <button className="btn small">Set HP</button>
          {saved && <span className="ok small">✓ Saved</span>}
        </form>
      </div>
      {setHp.error && <div className="err">{(setHp.error as ApiError).message}</div>}
      <p className="muted small">
        Paste your D&amp;D Beyond character link so you and the DM can open your sheet from the tracker. The sheet’s sharing must allow
        it to be viewed.
      </p>
      <DndBeyondField campaignId={c.id} ch={ch} />
    </section>
  )
}

/**
 * A player's own AC and max HP (after a level-up, or a new shield), with an Edit button. Exhaustion is shown
 * but set by the DM between fights; in a fight it's a status on the tracker.
 */
function MyStats({ campaignId, path, ac, maxHp, exhaustion }: { campaignId: string; path: string; ac: number; maxHp: number; exhaustion: number }) {
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState({ ac: '', maxHp: '' })
  const save = useCampaignAction(campaignId, (body: { ac: number; maxHp: number }) => api('PATCH', `/campaigns/${campaignId}/${path}/stats`, body))
  if (!editing) {
    return (
      <div className="muted small lrow">
        <span className="num">
          AC {ac} · max HP {maxHp}
          {exhaustion > 0 && ` · Exhaustion ${exhaustion}`}
        </span>
        <button
          className="btn small"
          onClick={() => {
            setDraft({ ac: String(ac), maxHp: String(maxHp) })
            setEditing(true)
          }}
        >
          Edit
        </button>
      </div>
    )
  }
  return (
    <form
      className="lrow"
      onSubmit={(e) => {
        e.preventDefault()
        save.mutate({ ac: Number(draft.ac), maxHp: Number(draft.maxHp) }, { onSuccess: () => setEditing(false) })
      }}
    >
      <input className="field n" type="number" aria-label="Your AC" placeholder="AC" value={draft.ac} onChange={(e) => setDraft({ ...draft, ac: e.target.value })} />
      <input className="field n" type="number" aria-label="Your max HP" placeholder="Max HP" value={draft.maxHp} onChange={(e) => setDraft({ ...draft, maxHp: e.target.value })} />
      <button className="btn small primary" disabled={save.isPending}>
        Save
      </button>
      <button type="button" className="btn small" onClick={() => setEditing(false)}>
        Cancel
      </button>
      {save.error && <span className="err">{(save.error as ApiError).message}</span>}
    </form>
  )
}

/** DM only: exhaustion between fights (a long rest takes one level off). In a fight it's a status on the tracker. */
function ExhaustionStepper({ campaignId, path, name, level }: { campaignId: string; path: string; name: string; level: number }) {
  const set = useCampaignAction(campaignId, (next: number) => api('PATCH', `/campaigns/${campaignId}/${path}/exhaustion`, { level: next }))
  return (
    <span className="small lrow exhaustion" title="Carries over between fights. A long rest takes one level off.">
      Exhaustion <b className="num">{level}</b>
      <button className="btn small" aria-label={`Lower ${name}’s exhaustion`} disabled={level === 0 || set.isPending} onClick={() => set.mutate(level - 1)}>
        −
      </button>
      <button className="btn small" aria-label={`Raise ${name}’s exhaustion`} disabled={level >= 6 || set.isPending} onClick={() => set.mutate(level + 1)}>
        +
      </button>
    </span>
  )
}
