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

async function get(path: string, signal?: AbortSignal): Promise<Response> {
  const response = await fetch(path, { signal })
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
  const response = await get(`/api/history/${number}/${side}${full ? '?full=1' : ''}`, signal)
  const bytes = new Uint8Array(await response.arrayBuffer())
  return { bytes, fullLength: Number(response.headers.get('X-Full-Length') ?? bytes.length) }
}
