import { useCallback, useState } from 'react'
import { getWebSocketMessage, getWebSockets, type WebSocketHistory } from './api'
import { useLiveData, type Live } from './live'
import { MessageView } from './MessageView'

const NOTHING: WebSocketHistory = { total: 0, matched: 0, messages: [] }

export function WebSocketsPage({ live }: { live: Live }) {
  const [text, setText] = useState('')
  const [chosen, setChosen] = useState<number | null>(null)
  const load = useCallback((signal: AbortSignal) => getWebSockets(text, signal), [text])
  const { data, problem } = useLiveData(live, 'websockets', load, NOTHING)

  return (
    <>
      <div className="bar">
        <input type="search" placeholder="Address or text" aria-label="Filter the messages" value={text} onChange={(e) => setText(e.target.value)} />
        <span className="quiet">
          {data.matched.toLocaleString()} of {data.total.toLocaleString()}
        </span>
      </div>
      {problem && (
        <p className="note" role="alert">
          {problem}
        </p>
      )}
      <main className={chosen === null ? '' : 'split'}>
        <div className="list">
          <table className="history">
            <thead>
              <tr>
                <th className="number">#</th>
                <th>URL</th>
                <th className="size">Direction</th>
                <th className="kind">Type</th>
                <th className="size">Length</th>
                <th>Message</th>
                <th className="size">Time</th>
              </tr>
            </thead>
            <tbody>
              {data.messages.map((m) => (
                <tr key={m.id} tabIndex={0} aria-selected={m.id === chosen} onClick={() => setChosen(m.id)} onKeyDown={(e) => e.key === 'Enter' && setChosen(m.id)}>
                  <td className="number">{m.id + 1}</td>
                  <td title={m.url}>{m.url}</td>
                  <td className="size">{m.toServer ? 'To server' : 'To client'}</td>
                  <td className="kind">{m.kind + (m.edited ? ', edited' : '')}</td>
                  <td className="size">{m.length.toLocaleString()}</td>
                  <td title={m.preview}>{m.preview}</td>
                  <td className="size">{new Date(m.time).toLocaleTimeString()}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {data.total === 0 && <p className="empty">No WebSocket messages yet.</p>}
          {data.matched > data.messages.length && <p className="empty">The newest {data.messages.length.toLocaleString()} are listed. Filter to see others.</p>}
        </div>
        {chosen !== null && <Chosen key={chosen} id={chosen} />}
      </main>
    </>
  )
}

function Chosen({ id }: { id: number }) {
  const load = useCallback((full: boolean, signal: AbortSignal) => getWebSocketMessage(id, full, signal), [id])
  return (
    <div className="messages">
      <MessageView title="Message" load={load} empty="This message carried nothing, or was let go to save memory." />
    </div>
  )
}
