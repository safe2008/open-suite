import { useEffect, useRef, useState, type ReactNode } from 'react'
import { getPayloadLists, startAttack, type AttackOptions, type GrepMatch, type PayloadListGroup, type Redirects, type ResourcePool } from './api'
import { MARK, parts, retype } from './edit'
import { Clock, Gear, Section } from './icons'
import { useKept } from './kept'
import {
  ATTACK_TYPES,
  changeDraft,
  closeDraft,
  DEFAULT_ENCODE,
  NEW_SET,
  setsNeeded,
  type AttackType,
  type Draft,
  type PayloadSet,
} from './intruder'

type Panel = 'Payloads' | 'Resource pool' | 'Settings'
const PANELS: Panel[] = ['Payloads', 'Resource pool', 'Settings']

interface Props {
  draft: Draft
  onStarted: (id: number) => void
}

export function IntruderConfig({ draft, onStarted }: Props) {
  const { id, target, updateHost, request, type, sets } = draft
  const box = useRef<HTMLTextAreaElement>(null)
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const [panel, setPanel] = useKept<Panel | ''>('intruder-panel', ['', ...PANELS], 'Payloads')
  const [position, setPosition] = useState(0)
  const positions = Math.floor(request.text.split(MARK).length / 2)
  const needed = setsNeeded(type, positions)
  const used = Array.from({ length: needed }, (_, i) => sets[i] ?? NEW_SET)
  const at = Math.min(position, needed - 1)

  const edit = (text: string) => changeDraft(id, { request: retype(request, text) })
  const mark = () => {
    const { selectionStart: from, selectionEnd: to } = box.current!
    edit(request.text.slice(0, from) + MARK + request.text.slice(from, to) + MARK + request.text.slice(to))
  }
  const setSet = (to: Partial<PayloadSet>) =>
    changeDraft(id, { sets: Array.from({ length: Math.max(sets.length, needed) }, (_, k) => (k === at ? { ...used[at], ...to } : (sets[k] ?? NEW_SET))) })

  const start = async () => {
    setBusy(true)
    setProblem('')
    try {
      onStarted(await startAttack({ target, type, updateHost, request: parts(request), pool: draft.pool, options: draft.options, grep: draft.grep, sets: used }))
    } catch (failure: unknown) {
      setProblem(failure instanceof Error ? failure.message : 'The attack was not started.')
    }
    setBusy(false)
  }

  return (
    <main className="intruder">
      <section className="contents" aria-label="Positions">
        <div className="bar">
          <select aria-label="Attack type" value={type} onChange={(e) => changeDraft(id, { type: e.target.value as AttackType })}>
            {Object.entries(ATTACK_TYPES).map(([value, [label]]) => (
              <option key={value} value={value}>
                {label} attack
              </option>
            ))}
          </select>
          <button type="button" className="primary" disabled={busy} onClick={() => void start()}>
            Start attack
          </button>
          <span className="grow" />
          <button type="button" onClick={() => closeDraft(id)}>
            Close tab
          </button>
        </div>
        <p className="note-line quiet">{ATTACK_TYPES[type][1]}</p>
        <div className="bar">
          <label className="where">
            Target
            <input type="text" className="target" spellCheck={false} value={target} onChange={(e) => changeDraft(id, { target: e.target.value })} />
          </label>
          <label className="check">
            <input type="checkbox" checked={updateHost} onChange={(e) => changeDraft(id, { updateHost: e.target.checked })} /> Update Host header to match target
          </label>
        </div>
        <div className="bar positions-bar">
          <span>Positions</span>
          <button type="button" onClick={mark}>
            Add {MARK}
          </button>
          <button type="button" disabled={!request.text.includes(MARK)} onClick={() => edit(request.text.replaceAll(MARK, ''))}>
            Clear {MARK}
          </button>
          <span className="grow" />
          <span className="quiet">
            {positions} {positions === 1 ? 'position' : 'positions'}
          </span>
        </div>
        {problem && (
          <p className="note" role="alert">
            {problem}
          </p>
        )}
        <textarea ref={box} className="editor" aria-label="Request with positions" spellCheck={false} value={request.text} onChange={(e) => edit(e.target.value)} />
      </section>
      {panel === 'Payloads' && (
        <Payloads
          needed={needed}
          position={at}
          onPosition={setPosition}
          set={used[at]}
          onSet={setSet}
          positions={positions}
          type={type}
          onClose={() => setPanel('')}
        />
      )}
      {panel === 'Resource pool' && <PoolPanel pool={draft.pool} onPool={(pool) => changeDraft(id, { pool })} onClose={() => setPanel('')} />}
      {panel === 'Settings' && (
        <SettingsPanel options={draft.options} grep={draft.grep} onOptions={(options) => changeDraft(id, { options })} onGrep={(grep) => changeDraft(id, { grep })} onClose={() => setPanel('')} />
      )}
      <div className="rail" role="group" aria-label="Attack panels">
        {PANELS.map((p) => (
          <button type="button" key={p} aria-pressed={panel === p} aria-label={p} title={p} onClick={() => setPanel(panel === p ? '' : p)}>
            {p === 'Payloads' ? <Section /> : p === 'Resource pool' ? <Clock /> : <Gear />}
          </button>
        ))}
      </div>
    </main>
  )
}

function SidePanel({ title, onClose, children }: { title: string; onClose: () => void; children: ReactNode }) {
  return (
    <aside className="side-panel" aria-label={title}>
      <div className="title">
        <h2>{title}</h2>
        <span className="grow" />
        <button type="button" className="icon" aria-label={`Close ${title}`} onClick={onClose}>
          ✕
        </button>
      </div>
      <div className="side-body">{children}</div>
    </aside>
  )
}

interface PayloadsProps {
  needed: number
  position: number
  onPosition: (i: number) => void
  set: PayloadSet
  onSet: (to: Partial<PayloadSet>) => void
  positions: number
  type: AttackType
  onClose: () => void
}

function Payloads({ needed, position, onPosition, set, onSet, positions, type, onClose }: PayloadsProps) {
  const count = payloadCount(set)
  const requests = requestCount(type, positions, count)
  return (
    <SidePanel title="Payloads" onClose={onClose}>
      {needed > 1 && (
        <label className="row">
          Payload position:
          <select aria-label="Payload position" value={position} onChange={(e) => onPosition(Number(e.target.value))}>
            {Array.from({ length: needed }, (_, i) => (
              <option key={i} value={i}>
                Position {i + 1}
              </option>
            ))}
          </select>
        </label>
      )}
      <label className="row">
        Payload type:
        <select aria-label="Payload type" value={set.kind} onChange={(e) => onSet({ kind: e.target.value as PayloadSet['kind'] })}>
          <option value="list">Simple list</option>
          <option value="numbers">Numbers</option>
        </select>
      </label>
      <p className="row counts">
        <span>Payload count:</span> <strong>{count.toLocaleString()}</strong>
      </p>
      <p className="row counts">
        <span>Request count:</span> <strong>{requests.toLocaleString()}</strong>
      </p>
      <section className="group" aria-label="Payload configuration">
        <h3>Payload configuration</h3>
        {set.kind === 'list' ? (
          <>
            <p className="quiet">A plain list of strings, each used as a payload.</p>
            <textarea rows={8} aria-label="Payloads, this position" placeholder="One payload to a line" spellCheck={false} value={set.list} onChange={(e) => onSet({ list: e.target.value })} />
            <div className="buttons">
              <button type="button" onClick={() => onSet({ list: dedupe(set.list) })} disabled={!set.list.trim()}>
                Deduplicate
              </button>
              <button type="button" onClick={() => onSet({ list: '' })} disabled={!set.list}>
                Clear
              </button>
            </div>
            <AddFromList onAdd={(items) => onSet({ list: append(set.list, items) })} />
          </>
        ) : (
          <div className="numbers">
            {(['from', 'to', 'step'] as const).map((key) => (
              <label key={key}>
                {key} <input type="text" inputMode="decimal" size={7} value={set[key]} onChange={(e) => onSet({ [key]: e.target.value })} />
              </label>
            ))}
            <label>
              <input type="checkbox" checked={set.hex} onChange={(e) => onSet({ hex: e.target.checked })} /> Hex
            </label>
          </div>
        )}
      </section>
      <section className="group" aria-label="Payload encoding">
        <h3>Payload encoding</h3>
        <label className="check">
          <input type="checkbox" checked={set.encode !== ''} onChange={(e) => onSet({ encode: e.target.checked ? DEFAULT_ENCODE : '' })} /> URL-encode these characters:
        </label>
        <input type="text" aria-label="Characters to URL-encode" spellCheck={false} className="encode" disabled={set.encode === ''} value={set.encode} onChange={(e) => onSet({ encode: e.target.value })} />
      </section>
    </SidePanel>
  )
}

function AddFromList({ onAdd }: { onAdd: (items: string[]) => void }) {
  const [groups, setGroups] = useState<PayloadListGroup[] | null>(null)
  const [problem, setProblem] = useState('')
  useEffect(() => {
    const abort = new AbortController()
    getPayloadLists(abort.signal).then(
      (data) => setGroups(data.groups),
      (e: Error) => {
        if (!abort.signal.aborted) setProblem(e.message)
      },
    )
    return () => abort.abort()
  }, [])
  if (problem) return <p className="note">{problem}</p>
  return (
    <select
      aria-label="Add from list"
      value=""
      disabled={!groups}
      onChange={(e) => {
        const list = groups?.flatMap((g) => g.lists).find((l) => l.name === e.target.value)
        if (list) onAdd(list.items)
        e.target.value = ''
      }}
    >
      <option value="">Add from list…</option>
      {groups?.map((group) => (
        <optgroup key={group.name} label={group.name}>
          {group.lists.map((list) => (
            <option key={list.name} value={list.name} title={list.description}>
              {list.name}
            </option>
          ))}
        </optgroup>
      ))}
    </select>
  )
}

function PoolPanel({ pool, onPool, onClose }: { pool: ResourcePool; onPool: (pool: ResourcePool) => void; onClose: () => void }) {
  return (
    <SidePanel title="Resource pool" onClose={onClose}>
      <p className="quiet">How many requests the attack sends at once, and how long it waits between them.</p>
      <label className="row">
        Maximum concurrent requests:
        <input type="text" inputMode="numeric" aria-label="Maximum concurrent requests" size={6} value={pool.concurrent} onChange={(e) => onPool({ ...pool, concurrent: number(e.target.value, pool.concurrent) })} />
      </label>
      <label className="row">
        Delay between requests:
        <span>
          <input type="text" inputMode="numeric" aria-label="Delay between requests" size={6} value={pool.delayMs} onChange={(e) => onPool({ ...pool, delayMs: number(e.target.value, pool.delayMs) })} /> milliseconds
        </span>
      </label>
    </SidePanel>
  )
}

const REDIRECTS: [Redirects, string][] = [
  ['never', 'Never'],
  ['onsite', 'On-site only'],
  ['inscope', 'In-scope only'],
  ['always', 'Always'],
]

interface SettingsProps {
  options: AttackOptions
  grep: GrepMatch
  onOptions: (options: AttackOptions) => void
  onGrep: (grep: GrepMatch) => void
  onClose: () => void
}

function SettingsPanel({ options, grep, onOptions, onGrep, onClose }: SettingsProps) {
  return (
    <SidePanel title="Settings" onClose={onClose}>
      <section className="group" aria-label="Attack results">
        <h3>Attack results</h3>
        <label className="check">
          <input type="checkbox" checked={options.storeResponses} onChange={(e) => onOptions({ ...options, storeResponses: e.target.checked })} /> Store responses
        </label>
        <label className="check">
          <input type="checkbox" checked={options.baseline} onChange={(e) => onOptions({ ...options, baseline: e.target.checked })} /> Make an unmodified baseline request
        </label>
      </section>
      <section className="group" aria-label="Error handling">
        <h3>Error handling</h3>
        <label className="row">
          Retries on network failure:
          <input type="text" inputMode="numeric" aria-label="Retries on network failure" size={4} value={options.retries} onChange={(e) => onOptions({ ...options, retries: number(e.target.value, options.retries) })} />
        </label>
      </section>
      <section className="group" aria-label="Redirections">
        <h3>Redirections</h3>
        {REDIRECTS.map(([value, label]) => (
          <label className="check" key={value}>
            <input type="radio" name="redirects" checked={options.redirects === value} onChange={() => onOptions({ ...options, redirects: value })} /> {label}
          </label>
        ))}
      </section>
      <section className="group" aria-label="Grep - Match">
        <h3>Grep · Match</h3>
        <p className="quiet">Flag each result whose response holds one of these, one to a line. Each becomes a column.</p>
        <label className="check">
          <input type="checkbox" checked={grep.enabled} onChange={(e) => onGrep({ ...grep, enabled: e.target.checked })} /> Flag responses matching these expressions
        </label>
        <textarea rows={6} aria-label="Grep match expressions" spellCheck={false} disabled={!grep.enabled} value={grep.items} onChange={(e) => onGrep({ ...grep, items: e.target.value })} />
        <label className="check">
          <input type="checkbox" checked={grep.regex} disabled={!grep.enabled} onChange={(e) => onGrep({ ...grep, regex: e.target.checked })} /> Each is a regular expression
        </label>
        <label className="check">
          <input type="checkbox" checked={grep.caseSensitive} disabled={!grep.enabled} onChange={(e) => onGrep({ ...grep, caseSensitive: e.target.checked })} /> Case-sensitive match
        </label>
        <label className="check">
          <input type="checkbox" checked={grep.excludeHeaders} disabled={!grep.enabled} onChange={(e) => onGrep({ ...grep, excludeHeaders: e.target.checked })} /> Exclude HTTP headers
        </label>
      </section>
    </SidePanel>
  )
}

function number(text: string, fallback: number): number {
  const n = Number(text.trim())
  return text.trim() === '' ? 0 : Number.isFinite(n) ? n : fallback
}

function payloadCount(set: PayloadSet): number {
  if (set.kind === 'list') return set.list.replace(/\n$/, '').split('\n').filter((line, _i, all) => all.length > 1 || line !== '').length
  const [from, to, step] = [Number(set.from), Number(set.to), Number(set.step)]
  if (!Number.isFinite(from) || !Number.isFinite(to) || !Number.isFinite(step) || step === 0) return 0
  return Math.floor(Math.abs(to - from) / Math.abs(step)) + 1
}

function requestCount(type: AttackType, positions: number, count: number): number {
  if (positions === 0) return 0
  switch (type) {
    case 'SNIPER':
      return positions * count
    case 'BATTERING_RAM':
    case 'PITCHFORK':
      return count
    case 'CLUSTER_BOMB':
      return count ** positions
  }
}

function dedupe(list: string): string {
  return [...new Set(list.replace(/\n$/, '').split('\n'))].join('\n')
}

function append(list: string, items: string[]): string {
  const have = new Set(list.split('\n'))
  const fresh = items.filter((item) => !have.has(item))
  const base = list.replace(/\n$/, '')
  return [base, ...fresh].filter(Boolean).join('\n') + (fresh.length ? '\n' : '')
}

export { payloadCount, requestCount }
