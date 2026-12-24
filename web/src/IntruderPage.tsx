import { useCallback, useRef, useState } from 'react'
import { changeAttack, getAttack, getAttackMessage, getAttacks, startAttack, type Attack, type AttackResults, type SortKey } from './api'
import { utf8 } from './bytes'
import { MARK, parts, retype } from './edit'
import { ATTACK_TYPES, changeDraft, closeDraft, NEW_SET, sendToIntruder, setsNeeded, useDrafts, type AttackType, type Draft, type PayloadSet } from './intruder'
import { useAction, useLiveData, type Live } from './live'
import { MessageView } from './MessageView'

const NO_ATTACKS: { attacks: Attack[] } = { attacks: [] }
const EXAMPLE = 'GET /?id=1 HTTP/1.1\r\nHost: example.com\r\n\r\n'

type Shown = { attack: number } | { draft: number } | null

export function IntruderPage({ live }: { live: Live }) {
  const drafts = useDrafts()
  const { data, problem } = useLiveData(live, 'attacks', getAttacks, NO_ATTACKS)
  const [shown, setShown] = useState<Shown>(null)
  const [failure, act] = useAction()
  const attack = shown && 'attack' in shown ? data.attacks.find((a) => a.id === shown.attack) : undefined
  const draft = attack ? undefined : (drafts.find((d) => shown && 'draft' in shown && d.id === shown.draft) ?? drafts.at(-1))

  return (
    <>
      <div className="tabs" role="group" aria-label="Intruder tabs">
        {drafts.map((d) => (
          <button type="button" key={d.id} aria-pressed={d === draft} title={d.target} onClick={() => setShown({ draft: d.id })}>
            {d.id}
          </button>
        ))}
        <button type="button" onClick={() => setShown({ draft: sendToIntruder('https://example.com', utf8(EXAMPLE)) })}>
          New tab
        </button>
        {data.attacks.map((a) => (
          <button type="button" key={a.id} aria-pressed={a === attack} title={a.target} onClick={() => setShown({ attack: a.id })}>
            Attack {a.id} <small className="quiet">{a.state === 'Running' ? `${a.done} of ${a.total}` : a.state}</small>
          </button>
        ))}
      </div>
      {(failure || problem) && (
        <p className="note" role="alert">
          {failure || problem}
        </p>
      )}
      {attack && <Results key={attack.id} live={live} attack={attack} onAct={act} />}
      {draft && <Configuration key={draft.id} draft={draft} onStarted={(id) => setShown({ attack: id })} />}
      {!attack && !draft && (
        <main>
          <p className="empty">Choose a request in the history and send it here, or start with a new tab.</p>
        </main>
      )}
    </>
  )
}

function Configuration({ draft, onStarted }: { draft: Draft; onStarted: (id: number) => void }) {
  const { id, target, request, type, sets } = draft
  const box = useRef<HTMLTextAreaElement>(null)
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const positions = Math.floor(request.text.split(MARK).length / 2)
  const needed = setsNeeded(type, positions)
  const used = Array.from({ length: needed }, (_, i) => sets[i] ?? NEW_SET)

  const edit = (text: string) => changeDraft(id, { request: retype(request, text) })
  const mark = () => {
    const { selectionStart: from, selectionEnd: to } = box.current!
    edit(request.text.slice(0, from) + MARK + request.text.slice(from, to) + MARK + request.text.slice(to))
  }
  const start = async () => {
    setBusy(true)
    setProblem('')
    try {
      onStarted(await startAttack({ target, type, request: parts(request), sets: used }))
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
          <span className="grow" />
          <button type="button" className="primary" disabled={busy} onClick={() => void start()}>
            Start attack
          </button>
          <button type="button" onClick={() => closeDraft(id)}>
            Close tab
          </button>
        </div>
        <p className="note-line quiet">{ATTACK_TYPES[type][1]}</p>
        {problem && (
          <p className="note" role="alert">
            {problem}
          </p>
        )}
        <div className="bar">
          <label>
            Target <input type="text" className="target" spellCheck={false} value={target} onChange={(e) => changeDraft(id, { target: e.target.value })} />
          </label>
          <button type="button" onClick={mark}>
            Add {MARK}
          </button>
          <button type="button" disabled={!request.text.includes(MARK)} onClick={() => edit(request.text.replaceAll(MARK, ''))}>
            Clear {MARK}
          </button>
        </div>
        <textarea ref={box} className="editor" aria-label="Request with positions" spellCheck={false} value={request.text} onChange={(e) => edit(e.target.value)} />
      </section>
      <section className="payloads" aria-label="Payloads">
        <h2>Payloads</h2>
        <p className="quiet">
          {positions === 0 ? `Select part of the request and choose "Add ${MARK}" to mark a position.` : `${positions} ${positions === 1 ? 'position' : 'positions'}`}
        </p>
        {used.map((set, i) => (
          <PayloadSetEditor
            key={i}
            name={needed === 1 ? 'All positions' : `Position ${i + 1}`}
            set={set}
            onChange={(to) => changeDraft(id, { sets: Array.from({ length: Math.max(sets.length, needed) }, (_, k) => (k === i ? { ...set, ...to } : (sets[k] ?? NEW_SET))) })}
          />
        ))}
      </section>
    </main>
  )
}

function PayloadSetEditor({ name, set, onChange }: { name: string; set: PayloadSet; onChange: (to: Partial<PayloadSet>) => void }) {
  return (
    <fieldset>
      <legend>{name}</legend>
      <select aria-label={`Payload type, ${name}`} value={set.kind} onChange={(e) => onChange({ kind: e.target.value as PayloadSet['kind'] })}>
        <option value="list">Simple list</option>
        <option value="numbers">Numbers</option>
      </select>
      {set.kind === 'list' ? (
        <textarea rows={8} aria-label={`Payloads, ${name}`} placeholder="One payload to a line" spellCheck={false} value={set.list} onChange={(e) => onChange({ list: e.target.value })} />
      ) : (
        <div className="numbers">
          {(['from', 'to', 'step'] as const).map((key) => (
            <label key={key}>
              {key} <input type="text" inputMode="decimal" size={7} value={set[key]} onChange={(e) => onChange({ [key]: e.target.value })} />
            </label>
          ))}
          <label>
            <input type="checkbox" checked={set.hex} onChange={(e) => onChange({ hex: e.target.checked })} /> Hex
          </label>
        </div>
      )}
    </fieldset>
  )
}

const COLUMNS: readonly [SortKey, string, string][] = [
  ['number', 'Request', 'number'],
  ['payload', 'Payload', ''],
  ['status', 'Status', 'status'],
  ['length', 'Length', 'size'],
  ['millis', 'Time (ms)', 'size'],
]

function Results({ live, attack: { id, state, total, done, type, target }, onAct }: { live: Live; attack: Attack; onAct: (action: Promise<unknown>) => void }) {
  const [sort, setSort] = useState<{ by: SortKey; down: boolean }>({ by: 'number', down: false })
  const [text, setText] = useState('')
  const [chosen, setChosen] = useState<number | null>(null)
  const load = useCallback((signal: AbortSignal) => getAttack(id, sort.by, sort.down, text, signal), [id, sort, text])
  const { data } = useLiveData<AttackResults | null>(live, 'attacks', load, null)
  const results = data?.results ?? []
  const over = state === 'Finished' || state === 'Stopped'

  return (
    <>
      <div className="bar">
        <strong>
          {type} on {target}
        </strong>
        <progress value={done} max={Math.max(1, total)} aria-label="Requests sent" />
        <span role="status">
          {state}, {done.toLocaleString()} of {total.toLocaleString()}
        </span>
        <span className="grow" />
        <input type="search" placeholder="Payload or status" aria-label="Filter the results" value={text} onChange={(e) => setText(e.target.value)} />
        {!over && (
          <>
            <button type="button" onClick={() => onAct(changeAttack(id, state === 'Paused' ? 'resume' : 'pause'))}>
              {state === 'Paused' ? 'Resume' : 'Pause'}
            </button>
            <button type="button" onClick={() => onAct(changeAttack(id, 'stop'))}>
              Stop
            </button>
          </>
        )}
        {over && (
          <button type="button" onClick={() => onAct(changeAttack(id, 'remove'))}>
            Remove results
          </button>
        )}
      </div>
      <main className={chosen === null ? '' : 'split'}>
        <div className="list">
          <table className="history">
            <thead>
              <tr>
                {COLUMNS.map(([by, label, width]) => (
                  <th key={by} className={width} aria-sort={sort.by === by ? (sort.down ? 'descending' : 'ascending') : undefined}>
                    <button type="button" className="sort" onClick={() => setSort({ by, down: sort.by === by && !sort.down })}>
                      {label}
                      {sort.by === by && (sort.down ? ' ▾' : ' ▴')}
                    </button>
                  </th>
                ))}
                <th>Error</th>
              </tr>
            </thead>
            <tbody>
              {results.map((r) => (
                <tr key={r.number} tabIndex={0} aria-selected={r.number === chosen} onClick={() => setChosen(r.number)} onKeyDown={(e) => e.key === 'Enter' && setChosen(r.number)}>
                  <td className="number">{r.number}</td>
                  <td title={r.payload}>{r.payload}</td>
                  <td className={`status s${Math.floor(r.status / 100)}`}>{r.status || ''}</td>
                  <td className="size">{r.length.toLocaleString()}</td>
                  <td className="size">{r.millis.toLocaleString()}</td>
                  <td title={r.error}>{r.error}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {data && data.matched > results.length && <p className="empty">The first {results.length.toLocaleString()} are listed. Sort or filter to see others.</p>}
        </div>
        {chosen !== null && <ResultMessages key={chosen} id={id} number={chosen} />}
      </main>
    </>
  )
}

function ResultMessages({ id, number }: { id: number; number: number }) {
  const request = useCallback((full: boolean, signal: AbortSignal) => getAttackMessage(id, number, 'request', full, signal), [id, number])
  const response = useCallback((full: boolean, signal: AbortSignal) => getAttackMessage(id, number, 'response', full, signal), [id, number])
  return (
    <div className="messages">
      <MessageView title="Request" load={request} empty="No request was kept." />
      <MessageView title="Response" load={response} empty="No response came." />
    </div>
  )
}
