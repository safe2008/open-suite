import { useEffect, useMemo, useState, type ReactNode } from 'react'
import { getTransforms, smartDecode, transform, type Step, type StepKind, type StepResult, type Transforms } from './api'
import { setDecoderText, useDecoderText } from './decoder'
import { hexOf, textOf, utf8 } from './bytes'

const NO_TRANSFORMS: Transforms = { decode: [], encode: [], hash: [] }
const MENUS: readonly [StepKind, string][] = [
  ['decode', 'Decode as'],
  ['encode', 'Encode as'],
  ['hash', 'Hash'],
]

/** Each result can be decoded, encoded or hashed in turn, and all of them follow when the text at the top changes. */
export function DecoderPage() {
  const [transforms, setTransforms] = useState(NO_TRANSFORMS)
  const text = useDecoderText()
  const [steps, setSteps] = useState<Step[]>([])
  const [results, setResults] = useState<StepResult[]>([])
  const [problem, setProblem] = useState('')
  const data = useMemo(() => utf8(text), [text])

  useEffect(() => {
    const abort = new AbortController()
    getTransforms(abort.signal).then(setTransforms, (e: Error) => {
      if (!abort.signal.aborted) setProblem(e.message)
    })
    return () => abort.abort()
  }, [])

  useEffect(() => {
    const abort = new AbortController()
    transform(data, steps, abort.signal).then(
      (r) => {
        setResults(r)
        setProblem('')
      },
      (e: Error) => {
        if (!abort.signal.aborted) setProblem(e.message)
      },
    )
    return () => abort.abort()
  }, [data, steps])

  // A step on a result takes the place of those that followed it.
  const add = (after: number, ...more: Step[]) => setSteps([...steps.slice(0, after), ...more])
  const smart = async (after: number, bytes: Uint8Array) => {
    try {
      const found = await smartDecode(bytes)
      if (found.length === 0) setProblem('This does not look encoded.')
      else add(after, ...found.map((name): Step => ({ kind: 'decode', name })))
    } catch (failure: unknown) {
      setProblem(failure instanceof Error ? failure.message : 'This could not be decoded.')
    }
  }

  return (
    <main className="decoder">
      {problem && (
        <p className="note" role="alert">
          {problem}
        </p>
      )}
      <section aria-label="Input">
        <textarea rows={7} aria-label="Data to decode or encode" spellCheck={false} value={text} onChange={(e) => setDecoderText(e.target.value)} />
        <Choices transforms={transforms} onAdd={(step) => add(0, step)} onSmart={() => void smart(0, data)} />
      </section>
      {steps.slice(0, results.length).map((step, i) => (
        <Result
          key={i}
          step={step}
          result={results[i]}
          transforms={transforms}
          onAdd={(next) => add(i + 1, next)}
          onSmart={(bytes) => void smart(i + 1, bytes)}
          onRemove={() => setSteps(steps.slice(0, i))}
        />
      ))}
    </main>
  )
}

interface ResultProps {
  step: Step
  result: StepResult
  transforms: Transforms
  onAdd: (step: Step) => void
  onSmart: (bytes: Uint8Array) => void
  onRemove: () => void
}

function Result({ step: { kind, name }, result, transforms, onAdd, onSmart, onRemove }: ResultProps) {
  const [hex, setHex] = useState(false)
  const title = `${{ decode: 'Decoded as', encode: 'Encoded as', hash: 'Hashed with' }[kind]} ${name}`
  // A hash is bytes that are no text.
  const asHex = hex || kind === 'hash'
  return (
    <section aria-label={title}>
      <div className="title">
        <h2>{title}</h2>
        <span className="grow" />
        <button type="button" onClick={onRemove}>
          Remove
        </button>
      </div>
      {'error' in result ? (
        <p className="note">{result.error}</p>
      ) : (
        <>
          <textarea rows={7} readOnly aria-label={`Result, ${title.toLowerCase()}`} value={asHex ? hexOf(result.bytes) : textOf(result.bytes)} />
          <Choices transforms={transforms} onAdd={onAdd} onSmart={() => onSmart(result.bytes)}>
            <label>
              <input type="checkbox" checked={asHex} disabled={kind === 'hash'} onChange={(e) => setHex(e.target.checked)} /> Hex
            </label>
          </Choices>
        </>
      )}
    </section>
  )
}

interface ChoicesProps {
  transforms: Transforms
  onAdd: (step: Step) => void
  onSmart: () => void
  children?: ReactNode
}

function Choices({ transforms, onAdd, onSmart, children }: ChoicesProps) {
  return (
    <div className="actions">
      {children}
      {MENUS.map(([kind, label]) => (
        <select key={kind} aria-label={label} value="" onChange={(e) => onAdd({ kind, name: e.target.value })}>
          <option value="" disabled>
            {label} ...
          </option>
          {transforms[kind].map((name) => (
            <option key={name}>{name}</option>
          ))}
        </select>
      ))}
      <button type="button" onClick={onSmart}>
        Smart decode
      </button>
    </div>
  )
}
