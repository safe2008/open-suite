import { memo, useEffect, useRef, useState, type CSSProperties, type ReactNode, type RefObject } from 'react'
import { ChevronLeft, ChevronRight } from './icons'
import type { Line } from './syntax'

interface CodeProps {
  lines: Line[]
  wrap: boolean
  /** How each line ends, to show it. */
  endings?: string[]
  /** Where the lines are, for what searches them. */
  within: RefObject<HTMLPreElement | null>
  /** A text box to lay over the lines, with the same text: it is typed in there and seen here. */
  children?: ReactNode
}

/** Numbered lines in colour. All of it goes on the page as text, so nothing in it can run. */
export function CodeView({ lines, wrap, endings, within, children }: CodeProps) {
  const digits = Math.max(2, String(lines.length).length)
  return (
    <div className={wrap ? 'code wrap' : 'code'} style={{ '--digits': digits } as CSSProperties}>
      <div className="sheet">
        <pre ref={within} tabIndex={children ? undefined : 0} aria-hidden={children ? true : undefined}>
          {lines.map((line, i) => (
            <Row key={i} line={line} ending={endings?.[i]} />
          ))}
        </pre>
        {children}
      </div>
    </div>
  )
}

const Row = memo(
  function Row({ line, ending }: { line: Line; ending?: string }) {
    return (
      <div data-ending={ending}>
        {line.map(({ text, kind }, i) => (
          <span key={i} className={kind}>
            {text}
          </span>
        ))}
      </div>
    )
  },
  // Colouring makes every line anew on each key, and nearly all of them are the same as before.
  (a, b) => a.ending === b.ending && a.line.length === b.line.length && a.line.every((t, i) => t.text === b.line[i].text && t.kind === b.line[i].kind),
)

const MOST_FOUND = 10_000

interface SearchProps {
  side: 'request' | 'response'
  within: RefObject<HTMLPreElement | null>
  /** Searched again whenever this is another one. */
  lines: Line[]
}

/** The search under a message. What it finds is marked by the browser, so the lines themselves are left alone. */
export function Search({ side, within, lines }: SearchProps) {
  const [query, setQuery] = useState('')
  const [found, setFound] = useState<Range[]>([])
  const [at, setAt] = useState(0)
  const moved = useRef(false)

  useEffect(() => {
    const ranges = query && within.current ? find(within.current, query) : []
    setFound(ranges)
    setAt((now) => Math.min(now, Math.max(0, ranges.length - 1)))
    return mark(`${side}-found`, ranges)
  }, [query, lines, within, side])

  useEffect(() => {
    const current = found[at]
    if (current && moved.current) show(current)
    moved.current = false
    return mark(`${side}-current`, current ? [current] : [])
  }, [found, at, side])

  const step = (by: number) => {
    if (found.length === 0) return
    moved.current = true
    setAt((at + by + found.length) % found.length)
    if (found.length === 1) show(found[0])
  }

  return (
    <div className="search">
      <button type="button" className="icon" aria-label={`Previous match in the ${side}`} disabled={found.length === 0} onClick={() => step(-1)}>
        <ChevronLeft />
      </button>
      <button type="button" className="icon" aria-label={`Next match in the ${side}`} disabled={found.length === 0} onClick={() => step(1)}>
        <ChevronRight />
      </button>
      <input
        type="search"
        aria-label={`Search the ${side}`}
        placeholder="Search"
        spellCheck={false}
        value={query}
        onChange={(e) => {
          moved.current = true
          setAt(0)
          setQuery(e.target.value)
        }}
        onKeyDown={(e) => {
          if (e.key === 'Enter' && !e.ctrlKey && !e.metaKey) step(e.shiftKey ? -1 : 1)
        }}
      />
      <span className="quiet" aria-live="polite">
        {found.length > 0 && `${(at + 1).toLocaleString()} of `}
        {found.length.toLocaleString()}
        {found.length === MOST_FOUND && '+'} {found.length === 1 ? 'highlight' : 'highlights'}
      </span>
    </div>
  )
}

function find(lines: HTMLElement, query: string): Range[] {
  const wanted = new RegExp(query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'gi')
  const ranges: Range[] = []
  for (const line of lines.children) {
    const nodes = [...line.children].map((span) => span.firstChild).filter((node) => node !== null)
    let node = 0
    let before = 0 // the characters in the nodes passed
    // A place on the border of two nodes is the end of the first, and the start of the second.
    const place = (offset: number, start: boolean): [Node, number] => {
      while (before + nodes[node].textContent!.length < offset + (start ? 1 : 0)) before += nodes[node++].textContent!.length
      return [nodes[node], offset - before]
    }
    for (const match of (line.textContent ?? '').matchAll(wanted)) {
      const range = new Range()
      range.setStart(...place(match.index, true))
      range.setEnd(...place(match.index + match[0].length, false))
      if (ranges.push(range) === MOST_FOUND) return ranges
    }
  }
  return ranges
}

/** Gives what takes the marks away again. A browser without this still counts and scrolls. */
function mark(name: string, ranges: Range[]): () => void {
  if (!('highlights' in CSS)) return () => {}
  CSS.highlights.set(name, new Highlight(...ranges))
  return () => void CSS.highlights.delete(name)
}

function show(range: Range) {
  const scroller = range.startContainer.parentElement?.closest('.code')
  if (!scroller) return
  const [box, target] = [scroller.getBoundingClientRect(), range.getBoundingClientRect()]
  if (target.top < box.top || target.bottom > box.bottom) scroller.scrollTop += target.top - box.top - box.height / 2
  if (target.left < box.left || target.right > box.right) scroller.scrollLeft += target.left - box.left - box.width / 2
}
