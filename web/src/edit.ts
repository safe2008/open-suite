/**
 * Editing a captured message without changing what was not edited. A text box turns every line ending into a bare
 * newline and cannot hold bytes that are not text, and in an HTTP message both matter.
 */

export interface Editable {
  /** What the text box shows: the message with every line ending as a bare newline. */
  text: string
  /** The message as text with its own line endings. */
  original: string
  /** Whether it is UTF-8. If not, each character stands for one byte. */
  utf8: boolean
}

const ENDING = /\r\n|\r|\n/g

export function toEditable(bytes: Uint8Array): Editable {
  let original: string
  let utf8 = true
  try {
    original = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes)
  } catch {
    utf8 = false
    original = ''
    for (let i = 0; i < bytes.length; i += 8192) original += String.fromCharCode(...bytes.subarray(i, i + 8192))
  }
  return { text: original.replace(ENDING, '\n'), original, utf8 }
}

/**
 * The message after the text box changed. Following each change as it is made keeps the line endings of everything
 * between two edits too, which comparing only the first and the last text cannot.
 */
export function retype(from: Editable, text: string): Editable {
  return { text, original: restoreEndings(from, text), utf8: from.utf8 }
}

/** The bytes to send for an edited text. Throws when the text has a character the message cannot hold. */
export function toBytes(from: Editable, edited: string): Uint8Array<ArrayBuffer> {
  return encode(restoreEndings(from, edited), from.utf8)
}

function encode(message: string, utf8: boolean): Uint8Array<ArrayBuffer> {
  if (utf8) return new TextEncoder().encode(message)
  const bytes = new Uint8Array(message.length)
  for (let i = 0; i < message.length; i++) {
    const code = message.charCodeAt(i)
    if (code > 255) throw new Error(`"${message[i]}" cannot go into this message, which is not UTF-8 text.`)
    bytes[i] = code
  }
  return bytes
}

/**
 * Everything before the first change and after the last keeps the line endings it had. Lines typed in between end as
 * the headers or the body around them do.
 */
function restoreEndings({ text, original }: Editable, edited: string): string {
  const most = Math.min(text.length, edited.length)
  let start = 0
  while (start < most && text[start] === edited[start]) start++
  let end = 0
  while (end < most - start && text[text.length - 1 - end] === edited[edited.length - 1 - end]) end++

  const at = originalOffsets(original)
  const typed = edited.slice(start, edited.length - end)
  const blank = edited.indexOf('\n\n')
  const headLength = blank < 0 ? edited.length : blank + 2
  const head = Math.max(0, Math.min(typed.length, headLength - start))
  const split = /\r?\n\r?\n/.exec(original)
  const bodyAt = split ? split.index + split[0].length : original.length
  return (
    original.slice(0, at[start]) +
    typed.slice(0, head).replaceAll('\n', usual(original.slice(0, bodyAt), '\r\n')) +
    typed.slice(head).replaceAll('\n', usual(original.slice(bodyAt), '\n')) +
    original.slice(at[text.length - end])
  )
}

/** For each place in the shown text, where that is in the original. */
function originalOffsets(original: string): number[] {
  const at: number[] = []
  for (let i = 0; i < original.length; i++) {
    at.push(i)
    if (original[i] === '\r' && original[i + 1] === '\n') i++
  }
  at.push(original.length)
  return at
}

function usual(part: string, otherwise: string): string {
  const crlf = part.split('\r\n').length - 1
  const lf = part.split('\n').length - 1 - crlf
  return crlf === lf ? otherwise : crlf > lf ? '\r\n' : '\n'
}

/** What is at each end of a payload position. */
export const MARK = '\u00a7'

/** The bytes between the marks: every second part is a position. The marks themselves are never sent. */
export function parts({ original, utf8 }: Editable): Uint8Array[] {
  return original.split(MARK).map((part) => encode(part, utf8))
}
