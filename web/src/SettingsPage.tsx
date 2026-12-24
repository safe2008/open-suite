import { useState } from 'react'
import { changeSetting, getSettings, type Setting, type Settings } from './api'
import { CommitInput } from './CommitInput'
import { useAction, useLiveData, type Live } from './live'

const NONE: Settings = { groups: [] }

export function SettingsPage({ live }: { live: Live }) {
  const { data, problem } = useLiveData(live, 'settings', getSettings, NONE)
  const [text, setText] = useState('')
  const wanted = text.trim().toLowerCase()
  const groups = data.groups
    .map((g) => ({ ...g, settings: g.title.toLowerCase().includes(wanted) ? g.settings : g.settings.filter((s) => s.label.toLowerCase().includes(wanted)) }))
    .filter((g) => g.settings.length > 0)

  return (
    <>
      <div className="bar">
        <input type="search" aria-label="Find a setting" placeholder="Find a setting" value={text} onChange={(e) => setText(e.target.value)} />
        <span className="quiet">These are shared with the desktop application: a change here is a change there. The other settings are in the desktop application.</span>
      </div>
      <main className="settings">
        {problem && (
          <p className="note" role="alert">
            {problem}
          </p>
        )}
        {groups.map((g) => (
          <section key={g.title} aria-label={g.title}>
            <h2>{g.title}</h2>
            {g.about && <p className="quiet">{g.about}</p>}
            {g.settings.map((s) => (
              <Row key={s.key} setting={s} />
            ))}
          </section>
        ))}
        {data.groups.length > 0 && groups.length === 0 && <p className="empty">No setting here has this in its name.</p>}
      </main>
    </>
  )
}

function Row({ setting: { key, kind, label, value, isSet, choices } }: { setting: Setting }) {
  const [failure, act] = useAction()
  const change = (to: string) => act(changeSetting(key, to))
  return (
    <div className="setting">
      {kind === 'switch' && (
        <label>
          <input type="checkbox" checked={value === 'true'} onChange={(e) => change(String(e.target.checked))} /> {label}
        </label>
      )}
      {kind === 'choice' && (
        <label>
          {label}{' '}
          <select value={value} onChange={(e) => change(e.target.value)}>
            {choices.map((c) => (
              <option key={c.value} value={c.value}>
                {c.label}
              </option>
            ))}
          </select>
        </label>
      )}
      {(kind === 'text' || kind === 'secret') && (
        <>
          <span className="quiet">{label}</span> <CommitInput label={label} className="name" placeholder={kind === 'secret' && isSet ? 'Set, not shown' : ''} value={value} onCommit={change} />
          {kind === 'secret' && isSet && (
            <button type="button" onClick={() => change('')}>
              Remove
            </button>
          )}
        </>
      )}
      {failure && (
        <span className="note" role="alert">
          {failure}
        </span>
      )}
    </div>
  )
}
