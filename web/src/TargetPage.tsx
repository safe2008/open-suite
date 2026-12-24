import { useCallback, useState, type FormEvent, type KeyboardEvent } from 'react'
import {
  changeScope,
  getScope,
  getSiteIssues,
  getSiteItems,
  getSiteTree,
  setInScope,
  type Issues,
  type Scope,
  type ScopeList,
  type SiteItems,
  type SiteNode,
  type SiteTree,
} from './api'
import { Exchange } from './Exchange'
import { HistoryTable } from './HistoryTable'
import { IssueList } from './IssueList'
import { useAction, useLiveData, type Live } from './live'
import { Page } from './Page'

const NO_TREE: SiteTree = { cut: false, rows: [] }
const NO_ITEMS: SiteItems = { total: 0, items: [] }
const NO_ISSUES: Issues = { total: 0, issues: [] }
const NO_SCOPE: Scope = { include: [], exclude: [] }

interface Props {
  live: Live
  scopeShown: boolean
  /** Open a Repeater tab on an item. */
  onRepeat: (number: number) => void
}

export function TargetPage({ live, scopeShown, onRepeat }: Props) {
  return (
    <>
      <Page shown={!scopeShown}>
        <SiteMap live={live} onRepeat={onRepeat} />
      </Page>
      <Page shown={scopeShown}>
        <ScopePage live={live} />
      </Page>
    </>
  )
}

function SiteMap({ live, onRepeat }: { live: Live; onRepeat: (number: number) => void }) {
  const [open, setOpen] = useState<ReadonlySet<number>>(new Set())
  const [inScope, setInScopeOnly] = useState(false)
  const [chosen, setChosen] = useState<number | null>(null)
  const [failure, act] = useAction()
  const load = useCallback((signal: AbortSignal) => getSiteTree(open, inScope, signal), [open, inScope])
  const { data: tree, problem } = useLiveData(live, 'sitemap', load, NO_TREE)
  const node = tree.rows.find((r) => r.id === chosen)

  const toggle = ({ id }: SiteNode, to: boolean) => {
    if (to === open.has(id)) return
    const next = new Set(open)
    if (to) next.add(id)
    else next.delete(id)
    setOpen(next)
  }

  const onKeyDown = (e: KeyboardEvent) => {
    const at = tree.rows.findIndex((r) => r.id === chosen)
    const row = tree.rows[at]
    if (e.key === 'ArrowDown') setChosen(tree.rows[Math.min(at + 1, tree.rows.length - 1)]?.id ?? null)
    else if (e.key === 'ArrowUp') setChosen(tree.rows[Math.max(at - 1, 0)]?.id ?? null)
    else if (e.key === 'ArrowRight' && row?.hasChildren) toggle(row, true)
    else if (e.key === 'ArrowLeft' && row) toggle(row, false)
    else return
    e.preventDefault()
  }

  return (
    <>
      <div className="bar">
        <label>
          <input type="checkbox" checked={inScope} onChange={(e) => setInScopeOnly(e.target.checked)} />
          Show only in-scope items
        </label>
        <span className="grow" />
        <button type="button" disabled={!node} onClick={() => node && act(setInScope(node.id, !node.inScope))}>
          {node?.inScope ? 'Remove from scope' : 'Add to scope'}
        </button>
      </div>
      {(failure || problem) && (
        <p className="note" role="alert">
          {failure || problem}
        </p>
      )}
      <main className="site-map">
        <div className="list">
          <ul className="tree" role="tree" aria-label="Site map" tabIndex={0} onKeyDown={onKeyDown}>
            {tree.rows.map((row) => (
              <li
                key={row.id}
                role="treeitem"
                aria-level={row.depth + 1}
                aria-selected={row.id === chosen}
                aria-expanded={row.hasChildren ? row.open : undefined}
                className={row.requested ? '' : 'quiet'}
                title={row.requested ? row.label : `${row.label} (seen as a link, not requested)`}
                style={{ paddingLeft: 8 + row.depth * 16 }}
                onClick={() => setChosen(row.id)}
                onDoubleClick={() => toggle(row, !row.open)}
              >
                <span
                  className="turn"
                  aria-hidden="true"
                  onClick={(e) => {
                    e.stopPropagation()
                    toggle(row, !row.open)
                  }}
                >
                  {row.hasChildren && (row.open ? '▾' : '▸')}
                </span>
                {row.label}
                {row.host && row.inScope && <small> in scope</small>}
              </li>
            ))}
          </ul>
          {tree.rows.length === 0 && live.connection === 'live' && (
            <p className="empty">{inScope ? 'Nothing in the map is in scope.' : 'Sites appear here as the proxy sees them.'}</p>
          )}
          {tree.cut && <p className="empty">There is more than can be listed. Close some folders to see the rest.</p>}
        </div>
        {node ? <Contents key={node.id} live={live} node={node} onRepeat={onRepeat} /> : <p className="empty">Choose a site or a folder to see what is in it.</p>}
      </main>
    </>
  )
}

function Contents({ live, node: { id }, onRepeat }: { live: Live; node: SiteNode; onRepeat: (number: number) => void }) {
  const [shown, setShown] = useState<'Contents' | 'Issues'>('Contents')
  const [selected, setSelected] = useState<number | null>(null)
  const loadItems = useCallback((signal: AbortSignal) => getSiteItems(id, signal), [id])
  const loadIssues = useCallback((signal: AbortSignal) => getSiteIssues(id, signal), [id])
  const { data: contents } = useLiveData(live, 'sitemap', loadItems, NO_ITEMS)
  const { data: issues } = useLiveData(live, 'issues', loadIssues, NO_ISSUES)
  const item = contents.items.find((i) => i.entry.number === selected)

  return (
    <div className="contents">
      <nav aria-label="Of the chosen item">
        {(['Contents', 'Issues'] as const).map((name) => (
          <button type="button" key={name} aria-current={shown === name ? 'page' : undefined} onClick={() => setShown(name)}>
            {name} ({(name === 'Contents' ? contents.total : issues.total).toLocaleString()})
          </button>
        ))}
      </nav>
      {shown === 'Issues' ? (
        <IssueList issues={issues} />
      ) : (
        <div className={item ? 'halves' : 'fill'}>
          <div className="list">
            <HistoryTable entries={contents.items.map((i) => i.entry)} selected={selected} onSelect={setSelected} />
            {contents.total > contents.items.length && <p className="empty">The newest {contents.items.length.toLocaleString()} are listed.</p>}
          </div>
          {item &&
            (item.requested ? (
              <Exchange key={item.entry.number} entry={item.entry} onRepeat={onRepeat} />
            ) : (
              <p className="empty">This was seen as a link in a page and has not been requested.</p>
            ))}
        </div>
      )}
    </div>
  )
}

function ScopePage({ live }: { live: Live }) {
  const { data: scope, problem } = useLiveData(live, 'scope', getScope, NO_SCOPE)
  return (
    <main className="scope">
      {problem && <p className="note">{problem}</p>}
      <p className="quiet">The scope says which sites are being tested. An address covers everything that begins with it.</p>
      <Rules list="include" title="Include in scope" rules={scope} />
      <Rules list="exclude" title="Exclude from scope" rules={scope} />
    </main>
  )
}

function Rules({ list, title, rules }: { list: ScopeList; title: string; rules: Scope }) {
  const [address, setAddress] = useState('')
  const [subdomains, setSubdomains] = useState(false)
  const [failure, act] = useAction()

  const add = async () => {
    await changeScope(list, 'add', address, subdomains)
    setAddress('')
  }

  return (
    <section aria-label={title}>
      <h2>{title}</h2>
      {rules[list].length === 0 && <p className="quiet">{list === 'include' ? 'Nothing is in scope yet.' : 'Nothing is excluded.'}</p>}
      <ul>
        {rules[list].map((r) => (
          <li key={r.text}>
            <label>
              <input type="checkbox" checked={r.enabled} onChange={(e) => act(changeScope(list, e.target.checked ? 'enable' : 'disable', r.text))} />
              <code>{r.text}</code>
            </label>
            <button type="button" aria-label={`Remove ${r.text}`} onClick={() => act(changeScope(list, 'remove', r.text))}>
              Remove
            </button>
          </li>
        ))}
      </ul>
      <form
        onSubmit={(e: FormEvent) => {
          e.preventDefault()
          act(add())
        }}
      >
        <input type="text" aria-label={`Address to ${list}`} placeholder="https://example.com" spellCheck={false} value={address} onChange={(e) => setAddress(e.target.value)} />
        <label>
          <input type="checkbox" checked={subdomains} onChange={(e) => setSubdomains(e.target.checked)} />
          Subdomains too
        </label>
        <button type="submit" disabled={!address.trim()}>
          Add
        </button>
      </form>
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
    </section>
  )
}
