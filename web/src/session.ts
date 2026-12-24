const KEY = 'key'
const LINK = '#login='

/** What shows that this browser is signed in. Every tab of it has the same one; another port or site cannot read it. */
export function sessionKey(): string {
  return localStorage.getItem(KEY) ?? ''
}

/** When the page was opened by a sign-in link, use the link up. The link is taken out of the address either way. */
export async function signInFromAddress(): Promise<void> {
  if (!location.hash.startsWith(LINK)) return
  const token = location.hash.slice(LINK.length)
  history.replaceState(null, '', location.pathname)
  const response = await fetch('/api/login', { method: 'POST', body: token }).catch(() => null)
  if (response?.ok) localStorage.setItem(KEY, ((await response.json()) as { key: string }).key)
}

/** A link opened in a tab that already shows the Web App changes only the address. */
export function watchForLinks(): void {
  window.addEventListener('hashchange', () => {
    if (location.hash.startsWith(LINK)) location.reload()
  })
}
