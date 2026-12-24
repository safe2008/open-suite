import { useEffect, useState } from 'react'
import { getIntercept, getStatus, type Intercept, type Status } from './api'
import { HistoryPage } from './HistoryPage'
import { InterceptPage } from './InterceptPage'
import { useLive, useLiveData, type Connection } from './live'

const CONNECTION: Record<Connection, string> = {
  connecting: 'Connecting',
  live: 'Live',
  lost: 'Connection lost, trying again',
  'signed-out': 'Signed out',
}
const NOTHING_HELD: Intercept = { enabled: false, responses: false, held: [] }

export function App() {
  const [page, setPage] = useState<'history' | 'intercept'>('history')
  const live = useLive()
  const status = useStatus(live.connection)
  // Asked for on every page, so a held request is never out of sight.
  const { data: intercept, problem } = useLiveData(live, 'intercept', getIntercept, NOTHING_HELD)

  if (live.connection === 'signed-out') {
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
        <nav>
          <button type="button" aria-current={page === 'history' ? 'page' : undefined} onClick={() => setPage('history')}>
            History
          </button>
          <button type="button" aria-current={page === 'intercept' ? 'page' : undefined} onClick={() => setPage('intercept')}>
            Intercept
            {intercept.held.length > 0 ? <span className="badge">{intercept.held.length}</span> : intercept.enabled && ' (on)'}
          </button>
        </nav>
        {status && <span className="quiet">{status.project ?? 'Temporary project'}</span>}
        <span className="grow" />
        {status && (
          <span>{status.proxyPort > 0 ? <>Proxy <code>127.0.0.1:{status.proxyPort}</code></> : 'The proxy is not running'}</span>
        )}
        <a href="/api/ca.cer" download>
          CA certificate
        </a>
        <span className={`connection ${live.connection}`} role="status">
          {CONNECTION[live.connection]}
        </span>
      </header>
      {/* Hidden and not removed, so a filter, a place in the list and a half-edited message are there on return. */}
      <div className="page" hidden={page !== 'history'}>
        <HistoryPage live={live} status={status} />
      </div>
      <div className="page" hidden={page !== 'intercept'}>
        <InterceptPage intercept={intercept} problem={problem} />
      </div>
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
