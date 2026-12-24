import { useState } from 'react'
import { copyText } from './clipboard'

interface Props {
  /** A function is asked for the text on the click. "Copied" is said until this is another one, so memoise it. */
  text: string | (() => Promise<string>)
  label?: string
}

export function Copy({ text, label = 'Copy' }: Props) {
  const [last, setLast] = useState<{ text: Props['text']; ok: boolean } | null>(null)
  const copy = () => {
    copyText(typeof text === 'string' ? text : text()).then(
      () => setLast({ text, ok: true }),
      () => setLast({ text, ok: false }),
    )
  }
  return (
    <button type="button" onClick={copy}>
      {last?.text !== text ? label : last.ok ? 'Copied' : 'Could not copy'}
    </button>
  )
}
