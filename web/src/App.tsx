import { useEffect, useMemo, useState } from 'react'
import { getIntercept, getRepeater, getStatus, newRepeaterTab, repeatOrganizerItem, type Intercept, type Repeater, type Status } from './api'
import { AgentRequests, AgentsPage, NO_AGENTS } from './AgentsPage'
import { DiscoverPage } from './DiscoverPage'
import { ExtensionsPage } from './ExtensionsPage'
import { getAgents } from './api'
import { CollaboratorPage } from './CollaboratorPage'
import { LocatorPage } from './LocatorPage'
import { SettingsPage } from './SettingsPage'
import { SequencerPage } from './SequencerPage'
import { ComparerPage } from './ComparerPage'
import { DashboardPage } from './DashboardPage'
import { DecoderPage } from './DecoderPage'
import { HistoryPage } from './HistoryPage'
import { Gear, Globe, Terminal } from './icons'
import { InterceptPage } from './InterceptPage'
import { IntruderPage } from './IntruderPage'
import { useAction, useLive, useLiveData } from './live'
import type { Connection } from './events'
import { MenuBar } from './MenuBar'
import { menus } from './menus'
import { OrganizerPage } from './OrganizerPage'
import { MatchReplacePage, ProxySettingsPage } from './ProxyRules'
import { WebSocketsPage } from './WebSocketsPage'
import { Page } from './Page'
import { RepeaterPage } from './RepeaterPage'
import { StatusBar } from './StatusBar'
import { useTheme } from './theme'
import { TargetPage } from './TargetPage'
import { TOOLS, usePlace, viewOf, viewsOf } from './tools'

const NOTHING_HELD: Intercept = { enabled: false, requests: true, responses: false, held: [] }
const NO_TABS: Repeater = { tabs: [], webSocketTabs: 0, groups: [] }
/** What has a page. Everything else says that it has none yet. */
const BUILT: readonly string[] = ['Settings', 'Agents', 'Extensions', 'Discover', 'Dashboard', 'Collaborator', 'Sequencer', 'Locator', 'Intruder', 'Decoder', 'Comparer', 'Repeater', 'Logger', 'Organizer', 'Intercept', 'HTTP history', 'WebSockets history', 'Match and replace', 'Proxy settings', 'Site map', 'Scope']

export function App() {
  const [place, go] = usePlace()
  const [theme, setTheme] = useTheme()
  const [tab, setTab] = useState<number | null>(null)
  const [failure, act] = useAction()
  const live = useLive()
  const status = useStatus(live.connection)
  // Asked for on every page, so a held request is never out of sight.
  const agents = useLiveData(live, 'agents', getAgents, NO_AGENTS)
  const { data: intercept, problem } = useLiveData(live, 'intercept', getIntercept, NOTHING_HELD)
  const { data: repeater } = useLiveData(live, 'repeater', getRepeater, NO_TABS)
  const bar = useMemo(() => menus(go, theme, setTheme), [go, theme, setTheme])

  const openTabs = async (numbers: number[]) => {
    let last = 0
    for (const number of numbers) last = await newRepeaterTab(number)
    return last
  }
  const showTab = async (opened: Promise<number>) => {
    setTab(await opened)
    go('Repeater')
  }
  const repeat = (...from: number[]) => act(showTab(from.length === 0 ? newRepeaterTab() : openTabs(from)))

  if (live.connection === 'signed-out') {
    return (
      <main className="message-page">
        <h1>Not signed in</h1>
        <p>Open the newest link Open Suite printed in the terminal. Each link works once, and only until Open Suite is started again.</p>
      </main>
    )
  }

  const waiting = intercept.held.length > 0 && <span className="badge">{intercept.held.length}</span>
  const view = viewOf(place)

  return (
    <div className="app">
      <header>
        <h1 className="unseen">Open Suite</h1>
        <MenuBar menus={bar} />
        <div className="tools">
          <nav aria-label="Tools">
            {TOOLS.map((tool) => (
              <button type="button" key={tool} aria-current={place.tool === tool ? 'page' : undefined} onClick={() => go(tool)}>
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
          <button type="button" className="icon" aria-label="Settings" title="Settings" onClick={() => go('Settings')}>
            <Gear />
          </button>
        </div>
      </header>
      {view && (
        <div className="views">
          <nav aria-label={place.tool}>
            {viewsOf(place.tool).map((v) => (
              <button type="button" key={v} aria-current={v === view ? 'page' : undefined} onClick={() => go(place.tool, v)}>
                {v}
                {v === 'Intercept' && (waiting || (intercept.enabled && ' (on)'))}
              </button>
            ))}
          </nav>
          <span className="grow" />
          {place.tool === 'Proxy' && status && <Listening port={status.proxyPort} />}
        </div>
      )}
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
      <AgentRequests asked={agents.data.asked} />
      <Page shown={place.tool === 'Dashboard'}>
        <DashboardPage live={live} onRepeat={repeat} go={go} />
      </Page>
      <Page shown={view === 'HTTP history'}>
        <HistoryPage live={live} status={status} onRepeat={repeat} go={go} />
      </Page>
      <Page shown={view === 'Intercept'}>
        <InterceptPage intercept={intercept} problem={problem} />
      </Page>
      <Page shown={view === 'WebSockets history'}>
        <WebSocketsPage live={live} />
      </Page>
      <Page shown={view === 'Match and replace'}>
        <MatchReplacePage live={live} />
      </Page>
      <Page shown={view === 'Proxy settings'}>
        <ProxySettingsPage live={live} />
      </Page>
      <Page shown={view === 'Site map' || view === 'Scope'}>
        <TargetPage live={live} scopeShown={view === 'Scope'} onRepeat={repeat} go={go} />
      </Page>
      <Page shown={place.tool === 'Intruder'}>
        <IntruderPage live={live} />
      </Page>
      <Page shown={place.tool === 'Agents'}>
        <AgentsPage agents={agents.data} problem={agents.problem} />
      </Page>
      <Page shown={place.tool === 'Extensions'}>
        <ExtensionsPage live={live} />
      </Page>
      <Page shown={place.tool === 'Discover'}>
        <DiscoverPage onOpen={go} />
      </Page>
      <Page shown={place.tool === 'Settings'}>
        <SettingsPage live={live} />
      </Page>
      <Page shown={place.tool === 'Collaborator'}>
        <CollaboratorPage live={live} />
      </Page>
      <Page shown={place.tool === 'Sequencer'}>
        <SequencerPage />
      </Page>
      <Page shown={place.tool === 'Locator'}>
        <LocatorPage onRepeat={repeat} />
      </Page>
      <Page shown={place.tool === 'Decoder'}>
        <DecoderPage />
      </Page>
      <Page shown={place.tool === 'Comparer'}>
        <ComparerPage />
      </Page>
      <Page shown={place.tool === 'Logger'}>
        <HistoryPage live={live} status={status} everything onRepeat={repeat} go={go} />
      </Page>
      <Page shown={place.tool === 'Organizer'}>
        <OrganizerPage live={live} onRepeat={(id) => act(showTab(repeatOrganizerItem(id)))} />
      </Page>
      <Page shown={place.tool === 'Repeater'}>
        <RepeaterPage repeater={repeater} selected={tab} onSelect={setTab} onNew={() => repeat()} />
      </Page>
      {!BUILT.includes(view ?? place.tool) && <NotYet name={view ?? place.tool} />}
      <StatusBar live={live} status={status} />
    </div>
  )
}

function Listening({ port }: { port: number }) {
  return (
    <>
      <span>
        {port > 0 ? (
          <>
            Listening on <code>127.0.0.1:{port}</code>
          </>
        ) : (
          'The proxy is not running'
        )}
      </span>
      <a href="/api/ca.cer" download>
        CA certificate
      </a>
    </>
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
