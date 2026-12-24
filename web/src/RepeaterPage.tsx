import { useCallback, useEffect, useRef, useState, type KeyboardEvent } from 'react'
import {
  ApiError,
  changeRepeaterTab,
  collapseGroup,
  getRepeaterMessage,
  saveRepeaterRequest,
  type Repeater,
  type RepeaterTab,
  type TabGroup,
} from './api'
import { retype, toBytes, toEditable, type Editable } from './edit'
import { useAction } from './live'
import { MessageView } from './MessageView'

const SAVE_AFTER_MILLIS = 400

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
      <div className="tabs" role="group" aria-label="Repeater tabs">
        {strip(tabs, groups).map(({ group, tabs: some }) => {
          const buttons = some.map((t) => (
            <button type="button" key={t.id} aria-pressed={t.id === current?.id} title={address(t)} onClick={() => onSelect(t.id)}>
              {t.title}
            </button>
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
        <button type="button" onClick={onNew}>
          New tab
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
  const response = useCallback(
    (full: boolean, signal: AbortSignal) => getRepeaterMessage(id, 'response', full, signal),
    [id, answers],
  )

  const send = async () => {
    await request.save()
    await changeRepeaterTab(id, 'send', { mode })
  }
  const step = async (way: 'back' | 'forward') => {
    await request.save()
    await changeRepeaterTab(id, way)
  }
  const onKeyDown = (e: KeyboardEvent) => {
    if (e.key !== 'Enter' || !(e.ctrlKey || e.metaKey) || tab.sending) return
    e.preventDefault()
    act(send())
  }

  return (
    <>
      <div className="bar">
        {tab.sending ? (
          <button type="button" onClick={() => act(changeRepeaterTab(id, 'cancel'))}>
            Cancel
          </button>
        ) : (
          <button type="button" className="primary" title="Ctrl+Enter or Cmd+Enter" disabled={!request.ready} onClick={() => act(send())}>
            Send
          </button>
        )}
        <button type="button" aria-label="Previous send" title="Previous send" disabled={tab.sending || !(tab.send > 1 || (tab.send > 0 && tab.edited))} onClick={() => act(step('back'))}>
          ‹
        </button>
        <button type="button" aria-label="Next send" title="Next send" disabled={tab.sending || tab.send >= tab.sends} onClick={() => act(step('forward'))}>
          ›
        </button>
        {tab.sends > 0 && (
          <span className="quiet" aria-label="Send shown">
            {tab.send} of {tab.sends}
            {tab.edited && ', edited'}
          </span>
        )}
        <CommitInput
          className="target"
          label="Target"
          value={address(tab)}
          onCommit={(text) => act((async () => changeRepeaterTab(id, 'target', parseAddress(text)))())}
        />
        <select aria-label="HTTP version" value={mode} onChange={(e) => onMode(e.target.value)}>
          <option value="1">HTTP/1</option>
          <option value="2">HTTP/2</option>
        </select>
        <span className="quiet" aria-label="Result" role="status">
          {tab.status}
          {!tab.sending && tab.millis >= 0 && ` | ${tab.length.toLocaleString()} bytes | ${tab.millis.toLocaleString()} ms`}
        </span>
        <span className="grow" />
        <CommitInput className="name" label="Group" placeholder="No group" list="repeater-groups" value={tab.group} onCommit={(name) => act(changeRepeaterTab(id, 'group', { name }))} />
        <datalist id="repeater-groups">
          {groups.map((g) => (
            <option key={g.name}>{g.name}</option>
          ))}
        </datalist>
        <CommitInput className="name" label="Tab name" value={tab.title} onCommit={(title) => act(changeRepeaterTab(id, 'title', { title }))} />
        <button type="button" onClick={() => act(changeRepeaterTab(id, 'close'))}>
          Close tab
        </button>
      </div>
      {(failure || request.problem) && (
        <p className="note" role="alert">
          {failure || request.problem}
        </p>
      )}
      <main className="exchange">
        <section className="editor" aria-label="Request">
          <div className="title">
            <h2>Request</h2>
          </div>
          {request.cut && <p className="note">Too large to edit here. This is its beginning; all of it is sent.</p>}
          {request.bytewise && <p className="note">Not UTF-8 text: each character shown stands for one byte.</p>}
          <textarea
            aria-label="Request to send"
            spellCheck={false}
            autoCapitalize="off"
            autoCorrect="off"
            readOnly={!request.ready || request.cut}
            value={request.text}
            onChange={(e) => request.type(e.target.value)}
            onKeyDown={onKeyDown}
          />
        </section>
        <MessageView title="Response" load={response} empty="Not sent yet." />
      </main>
    </>
  )
}

interface CommitInputProps {
  label: string
  value: string
  className: string
  placeholder?: string
  /** The id of what to suggest. */
  list?: string
  onCommit: (text: string) => void
}

/** A text box that says what was typed when it is left or Enter is pressed. */
function CommitInput({ label, value, className, placeholder, list, onCommit }: CommitInputProps) {
  const [draft, setDraft] = useState<string | null>(null)
  const commit = () => {
    if (draft !== null && draft.trim() !== value) onCommit(draft.trim())
    setDraft(null)
  }
  return (
    <input
      type="text"
      className={className}
      aria-label={label}
      placeholder={placeholder}
      list={list}
      spellCheck={false}
      value={draft ?? value}
      onChange={(e) => setDraft(e.target.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === 'Enter') commit()
        if (e.key === 'Escape') setDraft(null)
      }}
    />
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
    ready: draft !== null,
    cut: draft?.cut ?? false,
    bytewise: draft !== null && !draft.message.utf8,
    problem,
    type,
    save,
  }
}
