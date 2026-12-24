import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { App } from './App'
import { signInFromAddress, watchForLinks } from './session'
import './styles.css'
import { applyTheme } from './theme'

applyTheme()
watchForLinks()
await signInFromAddress()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
