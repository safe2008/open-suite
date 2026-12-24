import { useEffect, useRef, type KeyboardEvent, type MouseEvent } from 'react'
import type { Entry } from './api'
import type { Point } from './ContextMenu'

const sizes = new Intl.NumberFormat()
const times = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit', second: '2-digit' })

interface Props {
  entries: Entry[]
  /** Whether to say which tool sent each. */
  tools?: boolean
  selected: number | null
  onSelect: (number: number) => void
  /** For a list where several can be chosen: all that are, the selected one among them. */
  marked?: ReadonlySet<number>
  onMark?: (marked: ReadonlySet<number>, selected: number | null) => void
  /** A right click, on an item that is chosen by then. */
  onMenu?: (marked: ReadonlySet<number>, at: Point) => void
}

const NONE: ReadonlySet<number> = new Set()

export function HistoryTable({ entries, tools = false, selected, onSelect, marked = NONE, onMark, onMenu }: Props) {
  const row = useRef<HTMLTableRowElement>(null)

  // Only when the choice changes, so arriving traffic does not pull the list about.
  useEffect(() => {
    // Not returned: a browser may give a promise here, and React would call it.
    void row.current?.scrollIntoView({ block: 'nearest' })
  }, [selected])

  const chosen = (number: number) => number === selected || marked.has(number)
  const noted = entries.some((e) => e.notes)

  const onClick = (event: MouseEvent, number: number) => {
    if (!onMark) return onSelect(number)
    if (event.shiftKey && selected !== null) {
      const [a, b] = [selected, number].map((n) => entries.findIndex((e) => e.number === n)).sort((x, y) => x - y)
      if (a >= 0) return onMark(new Set(entries.slice(a, b + 1).map((e) => e.number)), selected)
    }
    if (event.ctrlKey || event.metaKey) {
      const next = new Set(marked)
      if (!next.delete(number)) return onMark(next.add(number), number)
      return onMark(next, number === selected ? ([...next].at(-1) ?? null) : selected)
    }
    onMark(new Set([number]), number)
  }

  const onContextMenu = (event: MouseEvent) => {
    if (!onMenu || !onMark) return
    const at = (event.target as Element).closest<HTMLElement>('tr[data-number]')
    // From the keyboard it comes from the table, and is of the selected item.
    const number = at ? Number(at.dataset.number) : event.target === event.currentTarget ? selected : null
    if (number === null) return
    event.preventDefault()
    const all = marked.has(number) ? marked : new Set([number])
    if (all !== marked) onMark(all, number)
    const box = row.current?.getBoundingClientRect()
    onMenu(all, at || !box ? { x: event.clientX, y: event.clientY } : { x: box.left + 40, y: box.bottom })
  }

  const onKeyDown = (event: KeyboardEvent) => {
    if (onMark && event.key === 'a' && (event.ctrlKey || event.metaKey)) {
      event.preventDefault()
      onMark(new Set(entries.map((e) => e.number)), selected ?? entries[0]?.number ?? null)
      return
    }
    const step = event.key === 'ArrowDown' ? 1 : event.key === 'ArrowUp' ? -1 : 0
    if (step === 0 || entries.length === 0) return
    event.preventDefault()
    const at = entries.findIndex((e) => e.number === selected)
    const next = at < 0 ? 0 : Math.min(entries.length - 1, Math.max(0, at + step))
    const { number } = entries[next]
    if (onMark) onMark(new Set(event.shiftKey ? [...marked, number] : [number]), number)
    else onSelect(number)
  }

  return (
    <table className="history" tabIndex={0} onKeyDown={onKeyDown} onContextMenu={onContextMenu} aria-multiselectable={onMark && true} aria-label="Requests, use the arrow keys to move">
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
          {noted && <th>Notes</th>}
        </tr>
      </thead>
      <tbody>
        {entries.map((e) => (
          <tr
            key={e.number}
            ref={e.number === selected ? row : undefined}
            data-number={e.number}
            data-highlight={e.highlight || undefined}
            aria-selected={chosen(e.number)}
            // Else the browser marks the text between the two clicks.
            onMouseDown={(event) => event.shiftKey && onMark && event.preventDefault()}
            onClick={(event) => onClick(event, e.number)}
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
            {noted && <td title={e.notes}>{e.notes}</td>}
          </tr>
        ))}
      </tbody>
    </table>
  )
}
