import { useCallback, useEffect, useState } from 'react'
import { getAdvisory, getIssueMessage, setFalsePositive, type Advisory, type Issue, type Issues } from './api'
import { Filter } from './Chips'
import { DataTable, has, type Column } from './DataTable'
import { Columns, Rows } from './icons'
import { MessageView } from './MessageView'
import { when } from './when'

const GROUPS = {
  Severity: ['High', 'Medium', 'Low', 'Information', 'False positive'],
  Confidence: ['Certain', 'Firm', 'Tentative'],
} as const
const SERIOUS: readonly string[] = GROUPS.Severity
const SURE: readonly string[] = GROUPS.Confidence

/** The colour is how serious an issue is, and the sign how sure. */
export function IssueType({ issue: { title, severity, confidence } }: { issue: Issue }) {
  const sign = confidence === 'Tentative' ? '?' : severity === 'Information' ? 'i' : '!'
  return (
    <>
      <b className={`sign ${severity.toLowerCase().replace(' ', '-')}`} aria-hidden="true">
        {sign}
      </b>
      {title}
    </>
  )
}

export const ISSUE_COLUMNS = {
  time: { name: 'Time', className: 'when', value: (i) => i.time, show: (i) => when(i.time) },
  source: { name: 'Source', className: 'source', value: (i) => i.source },
  type: { name: 'Issue type', value: (i) => i.title, show: (i) => <IssueType issue={i} /> },
  site: { name: 'Host', className: 'site', value: (i) => i.site || i.host },
  path: { name: 'Path', value: (i) => i.path },
  param: { name: 'Insertion point', className: 'point', value: (i) => i.param },
  // The most serious and the surest come first, which the letters would not give.
  severity: { name: 'Severity', className: 'mime', value: (i) => SERIOUS.indexOf(i.severity), show: (i) => i.severity },
  confidence: { name: 'Confidence', className: 'mime', value: (i) => SURE.indexOf(i.confidence), show: (i) => i.confidence },
  comment: { name: 'Comment', className: 'source', value: (i) => i.comment },
} as const satisfies Record<string, Column<Issue>>

const LISTED: Column<Issue>[] = Object.values(ISSUE_COLUMNS)

/** What narrows a list of issues, and the issues that are left. */
export function useIssueFilter(issues: Issue[]) {
  const [off, setOff] = useState<ReadonlySet<string>>(new Set())
  const [text, setText] = useState('')
  const left = issues.filter((i) => !off.has(i.severity) && !off.has(i.confidence) && has(text, i.title, i.site, i.path, i.param, i.source, i.comment))
  const bar = (
    <>
      <Filter groups={GROUPS} off={off} onChange={setOff} />
      <span className="grow" />
      <input type="search" placeholder="Search" aria-label="Search issues" value={text} onChange={(e) => setText(e.target.value)} />
    </>
  )
  return { left, bar }
}

interface Props {
  issues: Issues
  /** The issue to start with. */
  first?: string | null
}

/** Issues, and the advisory of the one that is chosen. */
export function IssueList({ issues: { total, issues }, first = null }: Props) {
  const [chosen, setChosen] = useState(first)
  const [beside, setBeside] = useState(false)
  const { left, bar } = useIssueFilter(issues)
  if (total === 0) return <p className="empty">No issues were found.</p>
  const issue = issues.find((i) => i.key === chosen)
  return (
    <div className="contents">
      <div className="bar">
        {bar}
        <span className="chips" role="group" aria-label="Where the advisory is">
          <button type="button" className="icon" aria-label="Beside the list" title="Beside the list" aria-pressed={beside} onClick={() => setBeside(true)}>
            <Columns />
          </button>
          <button type="button" className="icon" aria-label="Below the list" title="Below the list" aria-pressed={!beside} onClick={() => setBeside(false)}>
            <Rows />
          </button>
        </span>
      </div>
      <div className={issue ? (beside ? 'beside' : 'halves') : 'fill'}>
        <div className="list">
          <DataTable label="Issues" wide columns={LISTED} rows={left} keyOf={(i) => i.key} chosen={chosen} onChoose={(i) => setChosen(i.key)} />
          {left.length === 0 && <p className="empty">Nothing matches this filter.</p>}
          {total > issues.length && <p className="empty">The {issues.length.toLocaleString()} most serious are listed.</p>}
        </div>
        {issue && <AdvisoryView key={`${issue.key} ${issue.severity}`} issueKey={issue.key} />}
      </div>
    </div>
  )
}

const severityClass = (severity: string) => `severity ${severity.toLowerCase().replace(' ', '-')}`

function AdvisoryView({ issueKey }: { issueKey: string }) {
  const [advisory, setAdvisory] = useState<Advisory | null>(null)
  const [problem, setProblem] = useState('')
  const [tab, setTab] = useState<'Advisory' | 'Request' | 'Response'>('Advisory')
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
    <div className="contents advised">
      <nav aria-label="Of the chosen issue">
        {(['Advisory', 'Request', 'Response'] as const).map((name) => (
          <button type="button" key={name} disabled={name !== 'Advisory' && !advisory.hasRequest} aria-current={tab === name ? 'page' : undefined} onClick={() => setTab(name)}>
            {name}
          </button>
        ))}
      </nav>
      {tab === 'Request' && <MessageView title="Request" load={request} empty="No request was kept." copy />}
      {tab === 'Response' && <MessageView title="Response" load={response} empty="No response was kept." copy />}
      {tab === 'Advisory' && (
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
        </article>
      )}
    </div>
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
