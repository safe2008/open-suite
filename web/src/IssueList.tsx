import { useCallback, useEffect, useState } from 'react'
import { getAdvisory, getIssueMessage, setFalsePositive, type Advisory, type Issue, type Issues } from './api'
import { MessageView } from './MessageView'

/** Issues, and the advisory of the one that is chosen. */
export function IssueList({ issues: { total, issues } }: { issues: Issues }) {
  const [chosen, setChosen] = useState<string | null>(null)
  if (total === 0) return <p className="empty">No issues were found.</p>
  const issue = issues.find((i) => i.key === chosen)
  return (
    <div className={issue ? 'beside' : 'fill'}>
      <div className="list">
        <IssueTable issues={issues} chosen={chosen} onChoose={setChosen} />
      </div>
      {issue && <AdvisoryView key={`${issue.key} ${issue.severity}`} issueKey={issue.key} />}
    </div>
  )
}

const severityClass = (severity: string) => `severity ${severity.toLowerCase().replace(' ', '-')}`

function AdvisoryView({ issueKey }: { issueKey: string }) {
  const [advisory, setAdvisory] = useState<Advisory | null>(null)
  const [problem, setProblem] = useState('')
  const request = useCallback((full: boolean, signal: AbortSignal) => getIssueMessage(issueKey, 'request', full, signal), [issueKey])
  const response = useCallback((full: boolean, signal: AbortSignal) => getIssueMessage(issueKey, 'response', full, signal), [issueKey])

  useEffect(() => {
    const abort = new AbortController()
    getAdvisory(issueKey, abort.signal).then(setAdvisory, (e: Error) => {
      if (!abort.signal.aborted) setProblem(e.message)
    })
    return () => abort.abort()
  }, [issueKey])

  if (problem) return <p className="note">{problem}</p>
  if (!advisory) return <div />
  const dismissed = advisory.severity === 'False positive'
  return (
    <article className="advisory" aria-label="Advisory">
      <h2>{advisory.title}</h2>
      <p>
        Severity: <b className={severityClass(advisory.severity)}>{advisory.severity}</b>, confidence: <b>{advisory.confidence}</b>
        {advisory.param && (
          <>
            , parameter: <code>{advisory.param}</code>
          </>
        )}
      </p>
      <button type="button" onClick={() => void setFalsePositive(issueKey, !dismissed).catch((e: Error) => setProblem(e.message))}>
        {dismissed ? 'This issue is real' : 'Mark as false positive'}
      </button>
      <Lines title="Where" lines={advisory.locations.map((path) => advisory.host + path)} />
      <Section title="Evidence" text={advisory.evidence} code />
      <Section title="Issue detail" text={advisory.detail} />
      <Section title="Issue description" text={advisory.background} />
      <Section title="Issue remediation" text={advisory.remediation} />
      <Lines title="References" lines={advisory.references} />
      <Lines title="Vulnerability classifications" lines={advisory.classifications} />
      {advisory.hasRequest && (
        <>
          <MessageView title="Request" load={request} empty="No request was kept." />
          <MessageView title="Response" load={response} empty="No response was kept." />
        </>
      )}
    </article>
  )
}

function Section({ title, text, code }: { title: string; text: string; code?: boolean }) {
  if (!text.trim()) return null
  return (
    <>
      <h3>{title}</h3>
      {code ? <pre>{text}</pre> : <p className="lines">{text}</p>}
    </>
  )
}

function Lines({ title, lines }: { title: string; lines: string[] }) {
  if (lines.length === 0) return null
  return (
    <>
      <h3>{title}</h3>
      <ul>
        {lines.map((line) => (
          <li key={line}>{/^https?:/.test(line) && title === 'References' ? <a href={line} target="_blank" rel="noreferrer">{line}</a> : line}</li>
        ))}
      </ul>
    </>
  )
}

function IssueTable({ issues, chosen, onChoose }: { issues: Issue[]; chosen: string | null; onChoose: (key: string) => void }) {
  return (
    <table className="history">
      <thead>
        <tr>
          <th>Issue type</th>
          <th className="host">Host</th>
          <th>Path</th>
          <th className="mime">Severity</th>
          <th className="mime">Confidence</th>
          <th className="time">Time</th>
        </tr>
      </thead>
      <tbody>
        {issues.map((i) => (
          <tr key={i.key} aria-selected={i.key === chosen} tabIndex={0} onClick={() => onChoose(i.key)} onKeyDown={(e) => e.key === 'Enter' && onChoose(i.key)}>
            <td title={i.title}>{i.title}</td>
            <td>{i.host}</td>
            <td title={i.path}>{i.path}</td>
            <td className={severityClass(i.severity)}>{i.severity}</td>
            <td>{i.confidence}</td>
            <td>{new Date(i.time).toLocaleTimeString()}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
