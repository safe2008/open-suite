import { useEffect, useLayoutEffect, useRef, type KeyboardEvent } from 'react'
import { itemsOf, MenuGroups, type Item } from './MenuBar'

export interface Point {
  x: number
  y: number
}

interface Props {
  /** What the menu is of, in bold at its top. */
  heading: string
  groups: Item[][]
  at: Point
  onClose: () => void
}

/** The menu of a right click. */
export function ContextMenu({ heading, groups, at, onClose }: Props) {
  const menu = useRef<HTMLDivElement>(null)
  const close = useRef(onClose)
  useEffect(() => {
    close.current = onClose
  })

  // Moved to where all of it is on the screen, before it is drawn.
  useLayoutEffect(() => {
    const box = menu.current!
    box.style.left = `${Math.max(4, Math.min(at.x, innerWidth - box.offsetWidth - 4))}px`
    box.style.top = `${Math.max(4, Math.min(at.y, innerHeight - box.offsetHeight - 4))}px`
  }, [at])

  useEffect(() => {
    const before = document.activeElement as HTMLElement | null
    const box = menu.current!
    box.focus()
    const outside = (e: PointerEvent) => {
      if (!box.contains(e.target as Node)) close.current()
    }
    document.addEventListener('pointerdown', outside)
    return () => {
      document.removeEventListener('pointerdown', outside)
      if (document.activeElement === document.body || box.contains(document.activeElement)) before?.focus()
    }
  }, [])

  const onKeyDown = (e: KeyboardEvent) => {
    const items = itemsOf(menu.current)
    const at = items.indexOf(document.activeElement as HTMLElement)
    if (e.key === 'Escape' || e.key === 'Tab') onClose()
    else if (e.key === 'ArrowDown') items[(at + 1) % items.length]?.focus()
    else if (e.key === 'ArrowUp') items.at(at <= 0 ? -1 : at - 1)?.focus()
    else return
    e.preventDefault()
    e.stopPropagation()
  }

  return (
    <div className="menu context" ref={menu} role="menu" aria-label={heading} tabIndex={-1} onKeyDown={onKeyDown} onContextMenu={(e) => e.preventDefault()}>
      <p className="heading" title={heading}>
        {heading}
      </p>
      <MenuGroups groups={groups} onDone={onClose} />
    </div>
  )
}
