import type { ReactNode } from 'react'

function Icon({ children }: { children: ReactNode }) {
  return (
    <svg viewBox="0 0 20 20" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {children}
    </svg>
  )
}

export const Globe = () => (
  <Icon>
    <circle cx="10" cy="10" r="7.5" />
    <ellipse cx="10" cy="10" rx="3.4" ry="7.5" />
    <path d="M2.5 10h15M3.8 6h12.4M3.8 14h12.4" />
  </Icon>
)

export const Terminal = () => (
  <Icon>
    <path d="M3 5l6 5-6 5M11 15.5h6" />
  </Icon>
)

export const Gear = () => (
  <Icon>
    <circle cx="10" cy="10" r="2.6" />
    <circle cx="10" cy="10" r="5.6" />
    <path d="M10 2v2.4M10 15.6V18M2 10h2.4M15.6 10H18M4.3 4.3L6 6M14 14l1.7 1.7M15.7 4.3L14 6M6 14l-1.7 1.7" />
  </Icon>
)

export const Cross = () => (
  <Icon>
    <path d="M5 5l10 10M15 5L5 15" />
  </Icon>
)
