import { useCallback, useEffect, useState, type ReactNode } from 'react'
import {
  changeTask,
  getMessage,
  getParameters,
  getTask,
  getTaskHistory,
  getTaskIssues,
  getTasks,
  type History,
  type Issue,
  type Issues,
  type Parameter,
  type ScanItem,
  type Task,
  type TaskDetail,
  type Tasks,
} from './api'
import { Chips, Filter } from './Chips'
import type { Point } from './ContextMenu'
import { DataTable, has, type Column } from './DataTable'
import { Exchange } from './Exchange'
import { HistoryTable } from './HistoryTable'
import { Clock, Gear, Help, More, Pause, Resume, Scan, Warning } from './icons'
import { ISSUE_COLUMNS, IssueList, useIssueFilter } from './IssueList'
import { useAction, useLiveData, type Live } from './live'
import type { Item } from './MenuBar'
import { DOCS } from './menus'
import { MessageView } from './MessageView'
import { NewScan } from './NewScan'
import type { Go } from './tools'
import { useMenu } from './useMenu'
import { when } from './when'

const NO_TASKS: Tasks = { missing: '', tasks: [] }
const NO_ISSUES: Issues = { total: 0, issues: [] }
const NO_HISTORY: History = { total: 0, matched: 0, entries: [] }
const TABS = ['Summary', 'Audit items', 'Issues', 'Event log', 'Logger', 'Audit log'] as const
type Tab = (typeof TABS)[number]
const TASK_FILTERS = { State: ['Running', 'Paused', 'Finished'], Kind: ['Live task', 'Scan'] } as const
const EVENT_TYPES = ['Critical', 'Error', 'Info', 'Debug'] as const

type Act = (action: Promise<unknown>) => void

interface Props {
  live: Live
  /** Open a Repeater tab on an item. */
  onRepeat: (number: number) => void
  go: Go
}

export function DashboardPage({ live, onRepeat, go }: Props) {
  const { data, problem } = useLiveData(live, 'tasks', getTasks, NO_TASKS)
  const [chosen, setChosen] = useState<number | null>(null)
  const [adding, setAdding] = useState(false)
  const [text, setText] = useState('')
  const [off, setOff] = useState<ReadonlySet<string>>(new Set())
  const [failure, act] = useAction()
  const [tools, menu] = useMenu(go)
  // The newest first.
  const all = data.tasks.toReversed()
  const tasks = all.filter((t) => !off.has(t.state) && !off.has(t.kind === 'scan' ? 'Scan' : 'Live task') && has(text, `${t.number}. ${t.title} ${t.scope}`))
  const task = all.find((t) => t.number === chosen) ?? all[0]
  const running = all.filter((t) => t.state === 'Running')

  return (
    <main className="dashboard">
      <section className="tasks" aria-label="Tasks">
        <div className="bar">
          <h2>Tasks</h2>
          <button type="button" className="primary" onClick={() => setAdding(true)}>
            New scan
          </button>
          <button type="button" className="primary" disabled title="Not in the Web App yet">
            New live task
          </button>
          <span className="grow" />
          <IconButton label="Pause all tasks" disabled={running.length === 0} onClick={() => act(Promise.all(running.map((t) => changeTask(t.number, 'pause'))))}>
            <Pause />
          </IconButton>
          <IconButton label="Task settings" onClick={() => go('Settings')}>
            <Gear />
          </IconButton>
          <IconButton label="Getting started" onClick={() => go('Discover')}>
            <Help />
          </IconButton>
        </div>
        <div className="bar">
          <Filter groups={TASK_FILTERS} off={off} onChange={setOff} />
          <span className="grow" />
          <input type="search" placeholder="Search" aria-label="Search tasks" value={text} onChange={(e) => setText(e.target.value)} />
        </div>
        {(failure || problem || data.missing) && (
          <p className="note" role="alert">
            {failure || problem || data.missing}
          </p>
        )}
        {menu}
        <ul className="list">
          {tasks.map((t) => (
            <Card
              key={t.number}
              task={t}
              chosen={t === task}
              onChoose={() => setChosen(t.number)}
              onAct={act}
              onMenu={(groups, at) => tools.open({ heading: `${t.number}. ${t.title}`, groups, at })}
            />
          ))}
        </ul>
        {all.length > 0 && tasks.length === 0 && <p className="empty">Nothing matches this filter.</p>}
      </section>
      {task ? <Detail key={task.number} live={live} number={task.number} onRepeat={onRepeat} onAct={act} go={go} /> : <p className="empty">There are no tasks.</p>}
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

function IconButton({ label, disabled, onClick, children }: { label: string; disabled?: boolean; onClick: () => void; children: ReactNode }) {
  return (
    <button type="button" className="icon" aria-label={label} title={label} disabled={disabled} onClick={onClick}>
      {children}
    </button>
  )
}

/** Pause a task, or let it run on; nothing for one that is finished. */
function PauseButton({ task: { number, state }, onAct }: { task: Task; onAct: Act }) {
  if (state === 'Finished') return null
  const running = state === 'Running'
  return (
    <IconButton label={running ? 'Pause' : 'Resume'} onClick={() => onAct(changeTask(number, running ? 'pause' : 'resume'))}>
      {running ? <Pause /> : <Resume />}
    </IconButton>
  )
}

function Capturing({ task: { number, state }, onAct }: { task: Task; onAct: Act }) {
  const on = state === 'Running'
  return <button type="button" className="switch" role="switch" aria-label="Capturing" aria-checked={on} onClick={() => onAct(changeTask(number, on ? 'pause' : 'resume'))} />
}

interface CardProps {
  task: Task
  chosen: boolean
  onChoose: () => void
  onAct: Act
  onMenu: (groups: Item[][], at: Point) => void
}

function Card({ task, chosen, onChoose, onAct, onMenu }: CardProps) {
  const { number, title, configuration, kind, state, progress, note, again } = task
  const finished = state === 'Finished'
  const actions: Item[][] = [
    [
      finished
        ? { label: 'Scan again', why: again ? undefined : 'It was not started in this session', run: () => onAct(changeTask(number, 'again')) }
        : { label: state === 'Running' ? 'Pause' : 'Resume', run: () => onAct(changeTask(number, state === 'Running' ? 'pause' : 'resume')) },
    ],
    // What a task reported is kept, but the task cannot be brought back, so it is asked for twice.
    [{ label: 'Delete', sure: 'Stop and delete?', run: () => onAct(changeTask(number, 'remove')) }],
  ]
  return (
    <li className="card" aria-current={chosen || undefined} onClick={onChoose}>
      <div className="head">
        <button type="button" className="title" onClick={onChoose}>
          {number}. {title}
        </button>
        <PauseButton task={task} onAct={onAct} />
        <button
          type="button"
          className="icon"
          aria-label="More"
          aria-haspopup="menu"
          onClick={(e) => {
            const box = e.currentTarget.getBoundingClientRect()
            onMenu(actions, { x: box.left, y: box.bottom })
          }}
        >
          <More />
        </button>
      </div>
      <p>{configuration}</p>
      {progress >= 0 && !finished && <progress value={progress} aria-label="Progress" />}
      {kind === 'scan' ? (
        <p className={finished && !note ? 'ok' : ''}>{note || state}</p>
      ) : (
        <p className="capturing">
          Capturing <Capturing task={task} onAct={onAct} />
        </p>
      )}
      {kind !== 'crawl' && <Counts task={task} />}
    </li>
  )
}

function Counts({ task: { high, medium, low, info } }: { task: Task }) {
  return (
    <p className="counts">
      Issues:
      <b className="pill high" title="High">{high}</b>
      <b className="pill medium" title="Medium">{medium}</b>
      <b className="pill low" title="Low">{low}</b>
      <b className="pill information" title="Information">{info}</b>
    </p>
  )
}

interface DetailProps {
  live: Live
  number: number
  onRepeat: (number: number) => void
  onAct: Act
  go: Go
}

function Detail({ live, number, onRepeat, onAct, go }: DetailProps) {
  const [tab, setTab] = useState<Tab>('Summary')
  const [issue, setIssue] = useState<string | null>(null)
  const load = useCallback((signal: AbortSignal) => getTask(number, signal), [number])
  const loadIssues = useCallback((signal: AbortSignal) => getTaskIssues(number, signal), [number])
  const { data: detail } = useLiveData<TaskDetail | null>(live, 'tasks', load, null)
  const { data: issues } = useLiveData(live, 'issues', loadIssues, NO_ISSUES)
  if (!detail) return <div className="contents" />
  const showIssue = (key: string | null) => {
    setIssue(key)
    setTab('Issues')
  }

  return (
    <section className="contents" aria-label="Task details">
      <div className="task-title">
        <Scan />
        <h2>
          {number}. {detail.task.title}
        </h2>
        <span className="grow" />
        <PauseButton task={detail.task} onAct={onAct} />
        <IconButton label="Settings of the tools" onClick={() => go('Settings')}>
          <Gear />
        </IconButton>
        <a className="icon" href={DOCS} target="_blank" rel="noreferrer" aria-label="Documentation" title="Documentation">
          <Help />
        </a>
      </div>
      <nav aria-label="Of the chosen task">
        {TABS.map((name) => (
          <button type="button" key={name} aria-current={tab === name ? 'page' : undefined} onClick={() => setTab(name)}>
            {name}
          </button>
        ))}
      </nav>
      {tab === 'Summary' && <Summary detail={detail} issues={issues} onAct={onAct} onIssue={showIssue} />}
      {tab === 'Audit items' && <AuditItems items={detail.items} total={detail.itemsTotal} />}
      {tab === 'Issues' && <IssueList issues={issues} first={issue} />}
      {tab === 'Event log' && <EventLog number={number} log={detail.log} />}
      {tab === 'Logger' && <Traffic live={live} number={number} onRepeat={onRepeat} />}
      {tab === 'Audit log' && <AuditLog issues={issues} />}
    </section>
  )
}

const TYPES = { crawl: 'Live passive crawl', audit: 'Live audit', scan: 'Scan' } as const
const SERIOUS_COLUMNS: Column<Issue>[] = [ISSUE_COLUMNS.type, ISSUE_COLUMNS.site, ISSUE_COLUMNS.time]

interface SummaryProps {
  detail: TaskDetail
  issues: Issues
  onAct: Act
  /** Show an issue in the list of them, or the list. */
  onIssue: (key: string | null) => void
}

function Summary({ detail: { task, startedAt, caution, sites, log, items, itemsTotal }, issues, onAct, onIssue }: SummaryProps) {
  const live = task.kind !== 'scan'
  return (
    <div className="summary">
      {caution && <p className="note">{caution}</p>}
      {task.kind !== 'crawl' && (
        <section className="panel serious" aria-label="Most serious vulnerabilities found">
          <h3>
            <Warning /> Most serious vulnerabilities found{task.state === 'Running' && ' (live)'}
            <span className="grow" />
            <button type="button" className="link" onClick={() => onIssue(null)}>
              View all
            </button>
          </h3>
          <div className="list">
            {issues.total === 0 ? (
              <p className="empty">None found.</p>
            ) : (
              <DataTable label="Most serious vulnerabilities" columns={SERIOUS_COLUMNS} rows={issues.issues.slice(0, 100)} keyOf={(i) => i.key} onChoose={(i) => onIssue(i.key)} />
            )}
          </div>
        </section>
      )}
      <div className="panel">
        <section aria-label="Task configuration">
          <h3>
            <Scan /> Task configuration
          </h3>
          <dl>
            <dt>Task type:</dt>
            <dd>{TYPES[task.kind]}</dd>
            <dt>Scope:</dt>
            {/* A live task has where its traffic is from in its name only. */}
            <dd>{task.scope || / from (.+)$/.exec(task.title)?.[1] || 'What the Proxy sees'}</dd>
            <dt>Configuration:</dt>
            <dd>{task.configuration}</dd>
            {live ? (
              <>
                <dt>Capturing</dt>
                <dd>
                  <Capturing task={task} onAct={onAct} />
                </dd>
              </>
            ) : (
              <>
                <dt>Started:</dt>
                <dd>{when(startedAt)}</dd>
              </>
            )}
          </dl>
        </section>
        <section aria-label="Task progress">
          <h3>
            <Clock /> Task progress
          </h3>
          <Figures of={figures(task, items, itemsTotal)} />
        </section>
        {sites.length > 1 && (
          <section aria-label="Sites">
            <h3>Sites</h3>
            <dl>
              {sites.map((s) => (
                <div className="pair" key={s.site}>
                  <dt>{s.site}</dt>
                  <dd>
                    {s.status}, {s.locations.toLocaleString()} locations {s.note}
                  </dd>
                </div>
              ))}
            </dl>
          </section>
        )}
      </div>
      <section className="panel" aria-label="Task log">
        <h3>
          <Clock /> Task log
        </h3>
        <ul className="list">
          {log.map((e, i) => (
            <li key={log.length - i}>&gt; {e.line}</li>
          ))}
        </ul>
      </section>
    </div>
  )
}

function figures({ kind, state, progress, note, locations, requests, done }: Task, items: ScanItem[], total: number): Record<string, string | number> {
  if (kind === 'crawl') return { 'Site map items added:': locations, 'Responses processed:': done }
  // A live audit has no list of work: its items are the addresses it has looked at.
  if (kind === 'audit') return { 'Total audit items:': locations, 'Audit items in progress:': 0, 'Audit items completed:': locations, 'Requests:': requests }
  const completed = items.filter((i) => i.status === 'Finished').length
  return {
    'State:': note || state,
    'Progress:': progress < 0 ? 'Not known yet' : `${Math.round(progress * 100)}%`,
    'Locations found:': locations,
    // Only the first of them are listed, so more than that cannot be counted.
    ...(total === items.length ? { 'Audit items completed:': `${completed.toLocaleString()} of ${total.toLocaleString()}` } : { 'Total audit items:': total }),
    'Requests:': requests,
  }
}

function Figures({ of }: { of: Record<string, string | number> }) {
  return (
    <dl>
      {Object.entries(of).map(([name, value]) => (
        <div className="pair" key={name}>
          <dt>{name}</dt>
          <dd>{value.toLocaleString()}</dd>
        </div>
      ))}
    </dl>
  )
}

interface NumberedItem extends ScanItem {
  at: number
  host: string
}

const part = ({ run, rules }: ScanItem) => (rules === 0 ? 0 : run / rules)
const ITEM_COLUMNS: Column<NumberedItem>[] = [
  { name: '#', className: 'number', value: (i) => i.at },
  { name: 'Host', className: 'source', value: (i) => i.host },
  { name: 'URL', value: (i) => i.url },
  { name: 'Status', className: 'mime', value: (i) => i.status },
  {
    name: 'Progress',
    className: 'source',
    value: (i) => Math.round(part(i) * 100),
    show: (i) => <progress value={part(i)} aria-label={`${i.run} of ${i.rules} checks`} title={`${i.run} of ${i.rules} checks`} />,
  },
  { name: 'Issues', className: 'count', value: (i) => i.issues },
  { name: 'Requests', className: 'count', value: (i) => i.requests },
  { name: 'Errors', className: 'count', value: (i) => i.errors },
  { name: 'Parameters', className: 'count', value: (i) => i.parameters },
  { name: 'Start time', className: 'when', value: (i) => i.start, show: (i) => when(i.start) },
  { name: 'End time', className: 'when', value: (i) => i.end, show: (i) => when(i.end) },
]

function AuditItems({ items, total }: { items: ScanItem[]; total: number }) {
  const [text, setText] = useState('')
  const [chosen, setChosen] = useState<string | null>(null)
  const rows = items.map((i, at) => ({ ...i, at: at + 1, host: URL.parse(i.url)?.hostname ?? '' })).filter((i) => has(text, i.url, i.status))
  const first = items.find((i) => i.url === chosen)?.first ?? null
  return (
    <>
      <div className="bar">
        <span className="grow" />
        <input type="search" placeholder="Search" aria-label="Search audit items" value={text} onChange={(e) => setText(e.target.value)} />
      </div>
      <div className="halves">
        <div className="list">
          <DataTable label="Audit items" wide columns={ITEM_COLUMNS} rows={rows} keyOf={(i) => i.url} chosen={chosen} onChoose={(i) => setChosen(i.url)} />
          {total === 0 && <p className="empty">Nothing was audited yet.</p>}
          {total > items.length && <p className="empty">The first {items.length.toLocaleString()} are listed.</p>}
        </div>
        {first === null ? (
          <p className="empty">{chosen ? 'No request of the audit to this address was kept.' : 'Select an audit item to see the first request the audit sent to it and the parameters of that request.'}</p>
        ) : (
          <FirstRequest key={first} number={first} />
        )}
      </div>
    </>
  )
}

const PARAMETER_COLUMNS: Column<Parameter & { at: number }>[] = [
  { name: 'Parameter', value: (p) => p.name },
  { name: 'Type', className: 'source', value: (p) => p.type },
]

function FirstRequest({ number }: { number: number }) {
  const request = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'request', full, signal), [number])
  const [parameters, setParameters] = useState<Parameter[] | null>(null)
  const [problem, setProblem] = useState('')
  useEffect(() => {
    const abort = new AbortController()
    getParameters(number, abort.signal).then(setParameters, (e: Error) => {
      if (!abort.signal.aborted) setProblem(e.message)
    })
    return () => abort.abort()
  }, [number])
  return (
    <div className="messages">
      <MessageView title="Request" load={request} empty="No request was kept." copy />
      <section className="message" aria-label="Parameters">
        <div className="title">
          <h2>Parameters</h2>
        </div>
        {problem && <p className="note">{problem}</p>}
        <div className="list narrow">
          {parameters && <DataTable label="Parameters" columns={PARAMETER_COLUMNS} rows={parameters.map((p, at) => ({ ...p, at }))} keyOf={(p) => p.at} />}
          {parameters?.length === 0 && <p className="empty">This request has no parameters.</p>}
        </div>
      </section>
    </div>
  )
}

type LogLine = TaskDetail['log'][number] & { at: number }

function EventLog({ number, log }: { number: number; log: TaskDetail['log'] }) {
  const [off, setOff] = useState<ReadonlySet<string>>(new Set())
  const [text, setText] = useState('')
  const columns: Column<LogLine>[] = [
    { name: 'Time', className: 'when', value: (e) => e.time, show: (e) => when(e.time) },
    { name: 'Type', className: 'mime', value: (e) => e.type },
    { name: 'Source', className: 'source', value: () => `Task ${number}` },
    { name: 'Message', value: (e) => e.line },
  ]
  const rows = log.map((e, i) => ({ ...e, at: log.length - i })).filter((e) => !off.has(e.type) && has(text, e.line))
  return (
    <>
      <div className="bar">
        Filter
        <Chips label="Type" names={EVENT_TYPES} off={off} onChange={setOff} />
        <span className="grow" />
        <input type="search" placeholder="Search" aria-label="Search the event log" value={text} onChange={(e) => setText(e.target.value)} />
      </div>
      <div className="list">
        <DataTable label="Event log" columns={columns} rows={rows} keyOf={(e) => e.at} />
        {rows.length === 0 && <p className="empty">No events to show.</p>}
      </div>
    </>
  )
}

function Traffic({ live, number, onRepeat }: { live: Live; number: number; onRepeat: (number: number) => void }) {
  const [selected, setSelected] = useState<number | null>(null)
  const [text, setText] = useState('')
  const load = useCallback((signal: AbortSignal) => getTaskHistory(number, text, signal), [number, text])
  const { data: history } = useLiveData(live, 'history', load, NO_HISTORY)
  const entry = history.entries.find((e) => e.number === selected)
  return (
    <>
      <div className="bar">
        <span className="quiet">
          This task's traffic: {history.matched.toLocaleString()} of {history.total.toLocaleString()}
        </span>
        <span className="grow" />
        <input type="search" placeholder="Search" aria-label="Search this task's traffic" value={text} onChange={(e) => setText(e.target.value)} />
      </div>
      <div className="halves">
        <div className="list">
          <HistoryTable entries={history.entries} tools selected={selected} onSelect={setSelected} />
          {history.total === 0 && <p className="empty">This task sent nothing itself.</p>}
          {history.matched > history.entries.length && <p className="empty">The newest {history.entries.length.toLocaleString()} are listed.</p>}
        </div>
        {entry ? <Exchange key={entry.number} entry={entry} onRepeat={onRepeat} /> : <p className="empty">Select an item to see its request and response.</p>}
      </div>
    </>
  )
}

type LoggedIssue = Issue & { at: number }

const LOG_COLUMNS: Column<LoggedIssue>[] = [
  { name: '#', className: 'number', value: (i) => i.at },
  ISSUE_COLUMNS.time,
  ISSUE_COLUMNS.source,
  { name: 'Action', className: 'source', value: () => 'Issue present' },
  ISSUE_COLUMNS.type,
  { ...ISSUE_COLUMNS.site, value: (i) => i.host },
  ISSUE_COLUMNS.path,
  ISSUE_COLUMNS.param,
  ISSUE_COLUMNS.severity,
  ISSUE_COLUMNS.confidence,
]

/** Every finding, the newest first. */
function AuditLog({ issues: { issues } }: { issues: Issues }) {
  const { left, bar } = useIssueFilter(issues)
  const numbers = new Map(issues.toSorted((a, b) => a.time - b.time).map((i, at) => [i.key, at + 1]))
  const rows = left.map((i) => ({ ...i, at: numbers.get(i.key)! })).sort((a, b) => b.at - a.at)
  return (
    <>
      <div className="bar">{bar}</div>
      <div className="list">
        <DataTable label="Audit log" wide columns={LOG_COLUMNS} rows={rows} keyOf={(i) => i.key} />
        {rows.length === 0 && <p className="empty">{issues.length === 0 ? 'Nothing was found yet.' : 'Nothing matches this filter.'}</p>}
      </div>
    </>
  )
}
