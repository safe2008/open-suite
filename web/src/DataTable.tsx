import { useState, type ReactNode } from 'react'

export interface Column<T> {
  name: string
  /** Sets its width. */
  className?: string
  /** What it is sorted by, and shown as when there is nothing else to show. */
  value: (row: T) => string | number
  show?: (row: T) => ReactNode
}

interface Props<T> {
  label: string
  /** Has so many columns that it scrolls sideways sooner than it squeezes them. */
  wide?: boolean
  columns: Column<T>[]
  rows: T[]
  keyOf: (row: T) => string | number
  chosen?: string | number | null
  onChoose?: (row: T) => void
}

/** A table that is sorted by a click on a column's name: up, down, and then as it was. */
export function DataTable<T>({ label, wide = false, columns, rows, keyOf, chosen, onChoose }: Props<T>) {
  const [sort, setSort] = useState<{ name: string; down: boolean } | null>(null)
  const by = columns.find((c) => c.name === sort?.name)
  const sorted = by
    ? rows.toSorted((a, b) => {
        const [x, y] = [by.value(a), by.value(b)]
        const order = typeof x === 'number' && typeof y === 'number' ? x - y : String(x).localeCompare(String(y), undefined, { numeric: true })
        return sort!.down ? -order : order
      })
    : rows
  const next = (name: string) => setSort(sort?.name !== name ? { name, down: false } : sort.down ? null : { name, down: true })

  return (
    <table className={wide ? 'history wide' : 'history'} aria-label={label}>
      <thead>
        <tr>
          {columns.map(({ name, className }) => {
            const way = sort?.name === name ? (sort.down ? 'descending' : 'ascending') : undefined
            return (
              <th key={name} className={className} aria-sort={way}>
                <button type="button" className="sort" onClick={() => next(name)}>
                  {name}
                  {way && (way === 'descending' ? ' ▾' : ' ▴')}
                </button>
              </th>
            )
          })}
        </tr>
      </thead>
      <tbody>
        {sorted.map((row) => {
          const key = keyOf(row)
          return (
            <tr
              key={key}
              aria-selected={onChoose && key === chosen}
              tabIndex={onChoose && 0}
              onClick={() => onChoose?.(row)}
              onKeyDown={(e) => e.key === 'Enter' && onChoose?.(row)}
            >
              {columns.map(({ name, className, value, show }) => (
                <td key={name} className={className} title={typeof value(row) === 'string' ? String(value(row)) : undefined}>
                  {show ? show(row) : value(row)}
                </td>
              ))}
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}

/** Whether any of the words shown in a row has the text that is searched for. */
export const has = (text: string, ...words: (string | number)[]): boolean => {
  const wanted = text.trim().toLowerCase()
  return words.some((w) => String(w).toLowerCase().includes(wanted))
}
