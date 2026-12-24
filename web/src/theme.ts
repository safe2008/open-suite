import { useCallback, useState } from 'react'

export type Theme = 'dark' | 'light'

const KEY = 'theme'

function saved(): Theme {
  return localStorage.getItem(KEY) === 'light' ? 'light' : 'dark'
}

/** Before anything is drawn, so a light page does not flash dark. */
export function applyTheme(theme: Theme = saved()): void {
  document.documentElement.dataset.theme = theme
}

export function useTheme(): [Theme, (theme: Theme) => void] {
  const [theme, setTheme] = useState(saved)
  const change = useCallback((next: Theme) => {
    localStorage.setItem(KEY, next)
    applyTheme(next)
    setTheme(next)
  }, [])
  return [theme, change]
}
