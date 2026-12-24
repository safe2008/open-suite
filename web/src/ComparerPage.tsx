import { useEffect, useState, type FormEvent } from 'react'
import { compare, type Block, type Comparison } from './api'
import { textOf, utf8 } from './bytes'
import { clearComparer, removeFromComparer, sendToComparer, useComparerItems, type Item } from './comparer'

export function ComparerPage() {
  const items = useComparerItems()
  const [first, setFirst] = useState<number | null>(null)
  const [second, setSecond] = useState<number | null>(null)
  const [words, setWords] = useState(true)
  const [text, setText] = useState('')
  // Until something is chosen, the last two are compared.
  const left = items.find((i) => i.id === first) ?? items.at(-2)
  const right = items.find((i) => i.id === second) ?? items.at(-1)

  const add = (e: FormEvent) => {
    e.preventDefault()
    if (!text) return
    sendToComparer('pasted', utf8(text))
    setText('')
  }

  return (
    <main className="comparer">
      <section className="tasks" aria-label="Items to compare">
        <form className="paste" onSubmit={add}>
          <textarea rows={3} aria-label="Text to add" placeholder="Paste text, or send a request or response here" value={text} onChange={(e) => setText(e.target.value)} />
          <div className="actions">
            <button type="submit">Add</button>
            <button type="button" disabled={items.length === 0} onClick={clearComparer}>
              Clear
            </button>
          </div>
        </form>
        <ul className="list">
          {items.map((item) => (
            <li key={item.id} className="card">
              <p>
                {item.id}. {item.label} <span className="quiet">{item.bytes.length.toLocaleString()} bytes</span>
              </p>
              <p className="quiet clip">{textOf(item.bytes.subarray(0, 200))}</p>
              <div className="actions">
                <button type="button" aria-pressed={item === left} onClick={() => setFirst(item.id)}>
                  First
                </button>
                <button type="button" aria-pressed={item === right} onClick={() => setSecond(item.id)}>
                  Second
                </button>
                <button type="button" onClick={() => removeFromComparer(item.id)}>
                  Remove
                </button>
              </div>
            </li>
          ))}
        </ul>
      </section>
      <section className="contents" aria-label="Comparison">
        <div className="bar">
          <label>
            <input type="radio" name="unit" checked={words} onChange={() => setWords(true)} /> Words
          </label>
          <label>
            <input type="radio" name="unit" checked={!words} onChange={() => setWords(false)} /> Bytes
          </label>
        </div>
        {left && right && left !== right ? <Differences left={left} right={right} words={words} /> : <p className="empty">Choose two items to compare.</p>}
      </section>
    </main>
  )
}

function Differences({ left, right, words }: { left: Item; right: Item; words: boolean }) {
  const [result, setResult] = useState<Comparison | null>(null)
  const [problem, setProblem] = useState('')

  useEffect(() => {
    const abort = new AbortController()
    compare(left.bytes, right.bytes, words, abort.signal).then(
      (r) => {
        setResult(r)
        setProblem('')
      },
      (e: Error) => {
        if (!abort.signal.aborted) setProblem(e.message)
      },
    )
    return () => abort.abort()
  }, [left, right, words])

  if (problem) return <p className="note">{problem}</p>
  if (!result) return null
  return (
    <>
      <p className="note-line" role="status">
        {result.differences === 0 ? 'No differences' : `${result.differences.toLocaleString()} ${result.differences === 1 ? 'difference' : 'differences'}`}. <ins>Added</ins> <del>Deleted</del> <mark>Modified</mark>
      </p>
      <div className="exchange">
        <Shown title={`${left.id}. ${left.label}`} blocks={result.blocks} side="left" />
        <Shown title={`${right.id}. ${right.label}`} blocks={result.blocks} side="right" />
      </div>
    </>
  )
}

const TAGS = { deleted: 'del', added: 'ins', modified: 'mark' } as const

function Shown({ title, blocks, side }: { title: string; blocks: Block[]; side: 'left' | 'right' }) {
  return (
    <section className="message" aria-label={title}>
      <div className="title">
        <h2>{title}</h2>
      </div>
      <pre tabIndex={0}>
        {blocks.map((b, i) => {
          const text = textOf(b[side])
          if (b.kind === 'same' || !text) return text
          const Tag = TAGS[b.kind]
          return <Tag key={i}>{text}</Tag>
        })}
      </pre>
    </section>
  )
}
