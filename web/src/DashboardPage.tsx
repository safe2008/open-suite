import { useCallback, useState } from 'react'
import { changeTask, getTask, getTaskHistory, getTaskIssues, getTasks, type History, type Issues, type ScanItem, type Task, type TaskDetail, type Tasks } from './api'
import { Exchange } from './Exchange'
import { HistoryTable } from './HistoryTable'
import { IssueList } from './IssueList'
import { useAction, useLiveData, type Live } from './live'
import { NewScan } from './NewScan'

const NO_TASKS: Tasks = { missing: '', tasks: [] }
const NO_ISSUES: Issues = { total: 0, issues: [] }
const NO_HISTORY: History = { total: 0, matched: 0, entries: [] }
const TABS = ['Summary', 'Audit items', 'Issues', 'Event log', 'Logger', 'Audit log'] as const
type Tab = (typeof TABS)[number]

const times = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'medium' })

interface Props {
  live: Live
  /** Open a Repeater tab on an item. */
  onRepeat: (number: number) => void
}

export function DashboardPage({ live, onRepeat }: Props) {
  const { data, problem } = useLiveData(live, 'tasks', getTasks, NO_TASKS)
  const [chosen, setChosen] = useState<number | null>(null)
  const [adding, setAdding] = useState(false)
  const [text, setText] = useState('')
  const [failure, act] = useAction()
  const wanted = text.toLowerCase()
  const tasks = data.tasks.filter((t) => `${t.number}. ${t.title} ${t.scope}`.toLowerCase().includes(wanted))
  const task = data.tasks.find((t) => t.number === chosen) ?? data.tasks[0]
  const running = data.tasks.filter((t) => t.state === 'Running')

  return (
    <main className="dashboard">
      <section className="tasks" aria-label="Tasks">
        <div className="bar">
          <h2>Tasks</h2>
          <span className="grow" />
          <button type="button" className="primary" onClick={() => setAdding(true)}>
            New scan
          </button>
          <button
            type="button"
            disabled={running.length === 0}
            onClick={() => act(Promise.all(running.map((t) => changeTask(t.number, 'pause'))))}
          >
            Pause all
          </button>
        </div>
        <div className="bar">
          <input type="search" placeholder="Search tasks" aria-label="Search tasks" value={text} onChange={(e) => setText(e.target.value)} />
        </div>
        {(failure || problem || data.missing) && (
          <p className="note" role="alert">
            {failure || problem || data.missing}
          </p>
        )}
        <ul className="list">
          {tasks.map((t) => (
            <Card key={t.number} task={t} chosen={t === task} onChoose={() => setChosen(t.number)} onAct={act} />
          ))}
        </ul>
      </section>
      {task ? <Detail key={task.number} live={live} number={task.number} onRepeat={onRepeat} /> : <p className="empty">There are no tasks.</p>}
      {adding && (
        <NewScan
          missing={data.missing}
          onClose={() => setAdding(false)}
          onStarted={(number) => {
            setAdding(false)
            setChosen(number)
          }}
        />
      )}
    </main>
  )
}

interface CardProps {
  task: Task
  chosen: boolean
  onChoose: () => void
  onAct: (action: Promise<unknown>) => void
}

function Card({ task, chosen, onChoose, onAct }: CardProps) {
  const [sure, setSure] = useState(false)
  const { number, title, configuration, state, progress, note, again } = task
  return (
    <li className="card" aria-current={chosen || undefined}>
      <button type="button" className="title" onClick={onChoose}>
        {number}. {title}
      </button>
      <p className="quiet">{configuration}</p>
      {progress >= 0 && state !== 'Finished' && <progress value={progress} aria-label="Progress" />}
      <p>
        {note || state} <Counts task={task} />
      </p>
      <div className="actions">
        {state === 'Running' && (
          <button type="button" onClick={() => onAct(changeTask(number, 'pause'))}>
            Pause
          </button>
        )}
        {state === 'Paused' && (
          <button type="button" onClick={() => onAct(changeTask(number, 'resume'))}>
            Resume
          </button>
        )}
        {again && state === 'Finished' && (
          <button type="button" onClick={() => onAct(changeTask(number, 'again'))}>
            Scan again
          </button>
        )}
        {/* What a task reported is kept, but the task cannot be brought back, so it is asked for twice. */}
        <button type="button" onClick={() => (sure ? onAct(changeTask(number, 'remove')) : setSure(true))} onBlur={() => setSure(false)}>
          {sure ? 'Stop and delete?' : 'Delete'}
        </button>
      </div>
    </li>
  )
}

function Counts({ task: { high, medium, low, info } }: { task: Task }) {
  return (
    <span className="counts" aria-label={`Issues: ${high} high, ${medium} medium, ${low} low, ${info} for information`}>
      <b className="severity high">{high}</b> <b className="severity medium">{medium}</b> <b className="severity low">{low}</b> <b>{info}</b>
    </span>
  )
}

function Detail({ live, number, onRepeat }: { live: Live; number: number; onRepeat: (number: number) => void }) {
  const [tab, setTab] = useState<Tab>('Summary')
  const load = useCallback((signal: AbortSignal) => getTask(number, signal), [number])
  const loadIssues = useCallback((signal: AbortSignal) => getTaskIssues(number, signal), [number])
  const { data: detail } = useLiveData<TaskDetail | null>(live, 'tasks', load, null)
  const { data: issues } = useLiveData(live, 'issues', loadIssues, NO_ISSUES)
  if (!detail) return <div className="contents" />

  return (
    <section className="contents" aria-label="Task details">
      <h2 className="task-title">
        {number}. {detail.task.title}
      </h2>
      <nav aria-label="Of the chosen task">
        {TABS.map((name) => (
          <button type="button" key={name} aria-current={tab === name ? 'page' : undefined} onClick={() => setTab(name)}>
            {name}
            {name === 'Issues' && ` (${issues.total.toLocaleString()})`}
          </button>
        ))}
      </nav>
      {tab === 'Summary' && <Summary detail={detail} issues={issues} />}
      {tab === 'Audit items' && <AuditItems items={detail.items} total={detail.itemsTotal} />}
      {tab === 'Issues' && <IssueList issues={issues} />}
      {tab === 'Event log' && <EventLog log={detail.log} />}
      {tab === 'Logger' && <Traffic live={live} number={number} onRepeat={onRepeat} />}
      {tab === 'Audit log' && <AuditLog issues={issues} />}
    </section>
  )
}

function Summary({ detail: { task, startedAt, caution, sites, log }, issues }: { detail: TaskDetail; issues: Issues }) {
  return (
    <div className="summary">
      {caution && <p className="note">{caution}</p>}
      <section aria-label="Task configuration">
        <h3>Task configuration</h3>
        <dl>
          <dt>Configuration</dt>
          <dd>{task.configuration}</dd>
          <dt>Scope</dt>
          <dd>{task.scope || 'What the Proxy sees'}</dd>
          <dt>Started</dt>
          <dd>{times.format(startedAt)}</dd>
        </dl>
      </section>
      <section aria-label="Task progress">
        <h3>Task progress</h3>
        <dl>
          <dt>State</dt>
          <dd>{task.note || task.state}</dd>
          <dt>Locations found</dt>
          <dd>{task.locations.toLocaleString()}</dd>
          <dt>Requests</dt>
          <dd>{task.requests.toLocaleString()}</dd>
        </dl>
      </section>
      {sites.length > 1 && (
        <section aria-label="Sites">
          <h3>Sites</h3>
          <dl>
            {sites.map((s) => (
              <div key={s.site}>
                <dt>{s.site}</dt>
                <dd>
                  {s.status}, {s.locations.toLocaleString()} locations {s.note}
                </dd>
              </div>
            ))}
          </dl>
        </section>
      )}
      <section aria-label="Most serious issues">
        <h3>Most serious issues</h3>
        {issues.total === 0 && <p className="quiet">None found.</p>}
        <ul>
          {issues.issues.slice(0, 5).map((i) => (
            <li key={i.key}>
              <b className={`severity ${i.severity.toLowerCase()}`}>{i.severity}</b> {i.title} <span className="quiet">{i.host}</span>
            </li>
          ))}
        </ul>
      </section>
      <section aria-label="Task log">
        <h3>Task log</h3>
        <ul>
          {log.slice(0, 5).map((e, i) => (
            <li key={log.length - i}>{e.line}</li>
          ))}
        </ul>
      </section>
    </div>
  )
}

function AuditItems({ items, total }: { items: ScanItem[]; total: number }) {
  if (total === 0) return <p className="empty">Nothing was audited yet.</p>
  return (
    <div className="list">
      <table className="history">
        <thead>
          <tr>
            <th className="number">#</th>
            <th>URL</th>
            <th className="source">Status</th>
            <th className="source">Checks run</th>
            <th className="number">Issues</th>
          </tr>
        </thead>
        <tbody>
          {items.map((item, i) => (
            <tr key={item.url}>
              <td className="number">{i + 1}</td>
              <td title={item.url}>{item.url}</td>
              <td>{item.status}</td>
              <td>
                {item.run} of {item.rules}
              </td>
              <td className="number">{item.issues}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {total > items.length && <p className="empty">The first {items.length.toLocaleString()} are listed.</p>}
    </div>
  )
}

function EventLog({ log }: { log: TaskDetail['log'] }) {
  return (
    <div className="list">
      <table className="history">
        <thead>
          <tr>
            <th className="when">Time</th>
            <th>Message</th>
          </tr>
        </thead>
        <tbody>
          {log.map((e, i) => (
            <tr key={log.length - i}>
              <td>{times.format(e.time)}</td>
              <td title={e.line}>{e.line}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

function Traffic({ live, number, onRepeat }: { live: Live; number: number; onRepeat: (number: number) => void }) {
  const [selected, setSelected] = useState<number | null>(null)
  const load = useCallback((signal: AbortSignal) => getTaskHistory(number, signal), [number])
  const { data: history } = useLiveData(live, 'history', load, NO_HISTORY)
  const entry = history.entries.find((e) => e.number === selected)
  if (history.total === 0) return <p className="empty">This task sent nothing itself.</p>
  return (
    <div className={entry ? 'halves' : 'fill'}>
      <div className="list">
        <HistoryTable entries={history.entries} tools selected={selected} onSelect={setSelected} />
        {history.total > history.entries.length && <p className="empty">The newest {history.entries.length.toLocaleString()} are listed.</p>}
      </div>
      {entry && <Exchange key={entry.number} entry={entry} onRepeat={onRepeat} />}
    </div>
  )
}

/** Every finding in the order it was made. */
function AuditLog({ issues: { issues } }: { issues: Issues }) {
  if (issues.length === 0) return <p className="empty">Nothing was found yet.</p>
  return (
    <div className="list">
      <table className="history">
        <thead>
          <tr>
            <th className="when">Time</th>
            <th>Issue</th>
            <th className="host">Host</th>
            <th>Path</th>
            <th className="source">Severity</th>
            <th className="source">Confidence</th>
          </tr>
        </thead>
        <tbody>
          {issues
            .toSorted((a, b) => a.time - b.time)
            .map((i) => (
              <tr key={i.key}>
                <td>{times.format(i.time)}</td>
                <td title={i.title}>{i.title}</td>
                <td title={i.host}>{i.host}</td>
                <td title={i.path}>{i.path}</td>
                <td>{i.severity}</td>
                <td>{i.confidence}</td>
              </tr>
            ))}
        </tbody>
      </table>
    </div>
  )
}
