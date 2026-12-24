import { useEffect, useState, type ReactNode } from 'react'
import type { Message } from './api'

interface Props {
  title: string
  /** Asked again whenever it is another function, so it has to be memoised. */
  load: (full: boolean, signal: AbortSignal) => Promise<Message>
  /** What is said when there are no bytes. */
  empty: string
  note?: string
  /** What goes beside the title. */
  children?: ReactNode
}

export function MessageView({ title, load, empty, note, children }: Props) {
  const [message, setMessage] = useState<Message | null>(null)
  const [problem, setProblem] = useState('')
  const [full, setFull] = useState(false)

  useEffect(() => {
    const abort = new AbortController()
    load(full, abort.signal)
      .then((m) => {
        setMessage(m)
        setProblem('')
      })
      .catch((e: Error) => {
        if (!abort.signal.aborted) setProblem(e.message)
      })
    return () => abort.abort()
  }, [load, full])

  return (
    <section className="message" aria-label={title}>
      <div className="title">
        <h2>{title}</h2>
        <span className="grow" />
        {children}
      </div>
      {note && <p className="note">{note}</p>}
      {problem && <p className="note">{problem}</p>}
      {message && message.bytes.length === 0 && <p className="note">{empty}</p>}
      {message && message.bytes.length > 0 && <pre tabIndex={0}>{shown(message.bytes)}</pre>}
      {message && message.bytes.length < message.fullLength && (
        <button type="button" onClick={() => setFull(true)}>
          Show all {message.fullLength.toLocaleString()} bytes
        </button>
      )}
    </section>
  )
}

/** The message as text. It is only ever put on the page as text, so nothing in it can run. */
function shown(bytes: Uint8Array): string {
  const body = bodyStart(bytes)
  const head = new TextDecoder().decode(bytes.subarray(0, body))
  if (bytes.subarray(body, body + 8192).includes(0)) {
    return `${head}[${(bytes.length - body).toLocaleString()} bytes of binary data]`
  }
  return head + new TextDecoder().decode(bytes.subarray(body))
}

function bodyStart(bytes: Uint8Array): number {
  for (let i = 0; i + 3 < bytes.length; i++) {
    if (bytes[i] === 13 && bytes[i + 1] === 10 && bytes[i + 2] === 13 && bytes[i + 3] === 10) return i + 4
  }
  return bytes.length
}
