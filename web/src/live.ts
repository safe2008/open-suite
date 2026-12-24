import { useCallback, useEffect, useRef, useState } from 'react'
import { ApiError } from './api'

export type Connection = 'connecting' | 'live' | 'lost' | 'signed-out'
export type Topic = 'history' | 'intercept' | 'repeater'

export interface Live {
  connection: Connection
  subscribe: (topic: Topic, listener: () => void) => () => void
  signedOut: () => void
}

/** The one event stream of this tab. */
export function useLive(): Live {
  const [connection, setConnection] = useState<Connection>('connecting')
  const listeners = useRef<Record<Topic, Set<() => void>>>({ history: new Set(), intercept: new Set(), repeater: new Set() })

  useEffect(() => {
    const events = new EventSource('/api/events')
    const tell = (topic: Topic) => listeners.current[topic].forEach((l) => l())
    events.addEventListener('open', () => setConnection('live'))
    events.addEventListener('history', () => tell('history'))
    events.addEventListener('intercept', () => tell('intercept'))
    events.addEventListener('repeater', () => tell('repeater'))
    events.addEventListener('error', () => {
      setConnection((now) => (now === 'signed-out' ? now : 'lost'))
      // The browser does not try again after a refusal; asking for the data finds out why.
      if (events.readyState === EventSource.CLOSED) tell('history')
    })
    return () => events.close()
  }, [])

  const subscribe = useCallback((topic: Topic, listener: () => void) => {
    const set = listeners.current[topic]
    set.add(listener)
    return () => void set.delete(listener)
  }, [])
  const signedOut = useCallback(() => setConnection('signed-out'), [])
  return { connection, subscribe, signedOut }
}

/** What {@code load} gives, asked for again whenever the server says the topic changed. {@code load} has to be memoised. */
export function useLiveData<T>({ subscribe, signedOut }: Live, topic: Topic, load: (signal: AbortSignal) => Promise<T>, initial: T) {
  const [data, setData] = useState(initial)
  const [problem, setProblem] = useState('')

  useEffect(() => {
    const abort = new AbortController()
    let running = false
    let again = false
    // One request at a time: changes that arrive during one are covered by a single request after it.
    const reload = async () => {
      if (running) {
        again = true
        return
      }
      running = true
      try {
        do {
          again = false
          const next = await load(abort.signal)
          if (abort.signal.aborted) return
          setData(next)
          setProblem('')
        } while (again)
      } catch (e) {
        if (abort.signal.aborted) return
        if (e instanceof ApiError && e.status === 401) signedOut()
        else if (e instanceof ApiError) setProblem(e.message)
        // Anything else is a lost connection, which the event stream reports.
      } finally {
        running = false
      }
    }
    void reload()
    const unsubscribe = subscribe(topic, () => void reload())
    return () => {
      unsubscribe()
      abort.abort()
    }
  }, [subscribe, signedOut, topic, load])

  return { data, problem }
}

/** For what a click starts: the last thing that went wrong, cleared by the next click. */
export function useAction(): [string, (action: Promise<unknown>) => void] {
  const [failure, setFailure] = useState('')
  const act = useCallback((action: Promise<unknown>) => {
    setFailure('')
    action.catch((e: Error) => setFailure(e.message))
  }, [])
  return [failure, act]
}
