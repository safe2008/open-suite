import { useEffect, useState } from 'react'
import { getMessage, type Entry, type Message, type Side } from './api'

interface Props {
  entry: Entry
  side: Side
}

export function MessageView({ entry, side }: Props) {
  const [message, setMessage] = useState<Message | null>(null)
  const [problem, setProblem] = useState('')
  const [full, setFull] = useState(false)
  const { number, status, length } = entry

  // The status and length are here because a response arrives after its row does.
  useEffect(() => {
    const abort = new AbortController()
    getMessage(number, side, full, abort.signal)
      .then((m) => {
        setMessage(m)
        setProblem('')
      })
      .catch((e: Error) => {
        if (!abort.signal.aborted) setProblem(e.message)
      })
    return () => abort.abort()
  }, [number, side, full, status, length])

  const empty = side === 'response' ? entry.error || 'No response yet.' : 'No request was recorded.'
  return (
    <section className="message" aria-label={side}>
      <h2>{side === 'request' ? 'Request' : 'Response'}</h2>
      {side === 'response' && entry.note && <p className="note">{entry.note}</p>}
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
