import { useCallback, useState } from 'react'
import { areInScope, changeItems, getEntry, getHistory, type Entry, type Filter, type History, type Status } from './api'
import type { Point } from './ContextMenu'
import { Exchange } from './Exchange'
import { historyMenu } from './historyMenu'
import { HistoryTable } from './HistoryTable'
import { useLiveData, type Live } from './live'
import { NotesDialog } from './NotesDialog'
import type { Go } from './tools'
import { useMenu } from './useMenu'

const PAGE = 200
const MOST = 2000
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS']
/** What traffic is recorded under. */
const RECORDED = ['proxy', 'repeater', 'intruder', 'scanner', 'crawl', 'sequencer', 'discovery', 'session']
const EMPTY: History = { total: 0, matched: 0, entries: [] }

interface Props {
  live: Live
  status: Status | null
  /** Every tool's traffic, as the Logger has it, and not the proxy's alone. */
  everything?: boolean
  /** Open a Repeater tab on each item. */
  onRepeat: (...numbers: number[]) => void
  go: Go
}

export function HistoryPage({ live, status, everything = false, onRepeat, go }: Props) {
  const [filter, setFilter] = useState<Filter>({ tool: everything ? '' : 'proxy', q: '', method: '', status: '' })
  const [limit, setLimit] = useState(PAGE)
  const [selected, setSelected] = useState<number | null>(null)
  const [marked, setMarked] = useState<ReadonlySet<number>>(new Set())
  const [noting, setNoting] = useState<Entry[] | null>(null)
  const [tools, menu] = useMenu(go)
  const load = useCallback((signal: AbortSignal) => getHistory(filter, limit, signal), [filter, limit])
  const { data: history, problem } = useLiveData(live, 'history', load, EMPTY)
  // Asked for by itself, so that it stays while newer traffic pushes it out of the list.
  const loadChosen = useCallback(async (signal: AbortSignal) => (selected === null ? null : getEntry(selected, signal)), [selected])
  const { data: chosen } = useLiveData<Entry | null>(live, 'history', loadChosen, null)
  const entry = history.entries.find((e) => e.number === selected) ?? (chosen?.number === selected ? chosen : null)

  const mark = (all: ReadonlySet<number>, one: number | null) => {
    setMarked(all)
    setSelected(one)
  }
  const openMenu = async (all: ReadonlySet<number>, at: Point) => {
    // Only what is in the list, so that nothing out of sight is deleted or sent.
    const entries = history.entries.filter((e) => all.has(e.number))
    if (entries.length === 0) return
    const inScope = entries.length === 1 && (await areInScope([entries[0].number]))
    const more = entries.length > 1 ? ` and ${(entries.length - 1).toLocaleString()} more` : ''
    tools.open({
      heading: entries[0].host + entries[0].path + more,
      groups: historyMenu({ entries, inScope, proxy: !everything, tools, go, onRepeat, onNotes: setNoting }),
      at,
    })
  }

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
        {everything && (
          <select aria-label="Tool" value={filter.tool} onChange={(e) => narrow({ tool: e.target.value })}>
            <option value="">Any tool</option>
            {RECORDED.map((t) => (
              <option key={t}>{t}</option>
            ))}
          </select>
        )}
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
      {menu}
      {noting && (
        <NotesDialog
          count={noting.length}
          start={noting.length === 1 ? noting[0].notes : ''}
          onSave={(notes) => tools.act(changeItems('notes', noting.map((e) => e.number), {}, notes))}
          onClose={() => setNoting(null)}
        />
      )}
      {status && !status.recording && <p className="note">This project's Proxy settings keep traffic out of the history.</p>}

      <main className={entry ? 'split' : ''}>
        <div className="list">
          <HistoryTable entries={history.entries} tools={everything} selected={selected} onSelect={setSelected} marked={marked} onMark={mark} onMenu={(all, at) => void openMenu(all, at).catch((e: Error) => tools.act(Promise.reject(e)))} />
          {history.total === 0 && live.connection === 'live' && (everything ? <p className="empty">Nothing was sent yet.</p> : <Start status={status} />)}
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
