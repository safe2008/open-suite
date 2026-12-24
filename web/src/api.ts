export interface Status {
  project: string | null
  proxyPort: number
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
  responses: boolean
  /** Oldest first. */
  held: Held[]
}

const get = (path: string, signal?: AbortSignal) => ask(path, { signal })

async function ask(path: string, options: RequestInit): Promise<Response> {
  const response = await fetch(path, options)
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

export async function getMessage(number: number, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/history/${number}/${side}${full ? '?full=1' : ''}`, signal))
}

async function message(response: Response): Promise<Message> {
  const bytes = new Uint8Array(await response.arrayBuffer())
  return { bytes, fullLength: Number(response.headers.get('X-Full-Length') ?? bytes.length) }
}

export async function getIntercept(signal?: AbortSignal): Promise<Intercept> {
  return (await get('/api/intercept', signal)).json()
}

export async function getHeld(id: number, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/intercept/${id}`, signal))
}

export async function setIntercept(change: { enabled?: boolean; responses?: boolean }): Promise<void> {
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
