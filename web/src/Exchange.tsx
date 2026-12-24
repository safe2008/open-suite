import { useCallback, useState } from 'react'
import { getMessage, organize, type Entry, type Side } from './api'
import { sendToComparer } from './comparer'
import { sendToIntruder } from './intruder'
import { MessageView } from './MessageView'

/** A request and its response, side by side. */
export function Exchange({ entry, onRepeat }: { entry: Entry; onRepeat: (number: number) => void }) {
  const { number, status, length } = entry
  const [kept, setKept] = useState<'no' | 'yes' | 'failed'>('no')
  const request = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'request', full, signal), [number])
  // The status and length are here because a response arrives after its row does.
  const response = useCallback((full: boolean, signal: AbortSignal) => getMessage(number, 'response', full, signal), [number, status, length])
  const whole = async (side: Side) => (await getMessage(number, side, true)).bytes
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
        <Send to="Intruder" send={async () => sendToIntruder(entry.host, await whole('request'))} />
        <Send to="Comparer" send={async () => sendToComparer(`request ${number}`, await whole('request'))} />
      </MessageView>
      <MessageView title="Response" load={response} empty={entry.error || 'No response yet.'} note={entry.note}>
        <Send to="Comparer" send={async () => sendToComparer(`response ${number}`, await whole('response'))} />
      </MessageView>
    </div>
  )
}

interface SendProps {
  to: 'Comparer' | 'Intruder'
  /** What is sent is all of the message, and not only the start that is shown. */
  send: () => Promise<unknown>
}

function Send({ to, send }: SendProps) {
  const [done, setDone] = useState<'no' | 'yes' | 'failed'>('no')
  return (
    <button type="button" onClick={() => void send().then(() => setDone('yes'), () => setDone('failed'))}>
      {{ no: `Send to ${to}`, yes: `In the ${to}`, failed: 'Not sent, try again' }[done]}
    </button>
  )
}
