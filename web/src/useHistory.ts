import { useEffect, useRef, useState } from 'react'
import { ApiError, getHistory, type Filter, type History } from './api'

export type Connection = 'connecting' | 'live' | 'lost' | 'signed-out'

const EMPTY: History = { total: 0, matched: 0, entries: [] }

/** The newest matching rows, asked for again whenever the server says the history changed. */
export function useHistory(filter: Filter, limit: number) {
  const [history, setHistory] = useState(EMPTY)
  const [connection, setConnection] = useState<Connection>('connecting')
  const [problem, setProblem] = useState('')
  const reload = useRef(() => {})

  useEffect(() => {
    const abort = new AbortController()
    let running = false
    let again = false
    // One request at a time: changes that arrive during one are covered by a single request after it.
    const load = async () => {
      if (running) {
        again = true
        return
      }
      running = true
      try {
        do {
          again = false
          const next = await getHistory(filter, limit, abort.signal)
          if (abort.signal.aborted) return
          setHistory(next)
          setProblem('')
        } while (again)
      } catch (e) {
        if (abort.signal.aborted) return
        if (e instanceof ApiError && e.status === 401) setConnection('signed-out')
        else if (e instanceof ApiError) setProblem(e.message)
        // Anything else is a lost connection, which the event stream reports.
      } finally {
        running = false
      }
    }
    reload.current = () => void load()
    void load()
    return () => abort.abort()
  }, [filter, limit])

  useEffect(() => {
    const events = new EventSource('/api/events')
    events.addEventListener('open', () => setConnection('live'))
    events.addEventListener('history', () => reload.current())
    events.addEventListener('error', () => {
      setConnection((now) => (now === 'signed-out' ? now : 'lost'))
      // The browser does not try again after a refusal; asking for the rows finds out why.
      if (events.readyState === EventSource.CLOSED) reload.current()
    })
    return () => events.close()
  }, [])

  return { history, connection, problem }
}
