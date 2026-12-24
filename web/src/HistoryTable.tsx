import { useEffect, useRef, type KeyboardEvent } from 'react'
import type { Entry } from './api'

const sizes = new Intl.NumberFormat()
const times = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit', second: '2-digit' })

interface Props {
  entries: Entry[]
  /** Whether to say which tool sent each. */
  tools?: boolean
  selected: number | null
  onSelect: (number: number) => void
}

export function HistoryTable({ entries, tools = false, selected, onSelect }: Props) {
  const row = useRef<HTMLTableRowElement>(null)

  // Only when the choice changes, so arriving traffic does not pull the list about.
  useEffect(() => {
    // Not returned: a browser may give a promise here, and React would call it.
    void row.current?.scrollIntoView({ block: 'nearest' })
  }, [selected])

  const onKeyDown = (event: KeyboardEvent) => {
    const step = event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0
    if (step === 0 || entries.length === 0) return
    event.preventDefault()
    const at = entries.findIndex((e) => e.number === selected)
    const next = at < 0 ? 0 : Math.min(entries.length - 1, Math.max(0, at + step))
    onSelect(entries[next].number)
  }

  return (
    <table className="history" tabIndex={0} onKeyDown={onKeyDown} aria-label="Requests, use the arrow keys to move">
      <thead>
        <tr>
          <th className="number">#</th>
          {tools && <th className="mime">Tool</th>}
          <th className="method">Method</th>
          <th className="host">Host</th>
          <th className="path">Path</th>
          <th className="status">Status</th>
          <th className="size">Length</th>
          <th className="mime">Type</th>
          <th className="time">Time</th>
        </tr>
      </thead>
      <tbody>
        {entries.map((e) => (
          <tr
            key={e.number}
            ref={e.number === selected ? row : undefined}
            aria-selected={e.number === selected}
            onClick={() => onSelect(e.number)}
          >
            <td className="number">{e.number}</td>
            {tools && <td>{e.tool}</td>}
            <td className="method">{e.method}</td>
            <td className="host" title={e.host}>
              {e.host}
            </td>
            <td className="path" title={e.path}>
              {e.path}
            </td>
            <td className={`status s${Math.floor(e.status / 100)}`} title={e.error || undefined}>
              {e.status || (e.error ? 'failed' : '…')}
            </td>
            <td className="size">{e.status ? sizes.format(e.length) : ''}</td>
            <td className="mime">{e.mime}</td>
            <td className="time">{times.format(e.time)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
