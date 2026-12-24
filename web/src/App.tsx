import { useEffect, useMemo, useState, type ReactNode } from 'react'
import { getIntercept, getRepeater, getStatus, newRepeaterTab, type Intercept, type Repeater, type Status } from './api'
import { HistoryPage } from './HistoryPage'
import { Gear, Globe, Terminal } from './icons'
import { InterceptPage } from './InterceptPage'
import { useAction, useLive, useLiveData } from './live'
import type { Connection } from './events'
import { MenuBar } from './MenuBar'
import { menus } from './menus'
import { RepeaterPage } from './RepeaterPage'
import { StatusBar } from './StatusBar'
import { useTheme } from './theme'
import { PROXY_VIEWS, TOOLS, usePlace, type Place } from './tools'

const NOTHING_HELD: Intercept = { enabled: false, requests: true, responses: false, held: [] }
const NO_TABS: Repeater = { tabs: [], webSocketTabs: 0 }
/** What has a page. Everything else says that it has none yet. */
const BUILT: readonly string[] = ['Proxy', 'Repeater', 'Intercept', 'HTTP history']

export function App() {
  const [place, go] = usePlace()
  const [theme, setTheme] = useTheme()
  const [tab, setTab] = useState<number | null>(null)
  const [failure, act] = useAction()
  const live = useLive()
  const status = useStatus(live.connection)
  // Asked for on every page, so a held request is never out of sight.
  const { data: intercept, problem } = useLiveData(live, 'intercept', getIntercept, NOTHING_HELD)
  const { data: repeater } = useLiveData(live, 'repeater', getRepeater, NO_TABS)
  const bar = useMemo(() => menus(go, theme, setTheme), [go, theme, setTheme])

  const repeat = async (from?: number) => {
    setTab(await newRepeaterTab(from))
    go({ tool: 'Repeater' })
  }

  if (live.connection === 'signed-out') {
    return (
      <main className="message-page">
        <h1>Not signed in</h1>
        <p>Open the newest link Open Suite printed in the terminal. Each link works once, and only until Open Suite is started again.</p>
      </main>
    )
  }

  const waiting = intercept.held.length > 0 && <span className="badge">{intercept.held.length}</span>
  const missing = place.tool === 'Proxy' ? place.proxyView : place.tool

  return (
    <div className="app">
      <header>
        <h1 className="unseen">Open Suite</h1>
        <MenuBar menus={bar} />
        <div className="tools">
          <nav aria-label="Tools">
            {TOOLS.map((tool) => (
              <button type="button" key={tool} aria-current={place.tool === tool ? 'page' : undefined} onClick={() => go({ tool })}>
                {tool}
                {tool === 'Proxy' && waiting}
              </button>
            ))}
          </nav>
          <button type="button" className="icon" disabled aria-label="Open the built-in browser" title="Open the built-in browser: not in the Web App yet">
            <Globe />
          </button>
          <button type="button" className="icon" disabled aria-label="Open a terminal" title="Open a terminal: not in the Web App yet">
            <Terminal />
          </button>
          <button type="button" className="icon" aria-label="Settings" title="Settings" onClick={() => go({ tool: 'Settings' })}>
            <Gear />
          </button>
        </div>
      </header>
      {place.tool === 'Proxy' && (
        <div className="views">
          <nav aria-label="Proxy">
            {PROXY_VIEWS.map((view) => (
              <button type="button" key={view} aria-current={place.proxyView === view ? 'page' : undefined} onClick={() => go({ proxyView: view })}>
                {view}
                {view === 'Intercept' && (waiting || (intercept.enabled && ' (on)'))}
              </button>
            ))}
          </nav>
          <span className="grow" />
          {status && (
            <span>
              {status.proxyPort > 0 ? (
                <>
                  Listening on <code>127.0.0.1:{status.proxyPort}</code>
                </>
              ) : (
                'The proxy is not running'
              )}
            </span>
          )}
          <a href="/api/ca.cer" download>
            CA certificate
          </a>
        </div>
      )}
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
      <Page shown={shows(place, 'Proxy', 'HTTP history')}>
        <HistoryPage live={live} status={status} onRepeat={(number) => act(repeat(number))} />
      </Page>
      <Page shown={shows(place, 'Proxy', 'Intercept')}>
        <InterceptPage intercept={intercept} problem={problem} />
      </Page>
      <Page shown={shows(place, 'Repeater')}>
        <RepeaterPage repeater={repeater} selected={tab} onSelect={setTab} onNew={() => act(repeat())} />
      </Page>
      {!BUILT.includes(missing) && <NotYet name={missing} />}
      <StatusBar live={live} status={status} />
    </div>
  )
}

function shows(place: Place, tool: Place['tool'], proxyView?: Place['proxyView']): boolean {
  return place.tool === tool && (proxyView === undefined || place.proxyView === proxyView)
}

/** Hidden and not removed, so a filter, a place in the list and a half-edited message are there on return. */
function Page({ shown, children }: { shown: boolean; children: ReactNode }) {
  return (
    <div className="page" hidden={!shown}>
      {children}
    </div>
  )
}

function NotYet({ name }: { name: string }) {
  return (
    <main className="message-page not-yet">
      <h1>{name}</h1>
      <p>This is not in the Web App yet.</p>
      <p className="quiet">The desktop application has it. Stop the Web App first: a project is open in one of them at a time.</p>
    </main>
  )
}

/** Asked for again on each reconnection, since Open Suite may have come back with another project. */
function useStatus(connection: Connection): Status | null {
  const [status, setStatus] = useState<Status | null>(null)
  useEffect(() => {
    if (connection !== 'live') return
    const abort = new AbortController()
    getStatus(abort.signal).then(setStatus, () => {})
    return () => abort.abort()
  }, [connection])
  return status
}
