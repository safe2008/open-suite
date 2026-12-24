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

export const Funnel = () => (
  <Icon>
    <path d="M3 4h14l-5.4 6.4V16l-3.2-1.6v-4z" />
  </Icon>
)

export const Pause = () => (
  <Icon>
    <circle cx="10" cy="10" r="7.5" />
    <path d="M8 7v6M12 7v6" />
  </Icon>
)

export const Resume = () => (
  <Icon>
    <circle cx="10" cy="10" r="7.5" />
    <path d="M8.2 6.8l5 3.2-5 3.2z" />
  </Icon>
)

export const Help = () => (
  <Icon>
    <circle cx="10" cy="10" r="7.5" />
    <path d="M7.8 8a2.2 2.2 0 1 1 3.2 2c-.7.4-1 .8-1 1.6M10 13.8v.1" />
  </Icon>
)

export const More = () => (
  <Icon>
    <path d="M10 4.5v.1M10 10v.1M10 15.4v.1" strokeWidth="2.6" />
  </Icon>
)

export const Scan = () => (
  <Icon>
    <path d="M3.5 9.6L15.5 3.8v12.4zM7.6 10.6l2-1.6 1.6 2 2-2.4" />
  </Icon>
)

export const Warning = () => (
  <Icon>
    <path d="M10 3.2l7.4 13H2.6zM10 8v4M10 14v.1" />
  </Icon>
)

export const Clock = () => (
  <Icon>
    <circle cx="10" cy="10" r="7.5" />
    <path d="M10 5.6V10l2.8 1.8" />
  </Icon>
)

export const Columns = () => (
  <Icon>
    <path d="M4 5h4.6v10H4zM11.4 5H16v10h-4.6z" fill="currentColor" stroke="none" />
  </Icon>
)

export const Rows = () => (
  <Icon>
    <path d="M4 5h12v4H4zM4 11h12v4H4z" fill="currentColor" stroke="none" />
  </Icon>
)

export const Cross = () => (
  <Icon>
    <path d="M5 5l10 10M15 5L5 15" />
  </Icon>
)
