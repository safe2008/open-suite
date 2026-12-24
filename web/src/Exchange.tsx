import { useCallback, useState } from 'react'
import { getMessage, organize, type Entry } from './api'
import { MessageView } from './MessageView'

/** A request and its response, side by side. */
export function Exchange({ entry, onRepeat }: { entry: Entry; onRepeat: (number: number) => void }) {
  const { number, status, length } = entry
  const [kept, setKept] = useState<'no' | 'yes' | 'failed'>('no')
  const request = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'request', full, signal), [number])
  // The status and length are here because a response arrives after its row does.
  const response = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'response', full, signal), [number, status, length])
  return (
    <div className="messages">
      <MessageView title="Request" load={request} empty="No request was recorded.">
        <button
          type="button"
          disabled={kept === 'yes'}
          onClick={() => void organize(number).then(() => setKept('yes'), () => setKept('failed'))}
        >
          {{ no: 'Send to Organizer', yes: 'In the Organizer', failed: 'Not sent, try again' }[kept]}
        </button>
        <button type="button" onClick={() => onRepeat(number)}>
          Send to Repeater
        </button>
      </MessageView>
      <MessageView title="Response" load={response} empty={entry.error || 'No response yet.'} note={entry.note} />
    </div>
  )
}
