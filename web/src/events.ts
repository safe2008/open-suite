import { sessionKey } from './session.ts'

export const TOPICS = ['history', 'intercept', 'repeater', 'eventlog', 'issues', 'sitemap', 'scope', 'organizer', 'tasks', 'attacks', 'proxy', 'websockets', 'collaborator', 'settings', 'agents'] as const
export type Topic = (typeof TOPICS)[number]
export type Connection = 'connecting' | 'live' | 'lost' | 'signed-out'

export interface Listener {
  onChanged: (topic: Topic) => void
  onConnection: (connection: Connection) => void
}

type Said = { topic: Topic } | { connection: Connection } | 'who-has-it'

const TRY_AGAIN_MILLIS = 1000

/**
 * Listen to what the server says has changed. A browser allows six connections to one server, and a stream takes one for
 * as long as it is open, so all tabs share one: the tab that holds the lock reads it and tells the others. When that tab
 * closes, the lock and with it the reading go to another, whose new stream begins with every topic, so nothing is missed.
 */
export function listen({ onChanged, onConnection }: Listener): () => void {
  const abort = new AbortController()
  const tabs = new BroadcastChannel('events')
  let reading: Connection | null = null

  tabs.onmessage = ({ data }: MessageEvent<Said>) => {
    if (data === 'who-has-it') {
      if (reading) tabs.postMessage({ connection: reading } satisfies Said)
    } else if ('topic' in data) onChanged(data.topic)
    else onConnection(data.connection)
  }
  tabs.postMessage('who-has-it' satisfies Said)

  const connection = (now: Connection) => {
    reading = now
    onConnection(now)
    tabs.postMessage({ connection: now } satisfies Said)
  }
  const changed = (topic: Topic) => {
    onChanged(topic)
    tabs.postMessage({ topic } satisfies Said)
  }

  const read = async () => {
    while (!abort.signal.aborted) {
      try {
        const response = await fetch('/api/events', { headers: { 'X-Open-Suite-Key': sessionKey() }, signal: abort.signal })
        if (response.status === 401) return connection('signed-out')
        if (response.ok && response.body) {
          connection('live')
          await readTopics(response.body, changed)
        }
      } catch {
        // Told below, unless this tab is closing.
      }
      if (abort.signal.aborted) return
      connection('lost')
      await new Promise((done) => setTimeout(done, TRY_AGAIN_MILLIS))
    }
  }
  navigator.locks.request('events', { signal: abort.signal }, read).catch(() => {})

  return () => {
    abort.abort()
    tabs.close()
  }
}

/** The names of the events in a stream, until it ends. */
export async function readTopics(body: ReadableStream<Uint8Array>, onTopic: (topic: Topic) => void): Promise<void> {
  const reader = body.getReader()
  const decoder = new TextDecoder()
  let rest = ''
  while (true) {
    const { done, value } = await reader.read()
    if (done) return
    const lines = (rest + decoder.decode(value, { stream: true })).split('\n')
    rest = lines.pop() ?? ''
    for (const line of lines) {
      const topic = TOPICS.find((t) => line === `event: ${t}`)
      if (topic) onTopic(topic)
    }
  }
}
