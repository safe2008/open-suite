import { useEffect, useRef, useState, type KeyboardEvent } from 'react'

export interface Item {
  label: string
  /** What choosing it does. An item with neither this nor an address is not in the Web App yet, and is greyed out. */
  run?: () => void
  href?: string
  checked?: boolean
}

export interface Menu {
  label: string
  /** Groups, with a line between them. */
  groups: Item[][]
}

export function MenuBar({ menus }: { menus: Menu[] }) {
  const [open, setOpen] = useState<string | null>(null)
  const bar = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (open === null) return
    bar.current?.querySelector<HTMLElement>('[role^="menuitem"]:not([aria-disabled])')?.focus()
    const outside = (e: PointerEvent) => {
      if (!bar.current?.contains(e.target as Node)) setOpen(null)
    }
    document.addEventListener('pointerdown', outside)
    return () => document.removeEventListener('pointerdown', outside)
  }, [open])

  const close = () => {
    bar.current?.querySelector<HTMLElement>('[aria-expanded="true"]')?.focus()
    setOpen(null)
  }

  const onKeyDown = (e: KeyboardEvent) => {
    if (open === null) return
    const items = [...(bar.current?.querySelectorAll<HTMLElement>('[role^="menuitem"]:not([aria-disabled])') ?? [])]
    const at = items.indexOf(document.activeElement as HTMLElement)
    const beside = (step: number) => setOpen(menus[(menus.findIndex((m) => m.label === open) + step + menus.length) % menus.length].label)
    if (e.key === 'Escape') close()
    else if (e.key === 'ArrowDown') items[(at + 1) % items.length]?.focus()
    else if (e.key === 'ArrowUp') items.at(at <= 0 ? -1 : at - 1)?.focus()
    else if (e.key === 'ArrowRight') beside(1)
    else if (e.key === 'ArrowLeft') beside(-1)
    else if (e.key === 'Tab') setOpen(null)
    else return
    if (e.key !== 'Tab') e.preventDefault()
  }

  return (
    <div className="menubar" ref={bar} onKeyDown={onKeyDown}>
      {menus.map(({ label, groups }) => (
        <div key={label}>
          <button
            type="button"
            aria-haspopup="menu"
            aria-expanded={open === label}
            onClick={() => setOpen(open === label ? null : label)}
            onPointerEnter={() => open !== null && setOpen(label)}
          >
            {label}
          </button>
          {open === label && (
            <div className="menu" role="menu" aria-label={label}>
              {groups.map((items, i) => (
                <div role="group" key={i}>
                  {items.map((item) => (
                    <MenuItem key={item.label} item={item} onDone={close} />
                  ))}
                </div>
              ))}
            </div>
          )}
        </div>
      ))}
    </div>
  )
}

function MenuItem({ item: { label, run, href, checked }, onDone }: { item: Item; onDone: () => void }) {
  if (href) {
    return (
      <a role="menuitem" tabIndex={-1} href={href} target="_blank" rel="noreferrer" onClick={onDone}>
        {label}
      </a>
    )
  }
  if (!run) {
    return (
      <span role="menuitem" aria-disabled="true" title="Not in the Web App yet">
        {label}
      </span>
    )
  }
  return (
    <button
      type="button"
      role={checked === undefined ? 'menuitem' : 'menuitemradio'}
      aria-checked={checked}
      tabIndex={-1}
      onClick={() => {
        onDone()
        run()
      }}
    >
      {label}
    </button>
  )
}
