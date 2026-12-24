import { useState } from 'react'

interface CommitInputProps {
  label: string
  value: string
  className: string
  placeholder?: string
  /** The id of what to suggest. */
  list?: string
  onCommit: (text: string) => void
}

/** A text box that says what was typed when it is left or Enter is pressed. */
export function CommitInput({ label, value, className, placeholder, list, onCommit }: CommitInputProps) {
  const [draft, setDraft] = useState<string | null>(null)
  const commit = () => {
    if (draft !== null && draft.trim() !== value) onCommit(draft.trim())
    setDraft(null)
  }
  return (
    <input
      type="text"
      className={className}
      aria-label={label}
      placeholder={placeholder}
      list={list}
      spellCheck={false}
      value={draft ?? value}
      onChange={(e) => setDraft(e.target.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === 'Enter') commit()
        if (e.key === 'Escape') setDraft(null)
      }}
    />
  )
}
