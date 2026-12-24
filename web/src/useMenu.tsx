import { useCallback, useState, type ReactNode } from 'react'
import { getTasks } from './api'
import { copyText } from './clipboard'
import { ContextMenu, type Point } from './ContextMenu'
import type { Item } from './MenuBar'
import { NewScan } from './NewScan'
import type { Go } from './tools'

interface Shown {
  heading: string
  groups: Item[][]
  at: Point
}

export interface MenuTools {
  open: (menu: Shown) => void
  /** Do something, and say so when it is done or why it was not. */
  act: (action: Promise<unknown>, done?: string) => void
  /** Copy text, and say how many lines there were. */
  copy: (text: string | Promise<string>, what: string) => void
  /** Open the form for a new scan with these addresses. */
  scan: (addresses: string[]) => void
}

/** A right-click menu, what it says of what was chosen in it, and the form for a scan. */
export function useMenu(go: Go): [MenuTools, ReactNode] {
  const [menu, setMenu] = useState<Shown | null>(null)
  const [said, setSaid] = useState<{ text: string; wrong: boolean } | null>(null)
  const [scan, setScan] = useState<{ missing: string; addresses: string } | null>(null)

  const act = useCallback((action: Promise<unknown>, done = '') => {
    setSaid(null)
    action.then(
      () => done && setSaid({ text: done, wrong: false }),
      (e: unknown) => setSaid({ text: e instanceof Error ? e.message : 'This did not work.', wrong: true }),
    )
  }, [])

  const copy = (text: string | Promise<string>, what: string) => {
    setSaid(null)
    const copying = async () => {
      const writing = copyText(text)
      const whole = await text
      await writing
      return whole
    }
    copying().then(
      (whole) => setSaid({ text: whole ? `Copied ${what}: ${whole.split('\n').length.toLocaleString()}.` : `There are no ${what} here.`, wrong: false }),
      (e: unknown) => setSaid({ text: e instanceof Error ? e.message : 'This could not be copied.', wrong: true }),
    )
  }

  const newScan = async (addresses: string[]) => setScan({ missing: (await getTasks()).missing, addresses: addresses.join('\n') })

  return [
    { open: setMenu, act, copy, scan: (addresses) => act(newScan(addresses)) },
    <>
      {said && (
        <p className={said.wrong ? 'note' : 'note done'} role={said.wrong ? 'alert' : 'status'}>
          {said.text}
        </p>
      )}
      {menu && <ContextMenu {...menu} onClose={() => setMenu(null)} />}
      {scan && (
        <NewScan
          {...scan}
          onClose={() => setScan(null)}
          onStarted={() => {
            setScan(null)
            go('Dashboard')
          }}
        />
      )}
    </>,
  ]
}
