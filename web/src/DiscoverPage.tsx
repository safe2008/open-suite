import { DOCS, PROJECT } from './menus'
import type { Go, Tool, View } from './tools'

const GUIDES: readonly [string, string, string][] = [
  ['Documentation', 'README and guides', DOCS],
  ['Roadmap', 'Planned features', `${PROJECT}/blob/main/ROADMAP.md`],
  ['Issues', 'Bugs and ideas', `${PROJECT}/issues`],
  ['Releases', 'Download the latest', `${PROJECT}/releases`],
  ['Contributing', 'How to contribute', `${PROJECT}/blob/main/CONTRIBUTING.md`],
]

const STEPS: readonly [string, string, Tool, View?][] = [
  ['Set the target scope', 'Choose which hosts and URLs are in scope, so that the tools act only on the targets you intend to test.', 'Target', 'Scope'],
  ['Map the website', 'Browse the target through the proxy, or run a crawl, to build the site map and discover content and features.', 'Target', 'Site map'],
  ['Analyse the attack surface', 'Review the site map and proxy history to understand parameters, endpoints and technologies worth testing.', 'Proxy', 'HTTP history'],
  ['Test for vulnerabilities', 'Run a scan from the Dashboard, and use Intruder, Repeater and the other tools to investigate findings manually.', 'Dashboard'],
]

export function DiscoverPage({ onOpen }: { onOpen: Go }) {
  return (
    <main className="settings">
      <section aria-label="Getting started">
        <h2>Getting started</h2>
        <ol className="steps">
          {STEPS.map(([title, about, tool, view]) => (
            <li key={title}>
              <strong>{title}</strong>
              <p>{about}</p>
              <button type="button" onClick={() => onOpen(tool, view)}>
                Open {view ?? tool}
              </button>
            </li>
          ))}
        </ol>
      </section>
      <section aria-label="Guides">
        <h2>Guides</h2>
        <ul className="steps">
          {GUIDES.map(([title, about, url]) => (
            <li key={title}>
              <a href={url} target="_blank" rel="noreferrer">
                {title}
              </a>{' '}
              <span className="quiet">{about}</span>
            </li>
          ))}
        </ul>
      </section>
    </main>
  )
}
