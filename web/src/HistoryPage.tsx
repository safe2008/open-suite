import { useCallback, useState } from 'react'
import { getEntry, getHistory, getMessage, type Entry, type Filter, type History, type Status } from './api'
import { HistoryTable } from './HistoryTable'
import { useLiveData, type Live } from './live'
import { MessageView } from './MessageView'

const PAGE = 200
const MOST = 2000
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS']
const NO_FILTER: Filter = { q: '', method: '', status: '' }
const EMPTY: History = { total: 0, matched: 0, entries: [] }

interface Props {
  live: Live
  status: Status | null
  /** Open a Repeater tab on an item. */
  onRepeat: (number: number) => void
}

export function HistoryPage({ live, status, onRepeat }: Props) {
  const [filter, setFilter] = useState(NO_FILTER)
  const [limit, setLimit] = useState(PAGE)
  const [selected, setSelected] = useState<number | null>(null)
  const load = useCallback((signal: AbortSignal) => getHistory(filter, limit, signal), [filter, limit])
  const { data: history, problem } = useLiveData(live, 'history', load, EMPTY)
  // Asked for by itself, so that it stays while newer traffic pushes it out of the list.
  const loadChosen = useCallback(async (signal: AbortSignal) => (selected === null ? null : getEntry(selected, signal)), [selected])
  const { data: chosen } = useLiveData<Entry | null>(live, 'history', loadChosen, null)
  const entry = history.entries.find((e) => e.number === selected) ?? (chosen?.number === selected ? chosen : null)

  const narrow = (part: Partial<Filter>) => {
    setFilter((now) => ({ ...now, ...part }))
    setLimit(PAGE)
  }

  return (
    <>
      <form className="bar" role="search" onSubmit={(e) => e.preventDefault()}>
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
        <span className="quiet">
          {history.matched.toLocaleString()} of {history.total.toLocaleString()}
        </span>
      </form>
      {problem && <p className="note">{problem}</p>}
      {status && !status.recording && <p className="note">This project's Proxy settings keep traffic out of the history.</p>}

      <main className={entry ? 'split' : ''}>
        <div className="list">
          <HistoryTable entries={history.entries} selected={selected} onSelect={setSelected} />
          {history.total === 0 && live.connection === 'live' && <Start status={status} />}
          {history.total > 0 && history.matched === 0 && <p className="empty">Nothing matches this filter.</p>}
          {history.matched > history.entries.length && limit < MOST && (
            <button type="button" className="more" onClick={() => setLimit((n) => Math.min(MOST, n + PAGE))}>
              Show older
            </button>
          )}
          {history.matched > MOST && limit === MOST && (
            <p className="empty">The newest {MOST.toLocaleString()} are listed. Filter to find older ones.</p>
          )}
        </div>
        {entry && <Exchange key={entry.number} entry={entry} onRepeat={onRepeat} />}
      </main>
    </>
  )
}

function Exchange({ entry, onRepeat }: { entry: Entry; onRepeat: (number: number) => void }) {
  const { number, status, length } = entry
  const request = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'request', full, signal), [number])
  // The status and length are here because a response arrives after its row does.
  const response = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'response', full, signal), [number, status, length])
  return (
    <div className="messages">
      <MessageView title="Request" load={request} empty="No request was recorded.">
        <button type="button" onClick={() => onRepeat(number)}>
          Send to Repeater
        </button>
      </MessageView>
      <MessageView title="Response" load={response} empty={entry.error || 'No response yet.'} note={entry.note} />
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
