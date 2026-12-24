import { useState } from 'react'
import { analyseTokens, type TokenOptions, type TokenReport } from './api'

const REPORTS = { summary: 'Summary', characters: 'Character-level analysis', bits: 'Bit-level analysis' } as const

export function SequencerPage() {
  const [text, setText] = useState('')
  const [options, setOptions] = useState<TokenOptions>({ base64: false, deviation: '5', padEnd: false, pad: '0' })
  const [report, setReport] = useState<TokenReport | null>(null)
  const [shown, setShown] = useState<keyof TokenReport>('summary')
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false)
  const tokens = text.split(/\r?\n/).filter((t) => t !== '')
  const change = (to: Partial<TokenOptions>) => setOptions({ ...options, ...to })

  const analyse = async () => {
    setBusy(true)
    setProblem('')
    try {
      setReport(await analyseTokens(tokens, options))
    } catch (failure: unknown) {
      setReport(null)
      setProblem(failure instanceof Error ? failure.message : 'The analysis failed.')
    }
    setBusy(false)
  }

  return (
    <main className="halves">
      <section className="contents" aria-label="Tokens">
        <div className="bar">
          <button type="button" className="primary" disabled={busy || tokens.length === 0} onClick={() => void analyse()}>
            Analyze now
          </button>
          <label className="file">
            Load a file{' '}
            <input type="file" onChange={(e) => void e.target.files?.[0]?.text().then(setText, () => setProblem('The file could not be read.'))} />
          </label>
          <span className="quiet">
            {tokens.length.toLocaleString()} {tokens.length === 1 ? 'token' : 'tokens'}
          </span>
        </div>
        <div className="bar">
          <label>
            <input type="checkbox" checked={options.base64} onChange={(e) => change({ base64: e.target.checked })} /> Base64-decode first
          </label>
          <label>
            Ignore lengths off by more than <input type="text" inputMode="numeric" size={3} value={options.deviation} onChange={(e) => change({ deviation: e.target.value })} />
          </label>
          <label>
            Pad short ones at the{' '}
            <select value={options.padEnd ? 'end' : 'start'} onChange={(e) => change({ padEnd: e.target.value === 'end' })}>
              <option value="start">start</option>
              <option value="end">end</option>
            </select>{' '}
            with <input type="text" size={2} maxLength={2} aria-label="Padding character" value={options.pad} onChange={(e) => change({ pad: e.target.value })} />
          </label>
        </div>
        {problem && (
          <p className="note" role="alert">
            {problem}
          </p>
        )}
        <textarea className="editor" aria-label="Tokens, one to a line" placeholder="Paste tokens here, one to a line" spellCheck={false} value={text} onChange={(e) => setText(e.target.value)} />
      </section>
      <section className="contents" aria-label="Analysis">
        <div className="bar" role="group" aria-label="Report">
          {(Object.keys(REPORTS) as (keyof TokenReport)[]).map((key) => (
            <button type="button" key={key} aria-pressed={key === shown} onClick={() => setShown(key)}>
              {REPORTS[key]}
            </button>
          ))}
        </div>
        {report ? <pre className="report">{report[shown]}</pre> : <p className="empty">Paste a sample of session tokens to see how random they are. The more there are, the more the result is worth.</p>}
      </section>
    </main>
  )
}
