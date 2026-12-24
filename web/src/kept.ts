import { useCallback, useState } from 'react'

/** A choice about how a page looks, kept in this browser. */
export function useKept<T extends string>(key: string, choices: readonly T[], initial: T): [T, (to: T) => void] {
  const [value, setValue] = useState<T>(() => choices.find((c) => c === localStorage.getItem(key)) ?? initial)
  const change = useCallback(
    (to: T) => {
      localStorage.setItem(key, to)
      setValue(to)
    },
    [key],
  )
  return [value, change]
}
