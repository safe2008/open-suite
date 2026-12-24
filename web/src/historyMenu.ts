import {
  changeItems,
  clearHistory,
  getItemsText,
  getMessage,
  organize,
  saveItems,
  type Entry,
  type Side,
} from './api'
import { textOf } from './bytes'
import { sendToComparer } from './comparer'
import { setDecoderText } from './decoder'
import { sendToIntruder } from './intruder'
import { DOCS, later } from './menus'
import type { Item } from './MenuBar'
import type { MenuTools } from './useMenu'
import type { Go } from './tools'

/** The desktop's colours, by the names the server knows them by. */
const COLOURS = {
  red: '#ff6b6b', orange: '#ffa94d', yellow: '#ffe066', green: '#8ce99a', cyan: '#66d9e8',
  blue: '#74c0fc', pink: '#faa2c1', magenta: '#e599f7', grey: '#ced4da',
}
/** The most addresses a scan takes. */
const MOST_ADDRESSES = 1000

interface Wanted {
  /** What was chosen, in the order of the list. */
  entries: Entry[]
  inScope: boolean
  /** Whether it is the proxy's history, and not the Logger. */
  proxy: boolean
  tools: MenuTools
  go: Go
  onRepeat: (...numbers: number[]) => void
  onNotes: (entries: Entry[]) => void
}

const urlOf = ({ host, path }: Entry) => host + path

/** The desktop's menu of the history. */
export function historyMenu({ entries, inScope, proxy, tools: { act, copy, scan }, go, onRepeat, onNotes }: Wanted): Item[][] {
  const [first] = entries
  const single = entries.length === 1
  const numbers = entries.map((e) => e.number)
  const count = single ? '1 item' : `${entries.length.toLocaleString()} items`
  const answered = entries.filter((e) => e.status > 0)
  const noAnswer = answered.length === 0 ? 'There is no response yet' : undefined
  const whole = async (e: Entry, side: Side) => (await getMessage(e.number, side, true)).bytes
  // One after another, so that they arrive in the order of the list.
  const each = async (some: Entry[], send: (e: Entry) => Promise<unknown>) => {
    for (const e of some) await send(e)
  }
  const audit = async (active: boolean) => {
    await changeItems('scan', numbers, { active: active ? '1' : '0' })
    go('Dashboard')
  }
  const compare = (side: Side) => each(side === 'request' ? entries : answered, async (e) => sendToComparer(`${side} ${e.number}`, await whole(e, side)))

  return [
    [
      inScope
        ? { label: 'Remove from scope', run: () => act(changeItems('scope', numbers, { in: '0' }), 'Removed from scope.') }
        : { label: single ? 'Add to scope' : 'Add selection to scope', run: () => act(changeItems('scope', numbers, { in: '1' }), 'Added to scope.') },
    ],
    [
      { label: 'Scan', run: () => scan([...new Set(entries.map(urlOf))].slice(0, MOST_ADDRESSES)) },
      { label: `Passive scan selected ${single ? 'message' : 'messages'}`, run: () => act(audit(false)) },
      { label: `Active scan selected ${single ? 'message' : 'messages'}`, sure: `Send attacks for ${count}?`, run: () => act(audit(true)) },
    ],
    [
      { label: 'Send to Intruder', run: () => act(each(entries, async (e) => sendToIntruder(e.host, await whole(e, 'request'))), `Sent to Intruder: ${count}.`) },
      { label: 'Send to Repeater', run: () => onRepeat(...numbers) },
      ...later('Send to Sequencer'),
      { label: 'Send to Comparer (request)', run: () => act(compare('request'), `Sent to Comparer: ${count}.`) },
      { label: 'Send to Comparer (response)', why: noAnswer, run: () => act(compare('response'), `Sent to Comparer: ${answered.length.toLocaleString()} of ${count}.`) },
      { label: 'Send to Decoder', run: () => act(whole(first, 'request').then((b) => setDecoderText(textOf(b))), `Sent to Decoder: the request of item ${first.number}.`) },
      { label: 'Send to Organizer', run: () => act(each(entries, (e) => organize(e.number)), `Sent to Organizer: ${count}.`) },
    ],
    later('Record an issue'),
    [
      ...later('Open response in browser'),
      first.method === 'GET' ? { label: 'Request in browser', href: urlOf(first) } : { label: 'Request in browser', why: 'A browser can only repeat a GET request' },
    ],
    later('Engagement tools'),
    [
      { label: 'Add notes', run: () => onNotes(entries) },
      {
        label: 'Highlight',
        items: [
          ...Object.entries(COLOURS).map(([name, color]) => ({ label: name[0].toUpperCase() + name.slice(1), color, run: () => act(changeItems('highlight', numbers, { colour: name })) })),
          { label: 'None', run: () => act(changeItems('highlight', numbers, { colour: '' })) },
        ],
      },
    ],
    [{ label: single ? 'Delete item' : 'Delete selected items', sure: `Delete ${count} for good?`, run: () => act(changeItems('delete', numbers), `Deleted ${count}.`) }],
    ...(proxy
      ? [
          [{ label: 'Clear history', sure: 'Clear the entire history for good?', run: () => act(clearHistory(), 'The history was cleared.') }],
          [{ label: 'Show new history window', href: '#proxy/http-history' }],
        ]
      : []),
    [
      { label: single ? 'Copy URL' : 'Copy selected URLs', run: () => copy(entries.map(urlOf).join('\n'), 'addresses') },
      { label: `Copy as curl ${single ? 'command' : 'commands'} (bash)`, run: () => copy(getItemsText('curl', numbers), 'curl commands') },
      { label: `Copy links in ${single ? 'response' : 'responses'}`, why: noAnswer, run: () => copy(getItemsText('links', numbers), 'links') },
      { label: single ? 'Save item' : 'Save selected items', run: () => act(saveItems(numbers)) },
    ],
    [{ label: 'Add to site map', run: () => act(changeItems('sitemap', numbers), `Added to the site map: ${count}.`) }],
    [{ label: 'Proxy history documentation', href: DOCS }],
  ]
}
