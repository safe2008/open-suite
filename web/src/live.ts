import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react'
import { ApiError } from './api'
import { listen, TOPICS, type Connection, type Topic } from './events'

export interface Live {
  connection: Connection
  subscribe: (topic: Topic, listener: () => void) => () => void
  signedOut: () => void
}

/** What this tab hears of the server's events. */
export function useLive(): Live {
  const [connection, setConnection] = useState<Connection>('connecting')
  const listeners = useRef(new Map<Topic, Set<() => void>>(TOPICS.map((t) => [t, new Set()])))

  useEffect(
    () => listen({ onChanged: (topic) => listeners.current.get(topic)?.forEach((l) => l()), onConnection: setConnection }),
    [],
  )

  const subscribe = useCallback((topic: Topic, listener: () => void) => {
    const set = listeners.current.get(topic)!
    set.add(listener)
    return () => void set.delete(listener)
  }, [])
  const signedOut = useCallback(() => setConnection('signed-out'), [])
  return { connection, subscribe, signedOut }
}

/** Whether the page something is on can be seen. What cannot be seen asks for nothing until it can. */
export const Shown = createContext(true)

/** What {@code load} gives, asked for again whenever the server says the topic changed. {@code load} has to be memoised. */
export function useLiveData<T>({ subscribe, signedOut }: Live, topic: Topic, load: (signal: AbortSignal) => Promise<T>, initial: T) {
  const [data, setData] = useState(initial)
  const [problem, setProblem] = useState('')
  const shown = useContext(Shown)

  useEffect(() => {
    if (!shown) return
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
  }, [subscribe, signedOut, topic, load, shown])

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
