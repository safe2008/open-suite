import { useEffect, useState } from 'react'
import { getStatus, type Filter, type Status } from './api'
import { HistoryTable } from './HistoryTable'
import { MessageView } from './MessageView'
import { useHistory, type Connection } from './useHistory'

const PAGE = 200
const MOST = 2000
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS']
const NO_FILTER: Filter = { q: '', method: '', status: '' }

const CONNECTION: Record<Connection, string> = {
  connecting: 'Connecting',
  live: 'Live',
  lost: 'Connection lost, trying again',
  'signed-out': 'Signed out',
}

export function App() {
  const [filter, setFilter] = useState(NO_FILTER)
  const [limit, setLimit] = useState(PAGE)
  const [selected, setSelected] = useState<number | null>(null)
  const { history, connection, problem } = useHistory(filter, limit)
  const status = useStatus(connection)
  const entry = history.entries.find((e) => e.number === selected)

  const narrow = (part: Partial<Filter>) => {
    setFilter((now) => ({ ...now, ...part }))
    setLimit(PAGE)
  }

  if (connection === 'signed-out') {
    return (
      <main className="message-page">
        <h1>Signed out</h1>
        <p>Open Suite was started again since this tab was opened. Open the newest link it printed in the terminal.</p>
      </main>
    )
  }

  return (
    <div className="app">
      <header>
        <h1>Open Suite</h1>
        {status && <span className="project">{status.project ?? 'Temporary project'}</span>}
        <span className="grow" />
        {status && (
          <span>{status.proxyPort > 0 ? <>Proxy <code>127.0.0.1:{status.proxyPort}</code></> : 'The proxy is not running'}</span>
        )}
        <a href="/api/ca.cer" download>
          CA certificate
        </a>
        <span className={`connection ${connection}`} role="status">
          {CONNECTION[connection]}
        </span>
      </header>

      <form className="filters" role="search" onSubmit={(e) => e.preventDefault()}>
        <input
          type="search"
          placeholder="Filter by address"
          aria-label="Filter by address"
          value={filter.q}
          onChange={(e) => narrow({ q: e.target.value })}
        />
        <select aria-label="Method" value={filter.method} onChange={(e) => narrow({ method: e.target.value })}>
          <option value="">Any method</option>
          {METHODS.map((m) => (
            <option key={m}>{m}</option>
          ))}
        </select>
        <select aria-label="Status" value={filter.status} onChange={(e) => narrow({ status: e.target.value })}>
          <option value="">Any status</option>
          {['1', '2', '3', '4', '5'].map((s) => (
            <option key={s} value={s}>
              {s}xx
            </option>
          ))}
        </select>
        <span className="count">
          {history.matched.toLocaleString()} of {history.total.toLocaleString()}
        </span>
      </form>
      {problem && <p className="note">{problem}</p>}

      <main className={entry ? 'split' : ''}>
        <div className="list">
          <HistoryTable entries={history.entries} selected={selected} onSelect={setSelected} />
          {history.total === 0 && connection === 'live' && <Start status={status} />}
          {history.total > 0 && history.matched === 0 && <p className="empty">Nothing matches this filter.</p>}
          {history.matched > history.entries.length && limit < MOST && (
            <button type="button" onClick={() => setLimit((n) => Math.min(MOST, n + PAGE))}>
              Show older
            </button>
          )}
          {history.matched > MOST && limit === MOST && (
            <p className="empty">The newest {MOST.toLocaleString()} are listed. Filter to find older ones.</p>
          )}
        </div>
        {entry && (
          <div className="messages">
            <MessageView key={`q${entry.number}`} entry={entry} side="request" />
            <MessageView key={`r${entry.number}`} entry={entry} side="response" />
          </div>
        )}
      </main>
    </div>
  )
}

function Start({ status }: { status: Status | null }) {
  return (
    <div className="empty">
      <p>No traffic yet.</p>
      <p>
        Set your browser's HTTP proxy to <code>127.0.0.1:{status?.proxyPort}</code>. For HTTPS sites, also install the{' '}
        <a href="/api/ca.cer" download>
          CA certificate
        </a>{' '}
        in that browser.
      </p>
    </div>
  )
}

/** Asked for again on each reconnection, since Open Suite may have come back with another project. */
function useStatus(connection: Connection): Status | null {
  const [status, setStatus] = useState<Status | null>(null)
  useEffect(() => {
    if (connection !== 'live') return
    const abort = new AbortController()
    getStatus(abort.signal).then(setStatus, () => {})
    return () => abort.abort()
  }, [connection])
  return status
}
