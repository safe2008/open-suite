import { getExtensions, type Extensions } from './api'
import { useLiveData, type Live } from './live'

const NONE: Extensions = { extensions: [], scripts: [] }

export function ExtensionsPage({ live }: { live: Live }) {
  // Which scripts are on is a setting, so that is what this follows.
  const { data, problem } = useLiveData(live, 'settings', getExtensions, NONE)
  return (
    <main className="settings">
      {problem && (
        <p className="note" role="alert">
          {problem}
        </p>
      )}
      <section aria-label="Extensions">
        <h2>Extensions</h2>
        <p className="quiet">Extensions add tabs and windows to the desktop application, and are loaded and managed there. They do not run in the Web App.</p>
        {data.extensions.length === 0 ? (
          <p>No extensions were added.</p>
        ) : (
          <table className="history">
            <thead>
              <tr>
                <th>Name</th>
                <th className="kind">Type</th>
                <th>File</th>
                <th>In the desktop application</th>
              </tr>
            </thead>
            <tbody>
              {data.extensions.map((x) => (
                <tr key={x.path}>
                  <td>{x.name}</td>
                  <td className="kind">{x.type}</td>
                  <td title={x.path}>{x.path}</td>
                  <td>{!x.found ? 'The file is not there any more' : x.loads ? 'Loads when it starts' : 'Loaded by hand'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
      <section aria-label="Scripts">
        <h2>Scripts</h2>
        <p className="quiet">Scan checks that are turned on run in the scans of the Web App too. The other scripts, and turning scripts on, are in the desktop application.</p>
        {data.scripts.length === 0 && <p>No scripts were saved.</p>}
        {data.scripts.map((s) => (
          <details key={`${s.kind} ${s.name}`}>
            <summary>
              {s.name}{' '}
              <span className="quiet">
                {s.kind}, {s.desktopOnly ? 'desktop application only' : s.runs ? 'on' : 'off'}
              </span>
            </summary>
            <pre className="configuration">{s.source}</pre>
          </details>
        ))}
      </section>
    </main>
  )
}
