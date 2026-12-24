import { fromBase64, toBase64 } from './bytes'
import { sessionKey } from './session'

export interface Status {
  project: string | null
  proxyPort: number
  /** Whether the project's Proxy settings let traffic into the history. */
  recording: boolean
}

export interface Entry {
  number: number
  tool: string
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
  /** Said of its response. */
  note: string
  /** Written by the user. */
  notes: string
  /** The name of a colour, or empty. */
  highlight: string
}

export interface History {
  total: number
  matched: number
  entries: Entry[]
}

export interface Filter {
  /** Whose traffic; '' for all of it. */
  tool: string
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

/** What is done with chosen items of the history. */
export type ItemAction = 'scope' | 'scan' | 'highlight' | 'notes' | 'sitemap' | 'delete'

const itemsPath = (what: string, numbers: number[], query: Record<string, string> = {}) =>
  `/api/history/items/${what}?${new URLSearchParams({ ...query, of: numbers.join() })}`

export async function changeItems(what: ItemAction, numbers: number[], query: Record<string, string> = {}, body?: string): Promise<void> {
  await ask(itemsPath(what, numbers, query), { method: 'POST', body })
}

export async function areInScope(numbers: number[]): Promise<boolean> {
  return ((await (await get(itemsPath('scope', numbers))).json()) as { inScope: boolean }).inScope
}

export async function getItemsText(what: 'links' | 'curl', numbers: number[]): Promise<string> {
  return textOf(await get(itemsPath(what, numbers)))
}

export const saveItems = (numbers: number[]): Promise<void> => download(itemsPath('saved', numbers), 'open-suite-items.xml')

export async function clearHistory(): Promise<void> {
  await ask('/api/history/clear', { method: 'POST' })
}

export interface Parameter {
  name: string
  type: string
}

export async function getParameters(number: number, signal?: AbortSignal): Promise<Parameter[]> {
  return (await get(`/api/history/${number}/parameters`, signal)).json()
}

async function textOf(response: Response): Promise<string> {
  return ((await response.json()) as { text: string }).text
}

/** Save a file of the server's. A plain link to it could not send the key. */
async function download(path: string, name: string): Promise<void> {
  const url = URL.createObjectURL(await (await get(path)).blob())
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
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
  /** Which of the sends is shown, from 1; 0 when nothing was sent. */
  send: number
  sends: number
  /** Whether the request is no longer the one of that send. */
  edited: boolean
  /** Empty for a tab in none. */
  group: string
}

export interface Repeater {
  tabs: RepeaterTab[]
  webSocketTabs: number
  groups: TabGroup[]
}

export interface TabGroup {
  name: string
  color: string
  collapsed: boolean
}

export async function collapseGroup(name: string, collapsed: boolean): Promise<void> {
  await ask(`/api/repeater/groups?${new URLSearchParams({ name, collapsed: collapsed ? '1' : '0' })}`, { method: 'POST' })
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
  what: 'send' | 'cancel' | 'close' | 'title' | 'target' | 'back' | 'forward' | 'group',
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
  /** The host with its scheme and port. */
  site: string
  path: string
  time: number
  /** The task that found it. */
  source: string
  /** Where in the request it is. */
  param: string
  comment: string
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

export interface Advisory {
  title: string
  severity: string
  confidence: string
  host: string
  param: string
  evidence: string
  detail: string
  background: string
  remediation: string
  locations: string[]
  references: string[]
  classifications: string[]
  hasRequest: boolean
}

export async function getAdvisory(key: string, signal?: AbortSignal): Promise<Advisory> {
  return (await get(`/api/issue?${new URLSearchParams({ key })}`, signal)).json()
}

export async function getIssueMessage(key: string, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/issue/${side}?${new URLSearchParams({ key, full: full ? '1' : '0' })}`, signal))
}

export interface SiteNode {
  id: number
  depth: number
  label: string
  host: boolean
  inScope: boolean
  /** False when it was only seen as a link. */
  requested: boolean
  hasChildren: boolean
  open: boolean
}

export interface SiteTree {
  /** Whether there was more than is listed. */
  cut: boolean
  rows: SiteNode[]
}

export interface SiteItems {
  total: number
  items: { requested: boolean; entry: Entry }[]
}

export interface ScopeRule {
  text: string
  enabled: boolean
  /** Whether it is an address, and not made of expressions. */
  prefix: boolean
  subdomains: boolean
}

export type ScopeList = 'include' | 'exclude'
export type Scope = Record<ScopeList, ScopeRule[]>

export async function getSiteTree(open: ReadonlySet<number>, inScope: boolean, signal?: AbortSignal): Promise<SiteTree> {
  return (await get(`/api/sitemap?${new URLSearchParams({ open: [...open].join(), inScope: inScope ? '1' : '0' })}`, signal)).json()
}

export async function getSiteItems(id: number, signal?: AbortSignal): Promise<SiteItems> {
  return (await get(`/api/sitemap/${id}/items`, signal)).json()
}

export async function getSiteIssues(id: number, signal?: AbortSignal): Promise<Issues> {
  return (await get(`/api/sitemap/${id}/issues`, signal)).json()
}

export async function setInScope(id: number, inScope: boolean): Promise<void> {
  await ask(`/api/sitemap/${id}/scope?in=${inScope ? '1' : '0'}`, { method: 'POST' })
}

/** The nodes to open to see all of a branch, or only what was requested in it. */
export async function getBranch(id: number, requestedOnly: boolean): Promise<number[]> {
  return ((await (await get(`/api/sitemap/${id}/branch?requested=${requestedOnly ? '1' : '0'}`)).json()) as { ids: number[] }).ids
}

export async function getSiteText(id: number, what: 'urls' | 'links'): Promise<string> {
  return textOf(await get(`/api/sitemap/${id}/${what}`))
}

export const saveSite = (id: number, name: string): Promise<void> => download(`/api/sitemap/${id}/saved`, `open-suite-items-${name}.xml`)
export const reportSite = (id: number, name: string): Promise<void> => download(`/api/sitemap/${id}/report`, `open-suite-report-${name}.html`)

export async function changeSite(id: number, what: 'delete' | 'delete-issues'): Promise<void> {
  await ask(`/api/sitemap/${id}/${what}`, { method: 'POST' })
}

/** Audit what was requested, with attacks or only looking at the answers. */
export async function scanSite(id: number, active: boolean): Promise<void> {
  await ask(`/api/sitemap/${id}/scan?active=${active ? '1' : '0'}`, { method: 'POST' })
}

export async function getScope(signal?: AbortSignal): Promise<Scope> {
  return (await get('/api/scope', signal)).json()
}

export async function changeScope(
  list: ScopeList,
  what: 'add' | 'remove' | 'enable' | 'disable',
  rule: string,
  subdomains = false,
): Promise<void> {
  await ask(`/api/scope/${list}/${what}?${new URLSearchParams({ rule, subdomains: subdomains ? '1' : '0' })}`, { method: 'POST' })
}

export async function getMemory(signal?: AbortSignal): Promise<Memory> {
  return (await get('/api/memory', signal)).json()
}

export const ITEM_STATUSES = ['New', 'In progress', 'Postponed', 'Done', 'Ignored'] as const

export interface OrganizerItem {
  id: number
  time: number
  status: string
  collection: string
  tool: string
  method: string
  host: string
  path: string
  /** 0 when there is no response. */
  code: number
  length: number
  notes: string
}

export interface Organizer {
  items: OrganizerItem[]
}

export async function getOrganizer(signal?: AbortSignal): Promise<Organizer> {
  return (await get('/api/organizer', signal)).json()
}

export async function getOrganizerMessage(id: number, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/organizer/${id}/${side}${full ? '?full=1' : ''}`, signal))
}

export async function organize(from: number): Promise<void> {
  await ask(`/api/organizer?from=${from}`, { method: 'POST' })
}

export async function changeOrganizerItem(id: number, what: 'status' | 'notes' | 'remove', to = ''): Promise<void> {
  await ask(`/api/organizer/${id}/${what}`, { method: 'POST', body: to })
}

/** Gives the id of the new Repeater tab. */
export async function repeatOrganizerItem(id: number): Promise<number> {
  const response = await ask(`/api/organizer/${id}/repeat`, { method: 'POST' })
  return ((await response.json()) as { id: number }).id
}

export interface Task {
  number: number
  title: string
  configuration: string
  scope: string
  /** The crawl or the audit of the Proxy's traffic, or a scan. */
  kind: 'crawl' | 'audit' | 'scan'
  state: 'Running' | 'Paused' | 'Finished'
  /** From 0 to 1, or less than 0 when it cannot be told. */
  progress: number
  high: number
  medium: number
  low: number
  info: number
  requests: number
  locations: number
  /** Responses the crawl has looked at. */
  done: number
  note: string
  /** Whether the same scan can be started again. */
  again: boolean
}

export interface Tasks {
  /** What has to be installed before a scan can be started, or empty. */
  missing: string
  tasks: Task[]
}

export interface ScanItem {
  url: string
  status: string
  run: number
  rules: number
  issues: number
  requests: number
  errors: number
  parameters: number
  /** The number of the first request the audit sent to it, or null. */
  first: number | null
  /** 0 when nothing was sent. */
  start: number
  end: number
}

export interface TaskDetail {
  task: Task
  startedAt: number
  caution: string
  /** The newest first. */
  log: { time: number; type: 'Info' | 'Error'; line: string }[]
  sites: { site: string; status: string; locations: number; note: string }[]
  itemsTotal: number
  items: ScanItem[]
}

export interface ScanWanted {
  urls: string[]
  audit: boolean
  configuration: string
  username: string
  password: string
}

export async function getTasks(signal?: AbortSignal): Promise<Tasks> {
  return (await get('/api/tasks', signal)).json()
}

export async function getTask(number: number, signal?: AbortSignal): Promise<TaskDetail> {
  return (await get(`/api/tasks/${number}`, signal)).json()
}

export async function getTaskIssues(number: number, signal?: AbortSignal): Promise<Issues> {
  return (await get(`/api/tasks/${number}/issues`, signal)).json()
}

export async function getTaskHistory(number: number, q: string, signal?: AbortSignal): Promise<History> {
  return (await get(`/api/tasks/${number}/history?${new URLSearchParams({ q })}`, signal)).json()
}

export async function changeTask(number: number, what: 'pause' | 'resume' | 'again' | 'remove'): Promise<void> {
  await ask(`/api/tasks/${number}/${what}`, { method: 'POST' })
}

/** Gives the number of the scan's task. */
export async function startScan(wanted: ScanWanted): Promise<number> {
  const response = await ask('/api/tasks', { method: 'POST', body: JSON.stringify(wanted) })
  return ((await response.json()) as { number: number }).number
}

export async function setFalsePositive(key: string, dismissed: boolean): Promise<void> {
  await ask(`/api/issue?key=${encodeURIComponent(key)}&false=${dismissed ? '1' : '0'}`, { method: 'POST' })
}

export type StepKind = 'decode' | 'encode' | 'hash'

export interface Step {
  kind: StepKind
  name: string
}

export type Transforms = Record<StepKind, string[]>

/** What a step made, or why it could not. */
export type StepResult = { bytes: Uint8Array } | { error: string }

export async function getTransforms(signal?: AbortSignal): Promise<Transforms> {
  return (await get('/api/decoder', signal)).json()
}

/** The result of each step, up to and with the first that fails. */
export async function transform(data: Uint8Array, steps: Step[], signal?: AbortSignal): Promise<StepResult[]> {
  const response = await ask('/api/decoder', { method: 'POST', body: JSON.stringify({ data: toBase64(data), steps }), signal })
  const { results } = (await response.json()) as { results: ({ data: string } | { error: string })[] }
  return results.map((r) => ('data' in r ? { bytes: fromBase64(r.data) } : r))
}

/** The decodes this data looks like it needs, outermost first. */
export async function smartDecode(data: Uint8Array): Promise<string[]> {
  const response = await ask('/api/decoder/smart', { method: 'POST', body: data as Uint8Array<ArrayBuffer> })
  return ((await response.json()) as { decode: string[] }).decode
}

export interface Block {
  kind: 'same' | 'deleted' | 'added' | 'modified'
  left: Uint8Array
  right: Uint8Array
}

export interface Comparison {
  differences: number
  blocks: Block[]
}

export async function compare(left: Uint8Array, right: Uint8Array, words: boolean, signal?: AbortSignal): Promise<Comparison> {
  const body = JSON.stringify({ left: toBase64(left), right: toBase64(right), words })
  const response = await ask('/api/compare', { method: 'POST', body, signal })
  const { differences, blocks } = (await response.json()) as { differences: number; blocks: { kind: Block['kind']; left: string; right: string }[] }
  return { differences, blocks: blocks.map((b) => ({ kind: b.kind, left: fromBase64(b.left), right: fromBase64(b.right) })) }
}

export interface Attack {
  id: number
  type: string
  target: string
  state: 'Running' | 'Paused' | 'Finished' | 'Stopped'
  total: number
  done: number
}

export type SortKey = 'number' | 'payload' | 'status' | 'length' | 'millis'

export interface AttackResults {
  attack: Attack
  /** A grep-match expression for each flag column, in order. */
  grep: string[]
  matched: number
  results: { number: number; payload: string; status: number; length: number; millis: number; error: string; flags: boolean[] }[]
}

export interface ResourcePool {
  /** Requests in flight at once. */
  concurrent: number
  /** Milliseconds to wait between requests. */
  delayMs: number
}

export type Redirects = 'never' | 'onsite' | 'inscope' | 'always'

export interface AttackOptions {
  baseline: boolean
  storeResponses: boolean
  retries: number
  redirects: Redirects
}

export interface GrepMatch {
  enabled: boolean
  /** One expression to a line. */
  items: string
  regex: boolean
  caseSensitive: boolean
  excludeHeaders: boolean
}

export interface PayloadList {
  name: string
  description: string
  items: string[]
}

export interface PayloadListGroup {
  name: string
  lists: PayloadList[]
}

export async function getPayloadLists(signal?: AbortSignal): Promise<{ groups: PayloadListGroup[] }> {
  return (await get('/api/attacks/lists', signal)).json()
}

interface AttackWanted {
  target: string
  type: string
  updateHost: boolean
  /** The bytes between the marks. */
  request: Uint8Array[]
  pool: ResourcePool
  options: AttackOptions
  grep: GrepMatch
  sets: { kind: 'list' | 'numbers'; list: string; from: string; to: string; step: string; hex: boolean; encode: string }[]
}

export async function getAttacks(signal?: AbortSignal): Promise<{ attacks: Attack[] }> {
  return (await get('/api/attacks', signal)).json()
}

export async function getAttack(id: number, sort: SortKey, down: boolean, text: string, signal?: AbortSignal): Promise<AttackResults> {
  const query = new URLSearchParams({ sort, down: down ? '1' : '0', q: text })
  return (await get(`/api/attacks/${id}?${query}`, signal)).json()
}

export async function getAttackMessage(id: number, number: number, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/attacks/${id}/${number}/${side}${full ? '?full=1' : ''}`, signal))
}

export async function changeAttack(id: number, what: 'pause' | 'resume' | 'stop' | 'remove'): Promise<void> {
  await ask(`/api/attacks/${id}/${what}`, { method: 'POST' })
}

/** Gives the id of the attack. */
export async function startAttack({ target, type, updateHost, request, pool, options, grep, sets }: AttackWanted): Promise<number> {
  const lines = (text: string): string[] => text.replace(/\n$/, '').split('\n').filter((_, i, all) => all.length > 1 || all[i] !== '')
  const body = JSON.stringify({
    target,
    type,
    updateHost,
    request: request.map(toBase64),
    pool,
    options,
    grep: { ...grep, items: lines(grep.items) },
    // An empty line at the end is how a list is typed, and not a payload.
    sets: sets.map(({ list, ...set }) => ({ ...set, items: lines(list) })),
  })
  const response = await ask('/api/attacks', { method: 'POST', body })
  return ((await response.json()) as { id: number }).id
}

export interface Listener {
  port: number
  address: string
  running: boolean
}

export interface InterceptRule {
  enabled: boolean
  op: 'and' | 'or'
  item: string
  relationship: string
  condition: string
}

export interface MatchRule {
  enabled: boolean
  type: string
  match: string
  replace: string
  comment: string
  /** Match the text itself and not as a regular expression. */
  literal: boolean
}

export interface RuleItem {
  item: string
  /** Whether it is compared with something written. */
  condition: boolean
  relationships: string[]
}

export interface RuleType {
  value: string
  label: string
}

export interface ProxyRules {
  listeners: Listener[]
  request: InterceptRule[]
  response: InterceptRule[]
  match: MatchRule[]
  websocket: MatchRule[]
  requestItems: RuleItem[]
  responseItems: RuleItem[]
  matchTypes: RuleType[]
  websocketTypes: RuleType[]
}

export async function getProxyRules(signal?: AbortSignal): Promise<ProxyRules> {
  return (await get('/api/proxy', signal)).json()
}

export async function setProxyRules(kind: 'request' | 'response' | 'match' | 'websocket', rules: readonly (InterceptRule | MatchRule)[]): Promise<void> {
  await ask(`/api/proxy/rules/${kind}`, { method: 'POST', body: JSON.stringify({ rules }) })
}

export async function addListener(port: string, all: boolean): Promise<void> {
  await ask(`/api/proxy/listeners?${new URLSearchParams({ port, all: all ? '1' : '0' })}`, { method: 'POST' })
}

export async function changeListener(port: number, what: 'start' | 'stop' | 'remove'): Promise<void> {
  await ask(`/api/proxy/listeners/${port}/${what}`, { method: 'POST' })
}

export interface WebSocketRow {
  id: number
  connection: number
  url: string
  toServer: boolean
  kind: string
  edited: boolean
  length: number
  time: number
  preview: string
}

export interface WebSocketHistory {
  total: number
  matched: number
  messages: WebSocketRow[]
}

export async function getWebSockets(text: string, signal?: AbortSignal): Promise<WebSocketHistory> {
  return (await get(`/api/websockets?${new URLSearchParams({ q: text })}`, signal)).json()
}

export async function getWebSocketMessage(id: number, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/websockets/${id}${full ? '?full=1' : ''}`, signal))
}

export interface TokenReport {
  summary: string
  characters: string
  bits: string
}

export interface TokenOptions {
  base64: boolean
  /** How far a token's length may be from the usual; empty keeps all. */
  deviation: string
  padEnd: boolean
  pad: string
}

export async function analyseTokens(tokens: string[], options: TokenOptions): Promise<TokenReport> {
  return (await ask('/api/tokens', { method: 'POST', body: JSON.stringify({ tokens, ...options }) })).json()
}

export interface Interaction {
  id: number
  time: number
  protocol: string
  /** Of a DNS lookup. */
  queryType: string
  /** The address that was used, with what was put before it. */
  payload: string
  /** Who used it. */
  address: string
}

export interface Collaborator {
  running: boolean
  status: string
  server: string
  total: number
  interactions: Interaction[]
}

export async function getCollaborator(signal?: AbortSignal): Promise<Collaborator> {
  return (await get('/api/collaborator', signal)).json()
}

export async function getInteraction(id: number, side: Side, full: boolean, signal?: AbortSignal): Promise<Message> {
  return message(await get(`/api/collaborator/${id}/${side}${full ? '?full=1' : ''}`, signal))
}

/** Gives the new address when one was asked for. */
export async function askCollaborator(what: 'start' | 'stop' | 'poll' | 'clear' | 'address'): Promise<string> {
  const response = await ask(`/api/collaborator/${what}`, { method: 'POST' })
  return ((await response.json()) as { address: string }).address
}

export type LocateType = 'TEXT' | 'COMMENTS' | 'SCRIPTS' | 'REFERENCES' | 'PARAMETERS'
export type MessagePart = 'requestHeaders' | 'requestBody' | 'responseHeaders' | 'responseBody'

export interface LocateWanted {
  type: LocateType
  text: string
  regex: boolean
  matchCase: boolean
  invert: boolean
  inScope: boolean
  parts: MessagePart[]
}

export interface Located {
  found: number
  /** The search ended before it saw everything. */
  stopped: boolean
  hits: { count: number; preview: string; entry: Entry }[]
}

export async function locate({ type, text, regex, matchCase, invert, inScope, parts }: LocateWanted, signal?: AbortSignal): Promise<Located> {
  const flag = (on: boolean) => (on ? '1' : '0')
  const query = { type, q: text, regex: flag(regex), case: flag(matchCase), invert: flag(invert), inScope: flag(inScope), parts: parts.join(',') }
  return (await get(`/api/locate?${new URLSearchParams(query)}`, signal)).json()
}

export interface Setting {
  key: string
  kind: 'switch' | 'choice' | 'text' | 'secret'
  label: string
  /** Always empty for a secret. */
  value: string
  isSet: boolean
  choices: RuleType[]
}

export interface Settings {
  groups: { title: string; about: string; settings: Setting[] }[]
}

export async function getSettings(signal?: AbortSignal): Promise<Settings> {
  return (await get('/api/settings', signal)).json()
}

export async function changeSetting(key: string, value: string): Promise<void> {
  await ask(`/api/settings?${new URLSearchParams({ key })}`, { method: 'POST', body: value })
}

export interface Agent {
  id: number
  name: string
  paused: boolean
  /** Paused itself, or with all the others. */
  refused: boolean
  /** The names of those it may use. */
  tools: string[]
  calls: { time: number; tool: string; outcome: string }[]
}

/** Something an agent waits to be allowed. */
export interface AgentRequest {
  id: number
  agent: string
  tool: string
  /** Whether it sends a request to a server. */
  sends: boolean
  about: string
  detail: string
}

export interface Agents {
  endpoint: string
  status: string
  allPaused: boolean
  agents: Agent[]
  tools: { name: string; asks: boolean; about: string }[]
  asked: AgentRequest[]
}

/** What an agent needs to connect. The token is not shown again. */
export interface AgentConnection {
  id: number
  token: string
  endpoint: string
}

export async function getAgents(signal?: AbortSignal): Promise<Agents> {
  return (await get('/api/agents', signal)).json()
}

export async function addAgent(name: string): Promise<AgentConnection> {
  return (await ask(`/api/agents?${new URLSearchParams({ name })}`, { method: 'POST' })).json()
}

export async function renewAgentToken(id: number): Promise<AgentConnection> {
  return (await ask(`/api/agents/${id}/token`, { method: 'POST' })).json()
}

export async function changeAgent(id: number, what: 'pause' | 'resume' | 'rename' | 'remove' | 'tool', query: Record<string, string> = {}): Promise<void> {
  await ask(`/api/agents/${id}/${what}?${new URLSearchParams(query)}`, { method: 'POST' })
}

export async function pauseAgents(paused: boolean): Promise<void> {
  await ask(`/api/agents/all?paused=${paused ? '1' : '0'}`, { method: 'POST' })
}

export async function answerAgent(id: number, allow: boolean): Promise<void> {
  await ask(`/api/agents/asked/${id}?allow=${allow ? '1' : '0'}`, { method: 'POST' })
}

export interface Extensions {
  extensions: { name: string; type: string; path: string; found: boolean; loads: boolean }[]
  scripts: { name: string; kind: string; runs: boolean; desktopOnly: boolean; source: string }[]
}

export async function getExtensions(signal?: AbortSignal): Promise<Extensions> {
  return (await get('/api/extensions', signal)).json()
}
