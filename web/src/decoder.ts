import { useSyncExternalStore } from 'react'

// Here and not in the page, since the history can send to the Decoder.
let text = ''
const listeners = new Set<() => void>()

export function setDecoderText(to: string): void {
  text = to
  for (const listener of listeners) listener()
}

export function useDecoderText(): string {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => text,
  )
}
