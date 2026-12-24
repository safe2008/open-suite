import { useState, type ReactNode } from 'react'
import { Shown } from './live'

/**
 * A page, made when it is first shown. After that it is hidden and not removed, so a filter, a place in the list and a
 * half-edited message are there on return.
 */
export function Page({ shown, children }: { shown: boolean; children: ReactNode }) {
  const [made, setMade] = useState(shown)
  if (shown && !made) setMade(true)
  if (!made) return null
  return (
    <Shown value={shown}>
      <div className="page" hidden={!shown}>
        {children}
      </div>
    </Shown>
  )
}
