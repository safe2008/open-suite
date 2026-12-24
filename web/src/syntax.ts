/** Colouring and laying out HTTP messages. What is read here came from somebody else's server, so each pass is linear. */

export type Kind = 'name' | 'value' | 'tag'
export interface Token {
  text: string
  kind?: Kind
}
export type Line = Token[]

/** Past either of these a message is shown as it is: a page with this many coloured pieces is too slow to type in. */
const MOST_CHARACTERS = 200_000
const MOST_LINES = 8000
const DEEPEST = 40
const VOID = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'source', 'track', 'wbr'])

/** One line without colours when the message is too large for them. */
export function plain(text: string): Line[] {
  return tooLarge(text) ? [[{ text }]] : text.split('\n').map((line) => [{ text: line }])
}

/** The message as it is, in colour. */
export function colour(text: string): Line[] {
  if (tooLarge(text)) return plain(text)
  const { head, body } = split(text)
  if (body === null) return headLines(head)
  const kind = kindOf(head, body)
  const tokens = kind === 'json' ? jsonTokens(body) : kind === 'markup' ? pieces(body).flatMap(markupTokens) : kind === 'form' ? pairs(body, '&') : [{ text: body }]
  return [...headLines(head), ...lines(tokens)]
}

/** The message in colour with its body laid out, one element or member to a line. */
export function pretty(text: string): Line[] {
  if (tooLarge(text)) return plain(text)
  const { head, body } = split(text)
  const kind = body ? kindOf(head, body) : 'other'
  if (body && kind === 'json' && isJson(body)) return [...headLines(head), ...lines(jsonTokens(layJson(body)))]
  if (body && kind === 'markup') return [...headLines(head), ...layMarkup(body)]
  return colour(text)
}

/** The body of a response that is a page, or null when it is something else. */
export function pageOf(text: string): string | null {
  const { head, body } = split(text)
  return body && kindOf(head, body) === 'markup' ? body : null
}

function tooLarge(text: string): boolean {
  if (text.length > MOST_CHARACTERS) return true
  let count = 0
  for (let at = text.indexOf('\n'); at >= 0; at = text.indexOf('\n', at + 1)) if (++count > MOST_LINES) return true
  return false
}

/** The head keeps the blank line that ends it. Without that line there is no body, not even an empty one. */
function split(text: string): { head: string; body: string | null } {
  const blank = text.indexOf('\n\n')
  return blank < 0 ? { head: text, body: null } : { head: text.slice(0, blank + 1), body: text.slice(blank + 2) }
}

function kindOf(head: string, body: string): 'json' | 'markup' | 'form' | 'other' {
  const type = /^content-type:(.*)$/im.exec(head)?.[1].toLowerCase() ?? ''
  if (type.includes('json')) return 'json'
  if (/html|xml/.test(type)) return 'markup'
  if (type.includes('x-www-form-urlencoded')) return 'form'
  if (type) return 'other'
  const first = body.trimStart()[0]
  return first === '<' ? 'markup' : first === '{' || first === '[' ? 'json' : 'other'
}

function headLines(head: string): Line[] {
  return head.split('\n').map((line, i) => {
    if (i === 0) {
      const query = line.indexOf('?')
      if (query < 0 || line.startsWith('HTTP/')) return [{ text: line }]
      const end = line.indexOf(' ', query)
      const stop = end < 0 ? line.length : end
      return [{ text: line.slice(0, query + 1) }, ...pairs(line.slice(query + 1, stop), '&'), { text: line.slice(stop) }]
    }
    const colon = line.indexOf(':')
    if (colon <= 0) return [{ text: line }]
    const [name, value] = [line.slice(0, colon), line.slice(colon + 1)]
    return [{ text: name, kind: 'name' }, { text: ':' }, ...(name.toLowerCase() === 'cookie' ? pairs(value, ';') : [{ text: value }])]
  })
}

/** Names and values, as in a query, a form and a Cookie header. */
function pairs(text: string, separator: string): Token[] {
  return text.split(separator).flatMap((pair, i): Token[] => {
    const equals = pair.indexOf('=')
    const before = i > 0 ? [{ text: separator }] : []
    if (equals < 0) return [...before, { text: pair, kind: 'name' }]
    return [...before, { text: pair.slice(0, equals), kind: 'name' }, { text: '=' }, { text: pair.slice(equals + 1), kind: 'value' }]
  })
}

/** Tokens cut at their line ends, with neighbours of one kind joined. */
function lines(tokens: Token[]): Line[] {
  const all: Line[] = [[]]
  for (const { text, kind } of tokens) {
    text.split('\n').forEach((part, i) => {
      if (i > 0) all.push([])
      if (!part) return
      const line = all[all.length - 1]
      const last = line.at(-1)
      if (last && last.kind === kind) last.text += part
      else line.push({ text: part, kind })
    })
  }
  return all
}

// Every character is in some token, whatever the text is, since it is also coloured while half typed.
const JSON_PARTS = /"[^"\\\n]*(?:\\.[^"\\\n]*)*"?|\s+|[{}[\],:]|[^\s"{}[\],:]+/g

function jsonTokens(text: string): Token[] {
  const parts = text.match(JSON_PARTS) ?? []
  return parts.map((part, i) => {
    if (part[0] !== '"') return /^[\s{}[\],:]/.test(part) ? { text: part } : { text: part, kind: 'tag' }
    const next = parts[i + 1]?.trim() ? parts[i + 1] : parts[i + 2]
    return { text: part, kind: next === ':' ? 'name' : 'value' }
  })
}

function isJson(text: string): boolean {
  try {
    JSON.parse(text)
    return true
  } catch {
    return false
  }
}

/** Laid out from its own characters: parsing and writing it again would round long numbers and lose repeated names. */
function layJson(text: string): string {
  const parts = (text.match(JSON_PARTS) ?? []).filter((part) => part.trim())
  let depth = 0
  let out = ''
  const newLine = () => (out += '\n' + '  '.repeat(Math.min(depth, DEEPEST)))
  parts.forEach((part, i) => {
    const opened = parts[i - 1] === '{' || parts[i - 1] === '['
    if (part === '}' || part === ']') {
      depth--
      if (!opened) newLine()
    } else if (opened || parts[i - 1] === ',') newLine()
    out += part
    if (part === '{' || part === '[') depth++
    if (part === ':') out += ' '
  })
  return out
}

interface Piece {
  type: 'open' | 'close' | 'single' | 'text'
  text: string
  /** Of an element, in small letters. */
  name: string
}

/** Markup cut into tags and what is between them. Joined again they are the same text. */
function pieces(text: string): Piece[] {
  const all: Piece[] = []
  const lower = text.toLowerCase()
  let at = 0
  const take = (type: Piece['type'], end: number, name = '') => {
    if (end > at) all.push({ type, text: text.slice(at, end), name })
    at = end
  }
  while (at < text.length) {
    const open = text.indexOf('<', at)
    take('text', open < 0 ? text.length : open)
    if (open < 0) break
    if (text.startsWith('<!--', at)) {
      const end = text.indexOf('-->', at + 4)
      take('single', end < 0 ? text.length : end + 3)
      continue
    }
    if (!/[a-z/!?]/.test(lower[at + 1] ?? '')) {
      take('text', at + 1)
      continue
    }
    const end = tagEnd(text, at)
    const name = /^<\/?([^\s/>]*)/.exec(lower.slice(at, Math.min(end, at + 100)))?.[1] ?? ''
    const closed = text[end - 2] === '/' || VOID.has(name) || /[!?]/.test(text[at + 1])
    const type = text[at + 1] === '/' ? 'close' : closed ? 'single' : 'open'
    take(type, end, name)
    if (type === 'open' && (name === 'script' || name === 'style')) {
      const close = lower.indexOf(`</${name}`, at)
      take('text', close < 0 ? text.length : close, name)
    }
  }
  return all
}

/** Where the tag ends. A > in quotes is not its end. */
function tagEnd(text: string, from: number): number {
  let quote = ''
  for (let i = from + 1; i < text.length; i++) {
    const c = text[i]
    if (quote) {
      if (c === quote) quote = ''
    } else if ((c === '"' || c === "'") && text[i - 1] === '=') quote = c
    else if (c === '>') return i + 1
  }
  return text.length
}

const ATTRIBUTE_PARTS = /"[^"]*"?|'[^']*'?|[\s=>/]+|[^\s=>/"']+/g

function markupTokens({ type, text, name }: Piece): Token[] {
  if (type === 'text' || !name) return [{ text }]
  const start = text[1] === '/' ? 2 : 1
  const nameEnd = start + name.length
  let assigned = false
  const rest = (text.slice(nameEnd).match(ATTRIBUTE_PARTS) ?? []).map((part): Token => {
    if (/^[\s=>/]/.test(part)) {
      assigned = part.includes('=')
      return { text: part }
    }
    const value = assigned || /^["']/.test(part)
    return { text: part, kind: value ? 'value' : 'name' }
  })
  return [{ text: text.slice(0, start) }, { text: text.slice(start, nameEnd), kind: 'tag' }, ...rest]
}

function layMarkup(body: string): Line[] {
  const open: string[] = []
  const all: Line[] = []
  for (const piece of pieces(body)) {
    if (piece.type === 'close') {
      const at = open.lastIndexOf(piece.name)
      if (at >= 0) open.length = at
    }
    const indent = '  '.repeat(open.length)
    if (piece.type === 'text') {
      // Scripts and styles keep their own indents.
      for (const line of piece.text.split('\n')) if (line.trim()) all.push([{ text: indent + (piece.name ? line.trimEnd() : line.trim()) }])
    } else {
      const [first, ...others] = lines(markupTokens(piece))
      all.push([{ text: indent }, ...first], ...others)
    }
    if (piece.type === 'open' && open.length < DEEPEST) open.push(piece.name)
  }
  return all
}
