import { useMemo, useState } from 'react'
import { CommitInput } from './CommitInput'
import { ChevronDown, Cross } from './icons'
import { decoded, inspectRequest, inspectResponse, withValue, type Part } from './inspect'

interface Props {
  request: string
  response: string
  /** Given the whole request with one value changed; without it nothing can be changed. */
  onChange?: (request: string) => void
  onClose: () => void
}

/** The parts of a request and its response, each value open to change where the request can be. */
export function Inspector({ request, response, onChange, onClose }: Props) {
  const parts = useMemo(() => inspectRequest(request), [request])
  const answered = useMemo(() => inspectResponse(response), [response])
  return (
    <aside className="inspector" aria-label="Inspector">
      <div className="title">
        <h2>Inspector</h2>
        <span className="grow" />
        <button type="button" className="icon" aria-label="Close the Inspector" onClick={onClose}>
          <Cross />
        </button>
      </div>
      <div className="sections">
        <Section name="Request attributes" parts={parts.attributes} request={request} onChange={onChange} />
        <Section name="Request query parameters" parts={parts.query} request={request} onChange={onChange} />
        <Section name="Request body parameters" parts={parts.body} request={request} onChange={onChange} />
        <Section name="Request cookies" parts={parts.cookies} request={request} onChange={onChange} />
        <Section name="Request headers" parts={parts.headers} request={request} onChange={onChange} />
        <Section name="Response headers" parts={answered} />
      </div>
    </aside>
  )
}

interface SectionProps {
  name: string
  parts: Part[]
  request?: string
  onChange?: (request: string) => void
}

function Section({ name, parts, request, onChange }: SectionProps) {
  const [open, setOpen] = useState(false)
  return (
    <>
      <button type="button" className="section" aria-expanded={open} onClick={() => setOpen(!open)}>
        {name}
        <span className="grow" />
        <span className="count">{parts.length}</span>
        <ChevronDown />
      </button>
      {open && parts.length === 0 && <p className="quiet none">None.</p>}
      {open && parts.length > 0 && (
        <dl>
          {parts.map((part, i) => {
            const plain = decoded(part.value)
            return (
              <div key={i}>
                <dt title={part.name}>{part.name}</dt>
                <dd>
                  {onChange && request !== undefined ? (
                    <CommitInput label={`${part.name}, ${name.toLowerCase()}`} className="value" value={part.value} onCommit={(to) => onChange(withValue(request, part, to))} />
                  ) : (
                    <span>{part.value}</span>
                  )}
                  {plain !== null && <small className="quiet">Decoded: {plain}</small>}
                </dd>
              </div>
            )
          })}
        </dl>
      )}
    </>
  )
}
