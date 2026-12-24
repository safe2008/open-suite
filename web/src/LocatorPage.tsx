import { useState, type FormEvent } from 'react'
import { locate, type LocateType, type LocateWanted, type Located, type MessagePart } from './api'
import { Exchange } from './Exchange'

const TYPES: Record<LocateType, string> = { TEXT: 'Text', COMMENTS: 'Comments', SCRIPTS: 'Scripts', REFERENCES: 'References', PARAMETERS: 'Parameters' }
const PARTS: Record<MessagePart, string> = {
  requestHeaders: 'Request headers',
  requestBody: 'Request body',
  responseHeaders: 'Response headers',
  responseBody: 'Response body',
}

export function LocatorPage({ onRepeat }: { onRepeat: (number: number) => void }) {
  const [wanted, setWanted] = useState<LocateWanted>({
    type: 'TEXT',
    text: '',
    regex: false,
    matchCase: false,
    invert: false,
    inScope: false,
    parts: Object.keys(PARTS) as MessagePart[],
  })
  const [result, setResult] = useState<Located | null>(null)
  const [chosen, setChosen] = useState<number | null>(null)
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const change = (to: Partial<LocateWanted>) => setWanted({ ...wanted, ...to })
  const entry = result?.hits.find((h) => h.entry.number === chosen)?.entry

  const search = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setProblem('')
    setChosen(null)
    try {
      setResult(await locate(wanted))
    } catch (failure: unknown) {
      setResult(null)
      setProblem(failure instanceof Error ? failure.message : 'The search failed.')
    }
    setBusy(false)
  }

  const box = (label: string, checked: boolean, onChange: (on: boolean) => void) => (
    <label key={label}>
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} /> {label}
    </label>
  )

  return (
    <>
      <form className="bar wraps" onSubmit={(e) => void search(e)} aria-label="Search all traffic">
        <select aria-label="Search for" value={wanted.type} onChange={(e) => change({ type: e.target.value as LocateType })}>
          {Object.entries(TYPES).map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </select>
        <input type="search" aria-label="Text" placeholder={wanted.type === 'TEXT' ? 'Text to find' : 'Only those with this text'} spellCheck={false} value={wanted.text} onChange={(e) => change({ text: e.target.value })} />
        <button type="submit" className="primary" disabled={busy}>
          Search
        </button>
        {box('Regex', wanted.regex, (regex) => change({ regex }))}
        {box('Match case', wanted.matchCase, (matchCase) => change({ matchCase }))}
        {box('In scope only', wanted.inScope, (inScope) => change({ inScope }))}
        {wanted.type === 'TEXT' && (
          <>
            {box('Without the text', wanted.invert, (invert) => change({ invert }))}
            {(Object.keys(PARTS) as MessagePart[]).map((part) =>
              box(PARTS[part], wanted.parts.includes(part), (on) => change({ parts: on ? [...wanted.parts, part] : wanted.parts.filter((p) => p !== part) })),
            )}
          </>
        )}
      </form>
      {problem && (
        <p className="note" role="alert">
          {problem}
        </p>
      )}
      <main className={entry ? 'split' : ''}>
        <div className="list">
          {result && (
            <p className="note-line quiet" role="status" aria-label="Search result">
              {result.found.toLocaleString()} {result.found === 1 ? 'message' : 'messages'}
              {result.stopped && ', and the search stopped before the end'}
              {result.found > result.hits.length && `. The first ${result.hits.length.toLocaleString()} are listed`}
            </p>
          )}
          <table className="history">
            <thead>
              <tr>
                <th className="number">#</th>
                <th className="kind">Tool</th>
                <th>Host</th>
                <th>URL</th>
                <th className="status">Status</th>
                <th className="size">Matches</th>
                <th>First match</th>
              </tr>
            </thead>
            <tbody>
              {result?.hits.map(({ count, preview, entry: e }) => (
                <tr key={e.number} tabIndex={0} aria-selected={e.number === chosen} onClick={() => setChosen(e.number)} onKeyDown={(k) => k.key === 'Enter' && setChosen(e.number)}>
                  <td className="number">{e.number}</td>
                  <td className="kind">{e.tool}</td>
                  <td>{e.host}</td>
                  <td title={e.path}>{e.path}</td>
                  <td className={`status s${Math.floor(e.status / 100)}`}>{e.status || ''}</td>
                  <td className="size">{count || ''}</td>
                  <td title={preview}>{preview}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {!result && <p className="empty">Search the requests and responses of every tool.</p>}
        </div>
        {entry && <Exchange key={entry.number} entry={entry} onRepeat={onRepeat} />}
      </main>
    </>
  )
}
