import { useCallback, useSyncExternalStore } from 'react'

/** The desktop's tabs, in its order. */
export const TOOLS = [
  'Dashboard', 'Target', 'Proxy', 'Intruder', 'Repeater', 'Collaborator', 'Sequencer', 'Decoder', 'Comparer',
  'Logger', 'Organizer', 'Agents', 'Locator', 'Extensions', 'Discover',
] as const
export type Tool = (typeof TOOLS)[number]

export const PROXY_VIEWS = ['Intercept', 'HTTP history', 'WebSockets history', 'Match and replace', 'Proxy settings'] as const
export type ProxyView = (typeof PROXY_VIEWS)[number]

export interface Place {
  tool: Tool | 'Settings'
  proxyView: ProxyView
}

const START: Place = { tool: 'Proxy', proxyView: 'HTTP history' }

const slug = (name: string) => name.toLowerCase().replaceAll(' ', '-')

/** Where an address such as #proxy/intercept leads. The part of Proxy that was open last is kept while another tool is. */
export function placeOf(hash: string, last: Place = START): Place {
  const [tool, view] = hash.replace(/^#/, '').split('/')
  if (tool === '') return START
  return {
    tool: tool === 'settings' ? 'Settings' : (TOOLS.find((t) => slug(t) === tool) ?? START.tool),
    proxyView: PROXY_VIEWS.find((v) => slug(v) === view) ?? last.proxyView,
  }
}

export function addressOf({ tool, proxyView }: Place): string {
  return `#${slug(tool)}${tool === 'Proxy' ? `/${slug(proxyView)}` : ''}`
}

let shown = { hash: '', place: START }

function current(): Place {
  if (location.hash !== shown.hash) shown = { hash: location.hash, place: placeOf(location.hash, shown.place) }
  return shown.place
}

function listen(changed: () => void): () => void {
  window.addEventListener('hashchange', changed)
  return () => window.removeEventListener('hashchange', changed)
}

/** The tool shown, kept in the address so that a reload and the browser's back button work. */
export function usePlace(): [Place, (to: Partial<Place>) => void] {
  const place = useSyncExternalStore(listen, current)
  const go = useCallback((to: Partial<Place>) => {
    location.hash = addressOf({ ...current(), ...to })
  }, [])
  return [place, go]
}
