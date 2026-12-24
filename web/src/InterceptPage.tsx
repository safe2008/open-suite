import { useEffect, useState } from 'react'
import { getHeld, releaseAll, releaseHeld, setIntercept, type Held, type Intercept } from './api'
import { retype, toBytes, toEditable, type Editable } from './edit'
import { useAction } from './live'

interface Props {
  intercept: Intercept
  problem: string
}

export function InterceptPage({ intercept, problem }: Props) {
  const { enabled, requests, responses, held } = intercept
  const [selected, setSelected] = useState<number | null>(null)
  const [failure, act] = useAction()
  // By message, so looking at another one does not lose what was typed.
  const [drafts, setDrafts] = useState<Record<number, Editable>>({})
  const current = held.find((h) => h.id === selected) ?? held.at(0)

  return (
    <>
      <div className="bar">
        <button type="button" className={enabled ? 'primary' : ''} aria-pressed={enabled} onClick={() => act(setIntercept({ enabled: !enabled }))}>
          {enabled ? 'Intercept is on' : 'Intercept is off'}
        </button>
        <label>
          <input type="checkbox" checked={requests} onChange={(e) => act(setIntercept({ requests: e.target.checked }))} />
          Hold requests
        </label>
        <label>
          <input type="checkbox" checked={responses} onChange={(e) => act(setIntercept({ responses: e.target.checked }))} />
          Hold responses
        </label>
        <span className="grow" />
        <button type="button" disabled={held.length === 0} onClick={() => act(releaseAll('forward'))}>
          Forward all
        </button>
        <button type="button" disabled={held.length === 0} onClick={() => act(releaseAll('drop'))}>
          Drop all
        </button>
      </div>
      {(failure || problem) && (
        <p className="note" role="alert">
          {failure || problem}
        </p>
      )}

      {current ? (
        <main className="intercept">
          <ul className="held" aria-label="Held messages">
            {held.map((h) => (
              <li key={h.id}>
                <button type="button" aria-current={h.id === current.id} onClick={() => setSelected(h.id)} title={h.host + h.path}>
                  <b>{h.kind === 'request' ? h.method : `${h.status} to ${h.method}`}</b> {h.path}
                  <small>{h.host}</small>
                </button>
              </li>
            ))}
          </ul>
          <Editor
            key={current.id}
            held={current}
            draft={drafts[current.id]}
            onDraft={(draft) => setDrafts((now) => ({ ...now, [current.id]: draft }))}
            onAct={act}
          />
        </main>
      ) : (
        <main>
          <p className="empty">
            {enabled
              ? requests || responses
                ? `Waiting for a ${requests ? 'request' : 'response'}. Images, styles and scripts are let through.`
                : 'Neither requests nor responses are held. Choose which above.'
              : 'Turn intercept on to hold requests here before they are sent, so you can read, edit, forward or drop them.'}
          </p>
        </main>
      )}
    </>
  )
}

interface EditorProps {
  held: Held
  draft: Editable | undefined
  onDraft: (draft: Editable) => void
  onAct: (action: Promise<void>) => void
}

function Editor({ held, draft, onDraft, onAct }: EditorProps) {
  const [message, setMessage] = useState<(Editable & { whole: boolean }) | null>(null)
  const [holdResponse, setHoldResponse] = useState(false)

  useEffect(() => {
    const abort = new AbortController()
    getHeld(held.id, abort.signal).then(
      ({ bytes, fullLength }) => setMessage({ ...toEditable(bytes), whole: bytes.length === fullLength }),
      (e: Error) => {
        if (!abort.signal.aborted) onAct(Promise.reject(e))
      },
    )
    return () => abort.abort()
    // Once per message: the held bytes never change.
  }, [held.id])

  const shown = draft ?? message
  const edited = message !== null && draft !== undefined && draft.text !== message.text

  const forward = async () => {
    // Unedited, the message goes on as the proxy has it, and not by way of this page.
    await releaseHeld(held.id, 'forward', { holdResponse, edited: edited ? toBytes(draft, draft.text) : undefined })
  }

  return (
    <section className="editor" aria-label={`Held ${held.kind}`}>
      <div className="bar">
        <button type="button" className="primary" disabled={!message} onClick={() => onAct(forward())}>
          {edited ? 'Forward edited' : 'Forward'}
        </button>
        <button type="button" onClick={() => onAct(releaseHeld(held.id, 'drop'))}>
          Drop
        </button>
        {held.kind === 'request' && (
          <label>
            <input type="checkbox" checked={holdResponse} onChange={(e) => setHoldResponse(e.target.checked)} />
            Hold the response to this
          </label>
        )}
      </div>
      {message && !message.whole && <p className="note">Too large to edit here. This is its beginning; all of it is forwarded.</p>}
      {message && message.whole && !message.utf8 && <p className="note">Not UTF-8 text: each character shown stands for one byte.</p>}
      <textarea
        aria-label="Message"
        spellCheck={false}
        autoCapitalize="off"
        autoCorrect="off"
        readOnly={!message?.whole}
        value={shown?.text ?? ''}
        onChange={(e) => shown && onDraft(retype(shown, e.target.value))}
      />
    </section>
  )
}
