import { useSyncExternalStore } from 'react'

export interface Item {
  id: number
  label: string
  bytes: Uint8Array
}

// Here and not in a page, since any page can send to the Comparer. It is gone on a reload, as the desktop's is on a restart.
let items: readonly Item[] = []
let lastId = 0
const listeners = new Set<() => void>()

function change(to: readonly Item[]) {
  items = to
  for (const listener of listeners) listener()
}

export const sendToComparer = (label: string, bytes: Uint8Array): void => change([...items, { id: ++lastId, label, bytes }])
export const removeFromComparer = (id: number): void => change(items.filter((i) => i.id !== id))
export const clearComparer = (): void => change([])

export function useComparerItems(): readonly Item[] {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => items,
  )
}
