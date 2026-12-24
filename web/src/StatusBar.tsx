import { useEffect, useState } from 'react'
import { getEventLog, getIssues, getMemory, type EventLog, type Issues, type Memory, type Status } from './api'
import { Cross } from './icons'
import { useLiveData, type Live } from './live'
import type { Connection } from './events'

const CONNECTION: Record<Connection, string> = {
  connecting: 'Connecting',
  live: 'Live',
  lost: 'Connection lost, trying again',
  'signed-out': 'Signed out',
}
const NO_EVENTS: EventLog = { total: 0, events: [] }
const NO_ISSUES: Issues = { total: 0, issues: [] }
const MEMORY_EVERY_MILLIS = 5000

type Panel = 'Event log' | 'All issues'

export function StatusBar({ live, status }: { live: Live; status: Status | null }) {
  const [open, setOpen] = useState<Panel | null>(null)
  const { data: log } = useLiveData(live, 'eventlog', getEventLog, NO_EVENTS)
  const { data: issues } = useLiveData(live, 'issues', getIssues, NO_ISSUES)
  const memory = useMemory(live.connection)
  const toggle = (panel: Panel) => setOpen((now) => (now === panel ? null : panel))

  return (
    <>
      {open && (
        <section className="bottom" aria-label={open}>
          <div className="title">
            <h2>{open}</h2>
            <span className="grow" />
            <button type="button" className="icon" aria-label="Close" onClick={() => setOpen(null)}>
              <Cross />
            </button>
          </div>
          <div className="list">{open === 'Event log' ? <EventTable log={log} /> : <IssueTable issues={issues} />}</div>
        </section>
      )}
      <footer>
        <button type="button" className="link" aria-expanded={open === 'Event log'} onClick={() => toggle('Event log')}>
          Event log{log.total > 0 && ` (${log.total.toLocaleString()})`}
        </button>
        <button type="button" className="link" aria-expanded={open === 'All issues'} onClick={() => toggle('All issues')}>
          All issues{issues.total > 0 && ` (${issues.total.toLocaleString()})`}
        </button>
        <span className="grow" />
        {status && <span>{status.project ?? 'Temporary project'}</span>}
        <span className={`connection ${live.connection}`} role="status">
          {CONNECTION[live.connection]}
        </span>
        {memory && (
          <span className="memory" title={memory.whole ? 'In use by Open Suite and everything it runs' : 'In use by Open Suite itself'}>
            Memory: {size(memory.used)} of {size(memory.of)}
            <meter aria-label="Memory" max={memory.of} value={memory.used} />
          </span>
        )}
      </footer>
    </>
  )
}

function EventTable({ log: { total, events } }: { log: EventLog }) {
  if (total === 0) return <p className="empty">Nothing was reported.</p>
  return (
    <table className="history events">
      <thead>
        <tr>
          <th className="time">Time</th>
          <th className="source">Source</th>
          <th>Message</th>
        </tr>
      </thead>
      <tbody>
        {events.map((e, i) => (
          <tr key={total - i}>
            <td>{new Date(e.time).toLocaleTimeString()}</td>
            <td>{e.tool}</td>
            <td title={e.message}>
              {e.message}
              {e.repeats > 1 && ` (${e.repeats} times)`}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function IssueTable({ issues: { total, issues } }: { issues: Issues }) {
  if (total === 0) return <p className="empty">No issues were found.</p>
  return (
    <table className="history">
      <thead>
        <tr>
          <th>Issue type</th>
          <th className="host">Host</th>
          <th>Path</th>
          <th className="mime">Severity</th>
          <th className="mime">Confidence</th>
          <th className="time">Time</th>
        </tr>
      </thead>
      <tbody>
        {issues.map((i) => (
          <tr key={i.key}>
            <td title={i.title}>{i.title}</td>
            <td>{i.host}</td>
            <td title={i.path}>{i.path}</td>
            <td className={`severity ${i.severity.toLowerCase().replace(' ', '-')}`}>{i.severity}</td>
            <td>{i.confidence}</td>
            <td>{new Date(i.time).toLocaleTimeString()}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

function useMemory(connection: Connection): Memory | null {
  const [memory, setMemory] = useState<Memory | null>(null)
  useEffect(() => {
    if (connection !== 'live') return
    const abort = new AbortController()
    const ask = () => {
      if (!document.hidden) getMemory(abort.signal).then(setMemory, () => {})
    }
    ask()
    const timer = window.setInterval(ask, MEMORY_EVERY_MILLIS)
    return () => {
      window.clearInterval(timer)
      abort.abort()
    }
  }, [connection])
  return memory
}

function size(bytes: number): string {
  const mega = bytes / 1024 ** 2
  return mega < 1024 ? `${mega.toFixed(1)}MB` : `${(mega / 1024).toFixed(2)}GB`
}
