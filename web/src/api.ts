import { sessionKey } from './session'

export interface Status {
  project: string | null
  proxyPort: number
  /** Whether the project's Proxy settings let traffic into the history. */
  recording: boolean
}

export interface Entry {
  number: number
  time: number
  method: string
  host: string
  path: string
  /** 0 while there is no response. */
  status: number
  length: number
  mime: string
  millis: number
  edited: boolean
  error: string
  note: string
}

export interface History {
  total: number
  matched: number
  entries: Entry[]
}

export interface Filter {
  q: string
  method: string
  /** The first digit of the status, or '' for any. */
  status: string
}

export interface Message {
  bytes: Uint8Array
  fullLength: number
  /** Of a Repeater request, to say which one an edit was made to. */
  revision: number
}

export type Side = 'request' | 'response'

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message)
  }
}

export interface Held {
  id: number
  kind: Side
  heldAt: number
  method: string
  host: string
  path: string
  /** 0 for a request. */
  status: number
  length: number
}

export interface Intercept {
  enabled: boolean
  requests: boolean
  responses: boolean
  /** Oldest first. */
  held: Held[]
}

const get = (path: string, signal?: AbortSignal) => ask(path, { signal })

async function ask(path: string, options: RequestInit): Promise<Response> {
  const response = await fetch(path, { ...options, headers: { 'X-Open-Suite-Key': sessionKey() } })
  if (response.ok) return response
  const body: unknown = await response.json().catch(() => null)
  const said = body && typeof body === 'object' && 'error' in body ? String(body.error) : `Open Suite answered ${response.status}.`
  throw new ApiError(response.status, said)
}

export async function getStatus(signal?: AbortSignal): Promise<Status> {
  return (await get('/api/status', signal)).json()
}

export async function getHistory(filter: Filter, limit: number, signal?: AbortSignal): Promise<History> {
  const query = new URLSearchParams({ ...filter, limit: String(limit) })
  return (await get(`/api/history?${query}`, signal)).json()
}

/** Null when it was removed. */
export async function getEntry(number: number, signal?: AbortSignal): Promise<Entry | null> {
  try {
    return await (await get(`/api/history/${number}`, signal)).json()
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null
    throw e
  }
}

export async function getMessage(number: number, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/history/${number}/${side}${full ? '?full=1' : ''}`, signal))
}

async function message(response: Response): Promise<Message> {
  const bytes = new Uint8Array(await response.arrayBuffer())
  return {
    bytes,
    fullLength: Number(response.headers.get('X-Full-Length') ?? bytes.length),
    revision: Number(response.headers.get('X-Revision') ?? 0),
  }
}

export async function getIntercept(signal?: AbortSignal): Promise<Intercept> {
  return (await get('/api/intercept', signal)).json()
}

export async function getHeld(id: number, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/intercept/${id}`, signal))
}

export async function setIntercept(change: { enabled?: boolean; requests?: boolean; responses?: boolean }): Promise<void> {
  const query = new URLSearchParams(Object.entries(change).map(([name, on]) => [name, on ? '1' : '0']))
  await ask(`/api/intercept?${query}`, { method: 'POST' })
}

export async function releaseHeld(
  id: number,
  how: 'forward' | 'drop',
  { edited, holdResponse }: { edited?: Uint8Array<ArrayBuffer>; holdResponse?: boolean } = {},
): Promise<void> {
  const query = new URLSearchParams({ edited: edited ? '1' : '0', holdResponse: holdResponse ? '1' : '0' })
  await ask(`/api/intercept/${id}/${how}?${query}`, { method: 'POST', body: edited })
}

export async function releaseAll(how: 'forward' | 'drop'): Promise<void> {
  await ask(`/api/intercept/all/${how}`, { method: 'POST' })
}

export interface RepeaterTab {
  id: number
  title: string
  host: string
  port: number
  secure: boolean
  /** Moves whenever the request is replaced. */
  revision: number
  sending: boolean
  status: string
  length: number
  /** -1 when nothing was answered yet. */
  millis: number
  /** Moves whenever the response is replaced. */
  answers: number
}

export interface Repeater {
  tabs: RepeaterTab[]
  webSocketTabs: number
}

export async function getRepeater(signal?: AbortSignal): Promise<Repeater> {
  return (await get('/api/repeater', signal)).json()
}

export async function getRepeaterMessage(id: number, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/repeater/${id}/${side}${full ? '?full=1' : ''}`, signal))
}

/** Gives the id of the new tab: on an item of the history, or blank. */
export async function newRepeaterTab(from?: number): Promise<number> {
  const response = await ask(`/api/repeater${from === undefined ? '' : `?from=${from}`}`, { method: 'POST' })
  return ((await response.json()) as { id: number }).id
}

/** Gives the new revision. */
export async function saveRepeaterRequest(id: number, revision: number, bytes: Uint8Array<ArrayBuffer>): Promise<number> {
  const response = await ask(`/api/repeater/${id}/request?revision=${revision}`, { method: 'POST', body: bytes })
  return ((await response.json()) as { revision: number }).revision
}

export async function changeRepeaterTab(
  id: number,
  what: 'send' | 'cancel' | 'close' | 'title' | 'target',
  query: Record<string, string> = {},
): Promise<void> {
  await ask(`/api/repeater/${id}/${what}?${new URLSearchParams(query)}`, { method: 'POST' })
}

export interface EventLog {
  total: number
  events: { time: number; tool: string; message: string; repeats: number }[]
}

export interface Issue {
  key: string
  title: string
  severity: string
  confidence: string
  host: string
  path: string
  time: number
}

export interface Issues {
  total: number
  issues: Issue[]
}

export interface Memory {
  used: number
  of: number
  /** Whether everything Open Suite started is counted, out of the computer's memory. */
  whole: boolean
}

export async function getEventLog(signal?: AbortSignal): Promise<EventLog> {
  return (await get('/api/eventlog', signal)).json()
}

export async function getIssues(signal?: AbortSignal): Promise<Issues> {
  return (await get('/api/issues', signal)).json()
}

export async function getMemory(signal?: AbortSignal): Promise<Memory> {
  return (await get('/api/memory', signal)).json()
}
