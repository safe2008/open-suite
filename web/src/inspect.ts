/** What the Inspector lists of a message, and where each value is in its text so that it can be changed there. */

export interface Part {
  name: string
  value: string
  start: number
  end: number
}

export interface RequestParts {
  attributes: Part[]
  query: Part[]
  body: Part[]
  cookies: Part[]
  headers: Part[]
}

export function inspectRequest(text: string): RequestParts {
  const { first, headers, bodyAt } = headOf(text)
  const attributes: Part[] = []
  let query: Part[] = []
  const line = /^(\S+) +(\S+)/.exec(first)
  if (line) {
    const [whole, method, target] = line
    const at = whole.length - target.length
    const mark = target.indexOf('?')
    const pathEnd = mark < 0 ? target.length : mark
    attributes.push({ name: 'Method', value: method, start: 0, end: method.length })
    attributes.push({ name: 'Path', value: target.slice(0, pathEnd), start: at, end: at + pathEnd })
    if (mark >= 0) query = pairs(target.slice(mark + 1), '&', at + mark + 1)
  }
  const form = headers.some((h) => h.name.toLowerCase() === 'content-type' && h.value.toLowerCase().includes('x-www-form-urlencoded'))
  return {
    attributes,
    query,
    body: form ? pairs(text.slice(bodyAt), '&', bodyAt) : [],
    cookies: headers.filter((h) => h.name.toLowerCase() === 'cookie').flatMap((h) => pairs(h.value, ';', h.start)),
    headers,
  }
}

export const inspectResponse = (text: string): Part[] => headOf(text).headers

/** The text with another value in the place of that one. */
export const withValue = (text: string, { start, end }: Part, value: string): string => text.slice(0, start) + value + text.slice(end)

/** What an encoded value says, or null when that is no different. */
export function decoded(value: string): string | null {
  if (!/[%+]/.test(value)) return null
  try {
    const plain = decodeURIComponent(value.replaceAll('+', ' '))
    return plain === value ? null : plain
  } catch {
    return null
  }
}

function headOf(text: string): { first: string; headers: Part[]; bodyAt: number } {
  const blank = text.indexOf('\n\n')
  const [first, ...rest] = text.slice(0, blank < 0 ? text.length : blank).split('\n')
  let at = first.length + 1
  const headers: Part[] = []
  for (const line of rest) {
    const colon = line.indexOf(':')
    if (colon > 0) headers.push(trimmed(line.slice(0, colon), line.slice(colon + 1), at + colon + 1))
    at += line.length + 1
  }
  return { first, headers, bodyAt: blank < 0 ? text.length : blank + 2 }
}

function pairs(text: string, separator: string, from: number): Part[] {
  const found: Part[] = []
  let at = from
  for (const pair of text.split(separator)) {
    const equals = pair.indexOf('=')
    // A name alone has no value to change, only a place after it.
    if (pair.trim()) found.push(equals < 0 ? { name: pair.trim(), value: '', start: at + pair.length, end: at + pair.length } : trimmed(pair.slice(0, equals).trim(), pair.slice(equals + 1), at + equals + 1))
    at += pair.length + separator.length
  }
  return found
}

function trimmed(name: string, raw: string, at: number): Part {
  const value = raw.trim()
  const start = value ? at + raw.indexOf(value) : at + raw.length
  return { name, value, start, end: start + value.length }
}
