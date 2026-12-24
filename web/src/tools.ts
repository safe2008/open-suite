import { useCallback, useSyncExternalStore } from 'react'

/** The desktop's tabs, in its order. */
export const TOOLS = [
  'Dashboard', 'Target', 'Proxy', 'Intruder', 'Repeater', 'Collaborator', 'Sequencer', 'Decoder', 'Comparer',
  'Logger', 'Organizer', 'Agents', 'Locator', 'Extensions', 'Discover',
] as const
export type Tool = (typeof TOOLS)[number]

/** The parts of the tools that have several, the first being the one shown first. */
export const VIEWS = {
  Target: ['Site map', 'Scope', 'Issues'],
  Proxy: ['HTTP history', 'Intercept', 'WebSockets history', 'Match and replace', 'Proxy settings'],
} as const satisfies Partial<Record<Tool, readonly string[]>>
type Divided = keyof typeof VIEWS
export type View = (typeof VIEWS)[Divided][number]

export interface Place {
  tool: Tool | 'Settings'
  /** Which part of each divided tool was open last. */
  views: Readonly<Record<Divided, View>>
}

const START: Place = { tool: 'Proxy', views: { Target: 'Site map', Proxy: 'HTTP history' } }

const slug = (name: string) => name.toLowerCase().replaceAll(' ', '-')
const divided = (tool: Place['tool']): tool is Divided => tool in VIEWS

export function viewsOf(tool: Place['tool']): readonly View[] {
  return divided(tool) ? VIEWS[tool] : []
}

/** The part shown, or null in a tool that has none. */
export function viewOf({ tool, views }: Place): View | null {
  return divided(tool) ? views[tool] : null
}

/** Where an address such as #proxy/intercept leads. The parts open last in the other tools are kept. */
export function placeOf(hash: string, last: Place = START): Place {
  const [name, part] = hash.replace(/^#/, '').split('/')
  if (name === '') return START
  const tool = name === 'settings' ? 'Settings' : (TOOLS.find((t) => slug(t) === name) ?? START.tool)
  const view = viewsOf(tool).find((v) => slug(v) === part)
  return { tool, views: view ? { ...last.views, [tool]: view } : last.views }
}

export function addressOf(place: Place): string {
  const view = viewOf(place)
  return `#${slug(place.tool)}${view ? `/${slug(view)}` : ''}`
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

export type Go = (tool: Place['tool'], view?: View) => void

/** The tool shown, kept in the address so that a reload and the browser's back button work. */
export function usePlace(): [Place, Go] {
  const place = useSyncExternalStore(listen, current)
  const go = useCallback<Go>((tool, view) => {
    const { views } = current()
    location.hash = addressOf({ tool, views: view ? { ...views, [tool]: view } : views })
  }, [])
  return [place, go]
}
