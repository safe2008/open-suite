import { useCallback, useState } from 'react'
import { changeAttack, getAttack, getAttackMessage, getAttacks, type Attack, type AttackResults, type SortKey } from './api'
import { utf8 } from './bytes'
import { IntruderConfig } from './IntruderConfig'
import { sendToIntruder, useDrafts } from './intruder'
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
      {draft && <IntruderConfig key={draft.id} draft={draft} onStarted={(id) => setShown({ attack: id })} />}
      {!attack && !draft && (
        <main>
          <p className="empty">Choose a request in the history and send it here, or start with a new tab.</p>
        </main>
      )}
    </>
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
  const grep = data?.grep ?? []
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
                {grep.map((name, i) => (
                  <th key={`g${i}`} className="flag" title={name}>
                    {name}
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
                  {grep.map((_name, i) => (
                    <td key={`g${i}`} className="flag">
                      {r.flags[i] ? '✓' : ''}
                    </td>
                  ))}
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
