import { useCallback, useEffect, useMemo, useRef, useState, type KeyboardEvent, type ReactNode } from 'react'
import {
  ApiError,
  changeRepeaterTab,
  collapseGroup,
  getRepeaterMessage,
  saveRepeaterRequest,
  type Repeater,
  type RepeaterTab,
  type Side,
  type TabGroup,
} from './api'
import { hexOf } from './bytes'
import { CodeView, Search } from './CodeView'
import { CommitInput } from './CommitInput'
import { sendToComparer } from './comparer'
import { ContextMenu, type Point } from './ContextMenu'
import { Copy } from './Copy'
import { retype, toBytes, toEditable, type Editable } from './edit'
import { ChevronLeft, ChevronRight, Columns, Cross, Gear, Lines, Pencil, Plus, Rows, Single, Wrap } from './icons'
import { Inspector } from './Inspector'
import { sendToIntruder } from './intruder'
import { useKept } from './kept'
import { useAction } from './live'
import type { Item } from './MenuBar'
import { useMessage } from './MessageView'
import { colour, pageOf, plain, pretty, type Line } from './syntax'

const SAVE_AFTER_MILLIS = 400
const MOST_HEX_BYTES = 64 * 1024
const ENDING = /\r\n|\r|\n/g
const LAYOUTS = ['columns', 'rows', 'single'] as const
const YES_NO = ['yes', 'no'] as const
type Layout = (typeof LAYOUTS)[number]
type View = 'Pretty' | 'Raw' | 'Hex' | 'Render'

interface Props {
  repeater: Repeater
  selected: number | null
  onSelect: (id: number) => void
  onNew: () => void
}

export function RepeaterPage({ repeater, selected, onSelect, onNew }: Props) {
  const { tabs, webSocketTabs, groups } = repeater
  const [failure, act] = useAction()
  const [modes, setModes] = useState<Record<number, string>>({})
  const current = tabs.find((t) => t.id === selected) ?? tabs.at(-1)

  return (
    <>
      <div className="tabs repeater-tabs" role="group" aria-label="Repeater tabs">
        {strip(tabs, groups).map(({ group, tabs: some }) => {
          const buttons = some.map((t) => (
            <span className={t.id === current?.id ? 'tab current' : 'tab'} key={t.id}>
              <button type="button" aria-pressed={t.id === current?.id} title={address(t)} onClick={() => onSelect(t.id)}>
                {t.title}
              </button>
              {t.id === current?.id && (
                <button type="button" className="icon" aria-label="Close tab" title="Close tab" onClick={() => act(changeRepeaterTab(t.id, 'close'))}>
                  <Cross />
                </button>
              )}
            </span>
          ))
          if (!group) return buttons
          const { name, color, collapsed } = group
          return (
            <span className="group" key={name} role="group" aria-label={`Group ${name}`} style={{ borderColor: color }}>
              <button type="button" className="fold" aria-expanded={!collapsed} onClick={() => act(collapseGroup(name, !collapsed))}>
                {collapsed ? '▸' : '▾'} {name} {collapsed && <small className="quiet">{some.length}</small>}
              </button>
              {!collapsed && buttons}
            </span>
          )
        })}
        <button type="button" className="icon" aria-label="New tab" title="New tab" onClick={onNew}>
          <Plus />
        </button>
        {webSocketTabs > 0 && (
          <span className="quiet">
            {webSocketTabs} WebSocket {webSocketTabs === 1 ? 'tab opens' : 'tabs open'} in the desktop application
          </span>
        )}
      </div>
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
      {current ? (
        <TabPane
          key={current.id}
          tab={current}
          groups={groups}
          mode={modes[current.id] ?? '1'}
          onMode={(mode) => setModes((now) => ({ ...now, [current.id]: mode }))}
        />
      ) : (
        <main>
          <p className="empty">No tabs. Choose a request in the history and send it here, or start with a new tab.</p>
        </main>
      )}
    </>
  )
}

/** The tabs in order, with those of a group together where the first of them is. */
function strip(tabs: RepeaterTab[], groups: TabGroup[]): { group?: TabGroup; tabs: RepeaterTab[] }[] {
  return tabs.flatMap((t, i) => {
    const group = groups.find((g) => g.name === t.group)
    if (!group) return [{ tabs: [t] }]
    if (tabs.findIndex((o) => o.group === t.group) !== i) return []
    return [{ group, tabs: tabs.filter((o) => o.group === t.group) }]
  })
}

function address({ secure, host, port }: RepeaterTab): string {
  const usual = port === (secure ? 443 : 80)
  return `${secure ? 'https' : 'http'}://${host}${usual ? '' : `:${port}`}`
}

function parseAddress(text: string): Record<string, string> {
  const url = URL.parse(text.includes('://') ? text : `https://${text}`)
  // A space in the host is not refused by every browser: it comes back as %20.
  if (!url || !/^https?:$/.test(url.protocol) || !url.hostname || url.hostname.includes('%')) {
    throw new Error('Write the target as https://example.com or http://example.com:8080.')
  }
  const secure = url.protocol === 'https:'
  return { host: url.hostname, port: url.port || (secure ? '443' : '80'), secure: secure ? '1' : '0' }
}

interface PaneProps {
  tab: RepeaterTab
  groups: TabGroup[]
  mode: string
  onMode: (mode: string) => void
}

function TabPane({ tab, groups, mode, onMode }: PaneProps) {
  const [failure, act] = useAction()
  const request = useRequest(tab)
  const { id, answers } = tab
  // Another response is another function, even when it looks the same in the list.
  const load = useCallback(
    (full: boolean, signal: AbortSignal) => getRepeaterMessage(id, 'response', full, signal),
    [id, answers],
  )
  const response = useMessage(load)
  const answer = useMemo(() => response.text.replace(ENDING, '\n'), [response.text])
  const [layout, setLayout] = useKept<Layout>('repeater-layout', LAYOUTS, 'columns')
  const [inspecting, setInspecting] = useKept('repeater-inspector', YES_NO, window.innerWidth >= 1100 ? 'yes' : 'no')
  const [alone, setAlone] = useState<Side>('request')

  const send = async () => {
    await request.save()
    await changeRepeaterTab(id, 'send', { mode })
  }
  const step = async (way: 'back' | 'forward') => {
    await request.save()
    await changeRepeaterTab(id, way)
  }
  /** All of the message as the server has it, with what was typed last. */
  const whole = async (side: Side) => {
    await request.save()
    return (await getRepeaterMessage(id, side, true)).bytes
  }
  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key !== 'Enter' || !(e.ctrlKey || e.metaKey) || tab.sending) return
    e.preventDefault()
    act(send())
  }
  const compare = (side: Side): Item => ({ label: 'Send to Comparer', run: () => act(whole(side).then((bytes) => sendToComparer(`${tab.title} ${side}`, bytes))) })
  const layouts = <Layouts layout={layout} onLayout={setLayout} />
  const editable = request.ready && !request.cut

  return (
    <>
      <div className="bar">
        <button type="button" className="primary" title="Ctrl+Enter or Cmd+Enter" disabled={tab.sending || !request.ready} onClick={() => act(send())}>
          Send
        </button>
        <TabSettings>
          <label>
            Tab name
            <CommitInput className="name" label="Tab name" value={tab.title} onCommit={(title) => act(changeRepeaterTab(id, 'title', { title }))} />
          </label>
          <label>
            Group
            <CommitInput className="name" label="Group" placeholder="No group" list="repeater-groups" value={tab.group} onCommit={(name) => act(changeRepeaterTab(id, 'group', { name }))} />
          </label>
          <datalist id="repeater-groups">
            {groups.map((g) => (
              <option key={g.name}>{g.name}</option>
            ))}
          </datalist>
        </TabSettings>
        <button type="button" disabled={!tab.sending} onClick={() => act(changeRepeaterTab(id, 'cancel'))}>
          Cancel
        </button>
        <button type="button" className="step" aria-label="Previous send" title="Previous send" disabled={tab.sending || !(tab.send > 1 || (tab.send > 0 && tab.edited))} onClick={() => act(step('back'))}>
          <ChevronLeft />
        </button>
        <button type="button" className="step" aria-label="Next send" title="Next send" disabled={tab.sending || tab.send >= tab.sends} onClick={() => act(step('forward'))}>
          <ChevronRight />
        </button>
        {tab.sends > 0 && (
          <span className="quiet" aria-label="Send shown">
            {tab.send}/{tab.sends}
            {tab.edited && ', edited'}
          </span>
        )}
        <span className="grow" />
        <label className="where">
          Target:
          <CommitInput
            className="target"
            label="Target"
            value={address(tab)}
            onCommit={(text) => act((async () => changeRepeaterTab(id, 'target', parseAddress(text)))())}
          />
          <Pencil />
        </label>
        <select aria-label="HTTP version" value={mode} onChange={(e) => onMode(e.target.value)}>
          <option value="1">HTTP/1</option>
          <option value="2">HTTP/2</option>
        </select>
      </div>
      {(failure || request.problem) && (
        <p className="note" role="alert">
          {failure || request.problem}
        </p>
      )}
      <main className={`repeater ${layout}`}>
        <div className="exchange">
          {layout === 'single' && (
            <div className="title sides" role="group" aria-label="Message shown">
              {(['request', 'response'] as const).map((side) => (
                <button type="button" key={side} aria-pressed={alone === side} onClick={() => setAlone(side)}>
                  {side === 'request' ? 'Request' : 'Response'}
                </button>
              ))}
              <span className="grow" />
              {layouts}
            </div>
          )}
          {(layout !== 'single' || alone === 'request') && (
            <RequestPane
              request={request}
              onKeyDown={onKeyDown}
              actions={[{ label: 'Send to Intruder', run: () => act(whole('request').then((bytes) => sendToIntruder(address(tab), bytes))) }, compare('request')]}
            />
          )}
          {(layout !== 'single' || alone === 'response') && (
            <ResponsePane response={response} text={answer} actions={[compare('response')]}>
              {layout !== 'single' && layouts}
            </ResponsePane>
          )}
        </div>
        {inspecting === 'yes' && <Inspector request={request.text} response={answer} onChange={editable ? request.type : undefined} onClose={() => setInspecting('no')} />}
        <div className="rail">
          <button type="button" aria-pressed={inspecting === 'yes'} onClick={() => setInspecting(inspecting === 'yes' ? 'no' : 'yes')}>
            Inspector
          </button>
        </div>
      </main>
      <div className="result" aria-label="Result" role="status">
        <span>{tab.status}</span>
        <span className="grow" />
        {!tab.sending && tab.millis >= 0 && (
          <span>
            {tab.length.toLocaleString()} bytes | {tab.millis.toLocaleString()} millis
          </span>
        )}
      </div>
    </>
  )
}

interface RequestPaneProps {
  request: ReturnType<typeof useRequest>
  actions: Item[]
  onKeyDown: (e: KeyboardEvent) => void
}

function RequestPane({ request, actions, onKeyDown }: RequestPaneProps) {
  const [view, setView] = useState<View>('Pretty')
  const [wrap, setWrap] = useKept('repeater-request-wrap', YES_NO, 'yes')
  const [ends, setEnds] = useState(false)
  const within = useRef<HTMLPreElement>(null)
  const { text, message } = request
  const lines = useMemo(() => {
    if (view === 'Hex') return message ? hexLines(() => toBytes(message, message.text)) : []
    return view === 'Pretty' ? colour(text) : plain(text)
  }, [view, text, message])

  return (
    <section className="editor" aria-label="Request">
      <PaneTitle title="Request" />
      <Views side="request" views={['Pretty', 'Raw', 'Hex']} view={view} onView={setView}>
        <Look wrap={wrap === 'yes'} onWrap={(on) => setWrap(on ? 'yes' : 'no')} ends={ends} onEnds={view === 'Hex' ? undefined : setEnds} />
        <Actions heading="Request" items={actions} />
      </Views>
      {request.cut && <p className="note">Too large to edit here. This is its beginning; all of it is sent.</p>}
      {request.bytewise && <p className="note">Not UTF-8 text: each character shown stands for one byte.</p>}
      <CodeView lines={lines} wrap={wrap === 'yes'} within={within} endings={ends && view !== 'Hex' ? endingsOf(message?.original ?? '') : undefined}>
        {view !== 'Hex' && (
          <textarea
            aria-label="Request to send"
            spellCheck={false}
            autoCapitalize="off"
            autoCorrect="off"
            readOnly={!request.ready || request.cut}
            value={text}
            onChange={(e) => request.type(e.target.value)}
            onKeyDown={onKeyDown}
          />
        )}
      </CodeView>
      <Search side="request" within={within} lines={lines} />
    </section>
  )
}

interface ResponsePaneProps {
  response: ReturnType<typeof useMessage>
  /** The response with every line ending as a bare newline. */
  text: string
  actions: Item[]
  children: ReactNode
}

function ResponsePane({ response, text, actions, children }: ResponsePaneProps) {
  const [view, setView] = useState<View>('Pretty')
  const [wrap, setWrap] = useKept('repeater-response-wrap', YES_NO, 'yes')
  const [ends, setEnds] = useState(false)
  const within = useRef<HTMLPreElement>(null)
  const { message, problem, cut } = response
  const lines = useMemo(() => {
    if (!message || message.bytes.length === 0 || view === 'Render') return []
    if (view === 'Hex') return hexLines(() => message.bytes)
    return view === 'Pretty' ? pretty(text) : plain(text)
  }, [view, text, message])

  return (
    <section className="message" aria-label="Response">
      <PaneTitle title="Response">
        {text && <Copy text={response.toCopy} />}
        {children}
      </PaneTitle>
      <Views side="response" views={['Pretty', 'Raw', 'Hex', 'Render']} view={view} onView={setView}>
        {/* Laid out, a line is no longer one of the message's own. */}
        <Look wrap={wrap === 'yes'} onWrap={(on) => setWrap(on ? 'yes' : 'no')} ends={ends} onEnds={view === 'Raw' ? setEnds : undefined} />
        <Actions heading="Response" items={text ? actions : []} />
      </Views>
      {problem && <p className="note">{problem}</p>}
      {message?.bytes.length === 0 && <p className="note">Not sent yet.</p>}
      {!text && <div className="code" />}
      {text && view === 'Render' && <Rendered page={pageOf(text)} />}
      {text && view !== 'Render' && <CodeView lines={lines} wrap={wrap === 'yes'} within={within} endings={ends && view === 'Raw' ? endingsOf(response.text) : undefined} />}
      {cut && (
        <button type="button" onClick={response.showAll}>
          Show all {message?.fullLength.toLocaleString()} bytes
        </button>
      )}
      <Search side="response" within={within} lines={lines} />
    </section>
  )
}

// On top of the sandbox, which runs nothing: without this the page could still ask Open Suite itself for files.
const NOTHING_LOADED = `<meta http-equiv="Content-Security-Policy" content="default-src 'none'">`

function Rendered({ page }: { page: string | null }) {
  if (page === null) return <p className="empty">Only HTML can be rendered.</p>
  return (
    <>
      <p className="quiet none">Without its scripts, styles and images: nothing is run or fetched.</p>
      <iframe title="Rendered response" sandbox="" srcDoc={NOTHING_LOADED + page} />
    </>
  )
}

function hexLines(bytes: () => Uint8Array): Line[] {
  let all: Uint8Array
  try {
    all = bytes()
  } catch (e) {
    return [[{ text: (e as Error).message }]]
  }
  const lines = plain(hexOf(all.subarray(0, MOST_HEX_BYTES)))
  if (all.length > MOST_HEX_BYTES) lines.push([{ text: `The first ${MOST_HEX_BYTES.toLocaleString()} bytes.` }])
  return lines
}

const endingsOf = (original: string): string[] => (original.match(ENDING) ?? []).map((e) => e.replace('\r', '\\r').replace('\n', '\\n'))

function PaneTitle({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="title">
      <h2>{title}</h2>
      <span className="grow" />
      {children}
    </div>
  )
}

interface ViewsProps {
  side: Side
  views: View[]
  view: View
  onView: (view: View) => void
  children: ReactNode
}

function Views({ side, views, view, onView, children }: ViewsProps) {
  return (
    <div className="looks">
      <div role="group" aria-label={`How the ${side} is shown`}>
        {views.map((v) => (
          <button type="button" key={v} aria-pressed={v === view} onClick={() => onView(v)}>
            {v}
          </button>
        ))}
      </div>
      <span className="grow" />
      {children}
    </div>
  )
}

interface LookProps {
  wrap: boolean
  onWrap: (on: boolean) => void
  ends: boolean
  /** Left out where line endings cannot be shown. */
  onEnds?: (on: boolean) => void
}

function Look({ wrap, onWrap, ends, onEnds }: LookProps) {
  return (
    <>
      <button type="button" className="icon" aria-label="Wrap long lines" title="Wrap long lines" aria-pressed={wrap} onClick={() => onWrap(!wrap)}>
        <Wrap />
      </button>
      <button type="button" className="icon ends" aria-label="Show line endings" title="Show line endings" aria-pressed={ends && onEnds !== undefined} disabled={!onEnds} onClick={() => onEnds?.(!ends)}>
        \n
      </button>
    </>
  )
}

function Actions({ heading, items }: { heading: string; items: Item[] }) {
  const [at, setAt] = useState<Point | null>(null)
  return (
    <>
      <button
        type="button"
        className="icon"
        aria-label={`${heading} actions`}
        title={`${heading} actions`}
        aria-haspopup="menu"
        disabled={items.length === 0}
        onClick={(e) => {
          const box = e.currentTarget.getBoundingClientRect()
          setAt({ x: box.left, y: box.bottom })
        }}
      >
        <Lines />
      </button>
      {at && <ContextMenu heading={heading} groups={[items]} at={at} onClose={() => setAt(null)} />}
    </>
  )
}

const LAYOUT_LOOKS = { columns: ['Side by side', Columns], rows: ['One above the other', Rows], single: ['One at a time', Single] } as const

function Layouts({ layout, onLayout }: { layout: Layout; onLayout: (layout: Layout) => void }) {
  return (
    <div className="layouts" role="group" aria-label="Layout">
      {LAYOUTS.map((l) => {
        const [label, Icon] = LAYOUT_LOOKS[l]
        return (
          <button type="button" key={l} className="icon" aria-label={label} title={label} aria-pressed={l === layout} onClick={() => onLayout(l)}>
            <Icon />
          </button>
        )
      })}
    </div>
  )
}

/** What belongs to the tab and not to the request, out of the way until it is wanted. */
function TabSettings({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false)
  const box = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!open) return
    const outside = (e: PointerEvent) => {
      if (!box.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('pointerdown', outside)
    return () => document.removeEventListener('pointerdown', outside)
  }, [open])
  return (
    <div className="tab-settings" ref={box} onKeyDown={(e) => e.key === 'Escape' && setOpen(false)}>
      <button type="button" className="icon" aria-label="Tab settings" title="Tab settings" aria-expanded={open} onClick={() => setOpen(!open)}>
        <Gear />
      </button>
      {open && <div className="menu">{children}</div>}
    </div>
  )
}

interface Draft {
  message: Editable
  /** The one on the server that the text was last the same as. */
  revision: number
  cut: boolean
}

/** A tab's request while it is edited. It is saved shortly after the typing stops, and taken again when another window changed it. */
function useRequest({ id, revision }: RepeaterTab) {
  const [draft, setDraft] = useState<Draft | null>(null)
  const [problem, setProblem] = useState('')
  const [busy, setBusy] = useState(false) // typed and not saved yet
  const latest = useRef<Draft | null>(null)
  const unsaved = useRef(false)
  const saving = useRef<Promise<void>>(Promise.resolve())
  const timer = useRef(0)

  const show = useCallback((next: Draft | null) => {
    latest.current = next
    setDraft(next)
  }, [])

  const known = draft?.revision ?? 0
  useEffect(() => {
    if (busy || revision <= known) return
    const abort = new AbortController()
    getRepeaterMessage(id, 'request', false, abort.signal).then(
      (m) => {
        if (abort.signal.aborted || unsaved.current) return
        show({ message: toEditable(m.bytes), revision: m.revision, cut: m.bytes.length < m.fullLength })
      },
      (e: Error) => {
        if (!abort.signal.aborted) setProblem(e.message)
      },
    )
    return () => abort.abort()
  }, [id, revision, known, busy, show])

  /** Save what was typed. Saves go one after another, each on the revision the last one gave. */
  const save = useCallback((): Promise<void> => {
    window.clearTimeout(timer.current)
    const next = saving.current
      .catch(() => {})
      .then(async () => {
        const now = latest.current
        if (!unsaved.current || !now) return
        const bytes = toBytes(now.message, now.message.text)
        unsaved.current = false
        try {
          const saved = await saveRepeaterRequest(id, now.revision, bytes)
          if (latest.current) show({ ...latest.current, revision: saved })
          setProblem('')
        } catch (e) {
          if (e instanceof ApiError && e.status === 409) {
            show(null) // so the other window's version is fetched
            unsaved.current = false
            throw new Error('This tab was changed in another window. Its version is shown now.')
          }
          unsaved.current = true // kept, for the next try
          throw e
        } finally {
          setBusy(unsaved.current)
        }
      })
    saving.current = next
    return next
  }, [id, show])

  const saveQuietly = useCallback(() => void save().catch((e: Error) => setProblem(e.message)), [save])

  // Another tab is chosen while the last words are still unsaved.
  useEffect(() => saveQuietly, [saveQuietly])

  const type = (text: string) => {
    if (!draft) return
    unsaved.current = true
    setBusy(true)
    show({ ...draft, message: retype(draft.message, text) })
    window.clearTimeout(timer.current)
    timer.current = window.setTimeout(saveQuietly, SAVE_AFTER_MILLIS)
  }

  return {
    text: draft?.message.text ?? '',
    message: draft?.message ?? null,
    ready: draft !== null,
    cut: draft?.cut ?? false,
    bytewise: draft !== null && !draft.message.utf8,
    problem,
    type,
    save,
  }
}
