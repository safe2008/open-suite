import { useEffect, useRef, useState, type FormEvent } from 'react'
import { startScan } from './api'

const CONFIGURATIONS = {
  Lightweight: 'A quick look: a shallow crawl and the fastest checks',
  Fast: 'A few minutes of crawling and the checks that matter most',
  Balanced: 'The usual choice',
  Deep: 'No time limit, and every check at its strongest',
} as const
type Configuration = keyof typeof CONFIGURATIONS

interface Props {
  /** What has to be installed first, or empty. */
  missing: string
  /** The addresses it starts with, one to a line. */
  addresses?: string
  onClose: () => void
  onStarted: (number: number) => void
}

export function NewScan({ missing, addresses = '', onClose, onStarted }: Props) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [urls, setUrls] = useState(addresses)
  const [audit, setAudit] = useState(true)
  const [configuration, setConfiguration] = useState<Configuration>('Balanced')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [problem, setProblem] = useState(missing)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    dialog.current?.showModal()
  }, [])

  const submit = async (e: FormEvent) => {
    e.preventDefault()
    setBusy(true)
    setProblem('')
    try {
      const wanted = urls.split('\n').map((u) => u.trim()).filter(Boolean)
      onStarted(await startScan({ urls: wanted, audit, configuration, username, password }))
    } catch (failure: unknown) {
      setProblem(failure instanceof Error ? failure.message : 'The scan was not started.')
      setBusy(false)
    }
  }

  return (
    <dialog ref={dialog} aria-label="New scan" onClose={onClose}>
      <form onSubmit={submit}>
        <h2>New scan</h2>
        <fieldset>
          <legend>Scan type</legend>
          <label>
            <input type="radio" name="type" checked={audit} onChange={() => setAudit(true)} /> Crawl and audit
          </label>
          <label>
            <input type="radio" name="type" checked={!audit} onChange={() => setAudit(false)} /> Crawl
          </label>
        </fieldset>
        <label className="field">
          Addresses to scan, one to a line
          <textarea rows={4} value={urls} placeholder="https://example.com/" spellCheck={false} onChange={(e) => setUrls(e.target.value)} />
        </label>
        <label className="field">
          Configuration
          <select value={configuration} onChange={(e) => setConfiguration(e.target.value as Configuration)}>
            {Object.keys(CONFIGURATIONS).map((name) => (
              <option key={name}>{name}</option>
            ))}
          </select>
          <span className="quiet">{CONFIGURATIONS[configuration]}</span>
        </label>
        <fieldset>
          <legend>Login, if the site has one</legend>
          <label className="field">
            Username
            <input type="text" autoComplete="off" value={username} onChange={(e) => setUsername(e.target.value)} />
          </label>
          <label className="field">
            Password
            <input type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
          </label>
        </fieldset>
        <p className="quiet">A scan sends many requests, some of them attacks. Scan only what you are allowed to test.</p>
        {problem && (
          <p className="note" role="alert">
            {problem}
          </p>
        )}
        <div className="actions">
          <button type="button" onClick={() => dialog.current?.close()}>
            Cancel
          </button>
          <button type="submit" className="primary" disabled={busy}>
            Start scan
          </button>
        </div>
      </form>
    </dialog>
  )
}
