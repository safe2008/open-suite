import { useCallback, useState } from 'react'
import { changeOrganizerItem, getOrganizer, getOrganizerMessage, ITEM_STATUSES, type Organizer, type OrganizerItem } from './api'
import { useAction, useLiveData, type Live } from './live'
import { MessageView } from './MessageView'

const NOTHING: Organizer = { items: [] }

export function OrganizerPage({ live, onRepeat }: { live: Live; onRepeat: (id: number) => void }) {
  const { data, problem } = useLiveData(live, 'organizer', getOrganizer, NOTHING)
  const [text, setText] = useState('')
  const [status, setStatus] = useState('')
  const [chosen, setChosen] = useState<number | null>(null)
  const [failure, act] = useAction()
  const wanted = text.toLowerCase()
  const items = data.items.filter(
    (i) => (!status || i.status === status) && `${i.host}${i.path} ${i.notes} ${i.collection}`.toLowerCase().includes(wanted),
  )
  const item = data.items.find((i) => i.id === chosen)

  return (
    <>
      <form className="bar" role="search" onSubmit={(e) => e.preventDefault()}>
        <input type="search" placeholder="Search addresses and notes" aria-label="Search the Organizer" value={text} onChange={(e) => setText(e.target.value)} />
        <select aria-label="Item status" value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">Any status</option>
          {ITEM_STATUSES.map((s) => (
            <option key={s}>{s}</option>
          ))}
        </select>
        <span className="quiet">
          {items.length.toLocaleString()} of {data.items.length.toLocaleString()}
        </span>
      </form>
      {(failure || problem) && (
        <p className="note" role="alert">
          {failure || problem}
        </p>
      )}
      <main className={item ? 'split' : ''}>
        <div className="list">
          <table className="history">
            <thead>
              <tr>
                <th className="time">Time</th>
                <th className="source">Status</th>
                <th className="mime">Tool</th>
                <th className="method">Method</th>
                <th className="host">Host</th>
                <th>Path</th>
                <th className="status">Code</th>
                <th>Notes</th>
              </tr>
            </thead>
            <tbody>
              {items.map((i) => (
                <tr key={i.id} aria-selected={i.id === chosen} tabIndex={0} onClick={() => setChosen(i.id)} onKeyDown={(e) => e.key === 'Enter' && setChosen(i.id)}>
                  <td>{new Date(i.time).toLocaleTimeString()}</td>
                  <td>{i.status}</td>
                  <td>{i.tool}</td>
                  <td>{i.method}</td>
                  <td title={i.host}>{i.host}</td>
                  <td title={i.path}>{i.path}</td>
                  <td className="status">{i.code || ''}</td>
                  <td title={i.notes}>{i.notes}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {data.items.length === 0 && live.connection === 'live' && (
            <p className="empty">Nothing was set aside yet. Choose a request in the history and send it here to come back to it later.</p>
          )}
          {data.items.length > 0 && items.length === 0 && <p className="empty">Nothing matches.</p>}
        </div>
        {item && <Item key={item.id} item={item} onAct={act} onRepeat={onRepeat} />}
      </main>
    </>
  )
}

interface ItemProps {
  item: OrganizerItem
  onAct: (action: Promise<void>) => void
  onRepeat: (id: number) => void
}

function Item({ item: { id, status, notes }, onAct, onRepeat }: ItemProps) {
  const [draft, setDraft] = useState<string | null>(null)
  const request = useCallback((full: boolean, signal: AbortSignal) => getOrganizerMessage(id, 'request', full, signal), [id])
  const response = useCallback((full: boolean, signal: AbortSignal) => getOrganizerMessage(id, 'response', full, signal), [id])

  const saveNotes = async () => {
    if (draft === null || draft === notes) return
    await changeOrganizerItem(id, 'notes', draft) // what was typed stays in the box when this fails
    setDraft(null)
  }

  return (
    <div className="contents">
      <div className="bar">
        <select aria-label="Status of this item" value={status} onChange={(e) => onAct(changeOrganizerItem(id, 'status', e.target.value))}>
          {ITEM_STATUSES.map((s) => (
            <option key={s}>{s}</option>
          ))}
        </select>
        <input
          type="text"
          className="notes"
          aria-label="Notes"
          placeholder="Notes"
          value={draft ?? notes}
          onChange={(e) => setDraft(e.target.value)}
          onBlur={() => onAct(saveNotes())}
          onKeyDown={(e) => e.key === 'Enter' && onAct(saveNotes())}
        />
        <button type="button" onClick={() => onRepeat(id)}>
          Send to Repeater
        </button>
        <button type="button" onClick={() => onAct(changeOrganizerItem(id, 'remove'))}>
          Delete item
        </button>
      </div>
      <div className="exchange">
        <MessageView title="Request" load={request} empty="No request was kept." />
        <MessageView title="Response" load={response} empty="No response was kept." />
      </div>
    </div>
  )
}
