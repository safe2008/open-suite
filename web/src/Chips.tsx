import { Funnel } from './icons'

interface ChipsProps {
  /** What the choice is between. */
  label: string
  names: readonly string[]
  off: ReadonlySet<string>
  onChange: (off: ReadonlySet<string>) => void
}

/** Buttons that each show or hide a kind of row. */
export function Chips({ label, names, off, onChange }: ChipsProps) {
  return (
    <span className="chips" role="group" aria-label={label}>
      {names.map((name) => (
        <button
          type="button"
          key={name}
          aria-pressed={!off.has(name)}
          onClick={() => {
            const next = new Set(off)
            if (!next.delete(name)) next.add(name)
            onChange(next)
          }}
        >
          {name}
        </button>
      ))}
    </span>
  )
}

/** Chips behind a "Filter" that opens. */
export function Filter({ groups, off, onChange }: { groups: Record<string, readonly string[]>; off: ReadonlySet<string>; onChange: (off: ReadonlySet<string>) => void }) {
  return (
    <details className="filter">
      <summary>
        <Funnel /> Filter{off.size > 0 && ` (${off.size} hidden)`}
      </summary>
      <div>
        {Object.entries(groups).map(([label, names]) => (
          <Chips key={label} label={label} names={names} off={off} onChange={onChange} />
        ))}
      </div>
    </details>
  )
}
