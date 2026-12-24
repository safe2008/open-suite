import { useCallback, useState } from 'react'
import { askCollaborator, getCollaborator, getInteraction, type Collaborator } from './api'
import { useAction, useLiveData, type Live } from './live'
import { MessageView } from './MessageView'

const NOTHING: Collaborator = { running: false, status: '', server: '', total: 0, interactions: [] }

export function CollaboratorPage({ live }: { live: Live }) {
  const { data, problem } = useLiveData(live, 'collaborator', getCollaborator, NOTHING)
  const [failure, act] = useAction()
  const [busy, setBusy] = useState(false)
  const [addresses, setAddresses] = useState<string[]>([])
  const [chosen, setChosen] = useState<number | null>(null)
  const { running, server, interactions } = data
  const open = interactions.find((i) => i.id === chosen)

  const start = () => {
    setBusy(true)
    act(askCollaborator('start').finally(() => setBusy(false)))
  }

  return (
    <>
      <div className="bar">
        {running ? (
          <>
            <button type="button" className="primary" onClick={() => act(askCollaborator('address').then((a) => setAddresses((now) => [a, ...now])))}>
              New address
            </button>
            <button type="button" onClick={() => act(askCollaborator('poll'))}>
              Poll now
            </button>
            <button type="button" onClick={() => act(askCollaborator('stop'))}>
              Stop
            </button>
          </>
        ) : (
          <button type="button" className="primary" disabled={busy} onClick={start}>
            {busy ? 'Starting' : 'Start'}
          </button>
        )}
        <span className="quiet" role="status" aria-label="Collaborator state">
          {running ? `Registered with ${server}` : `Not running. Starting registers with ${server}, which then sees every lookup of your addresses.`}
        </span>
        <span className="grow" />
        <button type="button" disabled={data.total === 0} onClick={() => act(askCollaborator('clear'))}>
          Clear
        </button>
      </div>
      {(failure || problem) && (
        <p className="note" role="alert">
          {failure || problem}
        </p>
      )}
      {addresses.length > 0 && (
        <ul className="addresses" aria-label="Addresses">
          {addresses.slice(0, 5).map((a) => (
            <li key={a}>
              <code>{a}</code> <Copy text={a} />
            </li>
          ))}
        </ul>
      )}
      <main className={open ? 'split' : ''}>
        <div className="list">
          <table className="history">
            <thead>
              <tr>
                <th className="number">#</th>
                <th className="size">Time</th>
                <th className="kind">Type</th>
                <th>Payload</th>
                <th>Source address</th>
              </tr>
            </thead>
            <tbody>
              {interactions.map((i) => (
                <tr key={i.id} tabIndex={0} aria-selected={i.id === chosen} onClick={() => setChosen(i.id)} onKeyDown={(e) => e.key === 'Enter' && setChosen(i.id)}>
                  <td className="number">{i.id}</td>
                  <td className="size">{new Date(i.time).toLocaleTimeString()}</td>
                  <td className="kind">{[i.protocol.toUpperCase(), i.queryType].filter(Boolean).join(' ')}</td>
                  <td title={i.payload}>{i.payload}</td>
                  <td>{i.address}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {data.total === 0 && <p className="empty">{running ? 'Nothing used an address yet.' : 'Interactions with your addresses are listed here.'}</p>}
          {data.total > interactions.length && <p className="empty">The newest {interactions.length.toLocaleString()} are listed.</p>}
        </div>
        {open && <Sides key={open.id} id={open.id} />}
      </main>
    </>
  )
}

function Copy({ text }: { text: string }) {
  const [done, setDone] = useState(false)
  return (
    <button type="button" onClick={() => void navigator.clipboard.writeText(text).then(() => setDone(true), () => setDone(false))}>
      {done ? 'Copied' : 'Copy'}
    </button>
  )
}

function Sides({ id }: { id: number }) {
  const request = useCallback((full: boolean, signal: AbortSignal) => getInteraction(id, 'request', full, signal), [id])
  const response = useCallback((full: boolean, signal: AbortSignal) => getInteraction(id, 'response', full, signal), [id])
  return (
    <div className="messages">
      <MessageView title="Request" load={request} empty="Nothing was sent along." />
      <MessageView title="Response" load={response} empty="The server recorded no answer." />
    </div>
  )
}
