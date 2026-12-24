import { useState, type FormEvent, type ReactNode } from 'react'
import {
  addListener,
  changeListener,
  getProxyRules,
  setProxyRules,
  type InterceptRule,
  type Listener,
  type MatchRule,
  type ProxyRules,
  type RuleItem,
  type RuleType,
} from './api'
import { useAction, useLiveData, type Live } from './live'

const NONE: ProxyRules = { listeners: [], request: [], response: [], match: [], websocket: [], requestItems: [], responseItems: [], matchTypes: [], websocketTypes: [] }
const LASTING = 'As in the desktop application, these last until Open Suite closes.'

export function ProxySettingsPage({ live }: { live: Live }) {
  const { data, problem } = useLiveData(live, 'proxy', getProxyRules, NONE)
  return (
    <main className="settings">
      {problem && (
        <p className="note" role="alert">
          {problem}
        </p>
      )}
      <p className="quiet">{LASTING}</p>
      <Listeners listeners={data.listeners} />
      <Rules
        title="Request interception rules"
        rules={data.request}
        save={(rules) => setProxyRules('request', rules)}
        columns={INTERCEPT_COLUMNS}
        empty={{ enabled: true, op: 'or', item: 'URL', relationship: 'matches', condition: '' }}
        fields={(rule, change) => <InterceptFields rule={rule} items={data.requestItems} onChange={change} />}
      />
      <Rules
        title="Response interception rules"
        rules={data.response}
        save={(rules) => setProxyRules('response', rules)}
        columns={INTERCEPT_COLUMNS}
        empty={{ enabled: true, op: 'or', item: 'URL', relationship: 'matches', condition: '' }}
        fields={(rule, change) => <InterceptFields rule={rule} items={data.responseItems} onChange={change} />}
      />
    </main>
  )
}

export function MatchReplacePage({ live }: { live: Live }) {
  const { data, problem } = useLiveData(live, 'proxy', getProxyRules, NONE)
  return (
    <main className="settings">
      {problem && (
        <p className="note" role="alert">
          {problem}
        </p>
      )}
      <p className="quiet">Rules change messages as they pass through the proxy, in this order. {LASTING}</p>
      <Rules
        title="HTTP match and replace rules"
        rules={data.match}
        save={(rules) => setProxyRules('match', rules)}
        columns={matchColumns(data.matchTypes)}
        empty={{ enabled: true, type: 'request header', match: '', replace: '', comment: '', literal: false }}
        fields={(rule, change) => <MatchFields rule={rule} types={data.matchTypes} onChange={change} />}
      />
      <Rules
        title="WebSocket match and replace rules"
        rules={data.websocket}
        save={(rules) => setProxyRules('websocket', rules)}
        columns={matchColumns(data.websocketTypes)}
        empty={{ enabled: true, type: 'both directions', match: '', replace: '', comment: '', literal: false }}
        fields={(rule, change) => <MatchFields rule={rule} types={data.websocketTypes} onChange={change} />}
      />
    </main>
  )
}

function Listeners({ listeners }: { listeners: Listener[] }) {
  const [port, setPort] = useState('')
  const [all, setAll] = useState(false)
  const [failure, act] = useAction()
  const add = (e: FormEvent) => {
    e.preventDefault()
    act(addListener(port, all).then(() => setPort('')))
  }
  return (
    <section aria-label="Proxy listeners">
      <h2>Proxy listeners</h2>
      <ul className="listeners">
        {listeners.map((l) => (
          <li key={l.port}>
            <label>
              <input type="checkbox" checked={l.running} onChange={(e) => act(changeListener(l.port, e.target.checked ? 'start' : 'stop'))} /> <code>{l.address}</code>
            </label>
            <span className="quiet">{l.running ? 'Running' : 'Stopped'}</span>
            <button type="button" aria-label={`Remove ${l.address}`} onClick={() => act(changeListener(l.port, 'remove'))}>
              Remove
            </button>
          </li>
        ))}
      </ul>
      <form className="fields" onSubmit={add}>
        <label>
          Port <input type="text" inputMode="numeric" size={6} value={port} onChange={(e) => setPort(e.target.value)} />
        </label>
        <label>
          <input type="checkbox" checked={all} onChange={(e) => setAll(e.target.checked)} /> Let other computers on the network use it
        </label>
        <button type="submit">Add listener</button>
      </form>
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
    </section>
  )
}

interface Column<T> {
  label: string
  show: (rule: T, index: number) => string
}

interface RulesProps<T> {
  title: string
  rules: T[]
  empty: T
  columns: Column<T>[]
  fields: (rule: T, change: (to: Partial<T>) => void) => ReactNode
  save: (rules: T[]) => Promise<void>
}

/** A list of rules, which are used in their order. The one being written is not used until it is saved. */
function Rules<T extends { enabled: boolean }>({ title, rules, empty, columns, fields, save }: RulesProps<T>) {
  const [open, setOpen] = useState<{ at: number; rule: T } | null>(null)
  const [failure, act] = useAction()
  const replaced = (at: number, rule: T) => (at < rules.length ? rules.map((r, i) => (i === at ? rule : r)) : [...rules, rule])
  const moved = (at: number, to: number) => {
    const next = rules.toSpliced(at, 1)
    return next.toSpliced(to, 0, rules[at]!)
  }
  // The open rule is known by its place, so it is closed when places change.
  const arrange = (next: T[]) => {
    setOpen(null)
    act(save(next))
  }

  return (
    <section aria-label={title}>
      <h2>{title}</h2>
      <table className="history rules">
        <thead>
          <tr>
            <th className="tick">On</th>
            {columns.map((c) => (
              <th key={c.label}>{c.label}</th>
            ))}
            <th className="does" />
          </tr>
        </thead>
        <tbody>
          {rules.map((rule, i) => (
            <tr key={i}>
              <td className="tick">
                <input type="checkbox" aria-label={`Use rule ${i + 1}`} checked={rule.enabled} onChange={(e) => act(save(replaced(i, { ...rule, enabled: e.target.checked })))} />
              </td>
              {columns.map((c) => (
                <td key={c.label} title={c.show(rule, i)}>
                  {c.show(rule, i)}
                </td>
              ))}
              <td className="does">
                <button type="button" aria-label={`Move rule ${i + 1} up`} disabled={i === 0} onClick={() => arrange(moved(i, i - 1))}>
                  ↑
                </button>
                <button type="button" aria-label={`Move rule ${i + 1} down`} disabled={i === rules.length - 1} onClick={() => arrange(moved(i, i + 1))}>
                  ↓
                </button>
                <button type="button" aria-label={`Edit rule ${i + 1}`} onClick={() => setOpen({ at: i, rule })}>
                  Edit
                </button>
                <button type="button" aria-label={`Remove rule ${i + 1}`} onClick={() => arrange(rules.toSpliced(i, 1))}>
                  Remove
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {open ? (
        <form
          className="fields"
          aria-label={open.at < rules.length ? `Rule ${open.at + 1}` : 'New rule'}
          onSubmit={(e) => {
            e.preventDefault()
            act(save(replaced(open.at, open.rule)).then(() => setOpen(null)))
          }}
        >
          {fields(open.rule, (to) => setOpen({ ...open, rule: { ...open.rule, ...to } }))}
          <button type="submit" className="primary">
            Save rule
          </button>
          <button type="button" onClick={() => setOpen(null)}>
            Cancel
          </button>
        </form>
      ) : (
        <button type="button" onClick={() => setOpen({ at: rules.length, rule: empty })}>
          Add rule
        </button>
      )}
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
    </section>
  )
}

const INTERCEPT_COLUMNS: Column<InterceptRule>[] = [
  // The first rule has nothing before it to be joined to.
  { label: 'Operator', show: (r, i) => (i === 0 ? '' : r.op === 'and' ? 'And' : 'Or') },
  { label: 'Match type', show: (r) => r.item },
  { label: 'Relationship', show: (r) => r.relationship },
  { label: 'Condition', show: (r) => r.condition },
]

const matchColumns = (types: RuleType[]): Column<MatchRule>[] => [
  { label: 'Item', show: (r) => types.find((t) => t.value === r.type)?.label ?? r.type },
  { label: 'Match', show: (r) => r.match },
  { label: 'Replace', show: (r) => r.replace },
  { label: 'Type', show: (r) => (r.literal ? 'Literal' : 'Regex') },
  { label: 'Comment', show: (r) => r.comment },
]

interface FieldsProps<T> {
  rule: T
  onChange: (to: Partial<T>) => void
}

function InterceptFields({ rule, items, onChange }: FieldsProps<InterceptRule> & { items: RuleItem[] }) {
  const item = items.find((i) => i.item === rule.item)
  return (
    <>
      <select aria-label="Operator" value={rule.op} onChange={(e) => onChange({ op: e.target.value as InterceptRule['op'] })}>
        <option value="or">Or</option>
        <option value="and">And</option>
      </select>
      <select
        aria-label="Match type"
        value={rule.item}
        onChange={(e) => onChange({ item: e.target.value, relationship: items.find((i) => i.item === e.target.value)?.relationships[0] ?? '' })}
      >
        {items.map((i) => (
          <option key={i.item}>{i.item}</option>
        ))}
      </select>
      <select aria-label="Relationship" value={rule.relationship} onChange={(e) => onChange({ relationship: e.target.value })}>
        {item?.relationships.map((r) => (
          <option key={r}>{r}</option>
        ))}
      </select>
      {item?.condition && rule.relationship !== 'is in target scope' && (
        <input type="text" aria-label="Condition" placeholder="Condition" spellCheck={false} value={rule.condition} onChange={(e) => onChange({ condition: e.target.value })} />
      )}
    </>
  )
}

function MatchFields({ rule, types, onChange }: FieldsProps<MatchRule> & { types: RuleType[] }) {
  return (
    <>
      <select aria-label="Item" value={rule.type} onChange={(e) => onChange({ type: e.target.value })}>
        {types.map((t) => (
          <option key={t.value} value={t.value}>
            {t.label}
          </option>
        ))}
      </select>
      <input type="text" aria-label="Match" placeholder={rule.type.endsWith('header') ? 'Match (empty adds a header)' : 'Match'} spellCheck={false} value={rule.match} onChange={(e) => onChange({ match: e.target.value })} />
      <input type="text" aria-label="Replace" placeholder="Replace" spellCheck={false} value={rule.replace} onChange={(e) => onChange({ replace: e.target.value })} />
      <input type="text" aria-label="Comment" placeholder="Comment" value={rule.comment} onChange={(e) => onChange({ comment: e.target.value })} />
      <label>
        <input type="checkbox" checked={!rule.literal} onChange={(e) => onChange({ literal: !e.target.checked })} /> Regex
      </label>
    </>
  )
}
