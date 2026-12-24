import assert from 'node:assert/strict'
import { test } from 'node:test'
import { colour, pageOf, plain, pretty, type Line } from './syntax.ts'

const said = (lines: Line[]) => lines.map((line) => line.map((t) => t.text).join('')).join('\n')
const kinds = (lines: Line[], kind: string) => lines.flat().filter((t) => t.kind === kind).map((t) => t.text)

test('colouring never changes a character, whatever the message is', () => {
  const heads = ['GET /a?b=c&d HTTP/1.1\nHost: x\nCookie: a=b; c\n\n', 'HTTP/1.1 200 OK\nContent-Type: text/html\n\n', 'HTTP/1.1 200 OK\nContent-Type: application/json\n\n', 'POST / HTTP/1.1\nContent-Type: application/x-www-form-urlencoded\n\n']
  const bodies = ['', 'a=b&c', '<p class="a>b" id=c>x</p>\n<!-- <b> --><br/>', '<script>if (a < b) "</p>"</script >', '<a href="', '<!--', '< 3 </', '<!doctype html><P>', '{"a": [1, "b\\"c"], "d', '"\\', '\n\n{}', '</>']
  for (const head of heads) for (const body of bodies) assert.equal(said(colour(head + body)), head + body)
  assert.equal(said(colour('')), '')
  assert.equal(said(colour('no head')), 'no head')
})

test('names and values are told apart', () => {
  const lines = colour('GET /a?q=1 HTTP/1.1\nCookie: s=2; t=3\n\n')
  assert.deepEqual(kinds(lines, 'value'), ['1', '2', '3'])
  const page = colour('HTTP/1.1 200 OK\nContent-Type: text/html\n\n<a href="/x" hidden>y</a>')
  assert.deepEqual(kinds(page, 'tag'), ['a', 'a'])
  assert.deepEqual(kinds(page, 'value'), ['"/x"'])
  assert.deepEqual(kinds(page, 'name'), ['Content-Type', 'href', 'hidden'])
})

test('JSON is laid out without rounding a number or losing a repeated name', () => {
  const head = 'HTTP/1.1 200 OK\nContent-Type: application/json\n\n'
  assert.equal(said(pretty(`${head}{"a":12345678901234567890,"a":[],"b":[1,{"c":"d"}]}`)), `${head}{\n  "a": 12345678901234567890,\n  "a": [],\n  "b": [\n    1,\n    {\n      "c": "d"\n    }\n  ]\n}`)
  assert.equal(said(pretty(`${head}{"a":`)), `${head}{"a":`)
})

test('a page is laid out one element to a line', () => {
  const head = 'HTTP/1.1 200 OK\nContent-Type: text/html\n\n'
  assert.equal(said(pretty(`${head}<head><meta a><title>T</title></head></b><p>x<br>y`)), `${head}<head>\n  <meta a>\n  <title>\n    T\n  </title>\n</head>\n</b>\n<p>\n  x\n  <br>\n  y`)
})

test('only a page can be rendered', () => {
  assert.equal(pageOf('HTTP/1.1 200 OK\nContent-Type: text/html\n\n<p>'), '<p>')
  assert.equal(pageOf('HTTP/1.1 200 OK\nContent-Type: text/plain\n\n<p>'), null)
  assert.equal(pageOf('HTTP/1.1 204 No Content\n\n'), null)
})

test('a hostile message is laid out in good time, and a large one is left alone', () => {
  const head = 'HTTP/1.1 200 OK\nContent-Type: text/html\n\n'
  const started = performance.now()
  for (const piece of ['<a', '<a>', '<!--', '<a b="', '</a', '<', '<script>']) pretty(head + piece.repeat(190_000 / piece.length))
  pretty(`HTTP/1.1 200 OK\nContent-Type: application/json\n\n${'['.repeat(4000)}${']'.repeat(4000)}`)
  assert.ok(performance.now() - started < 5000)
  assert.equal(colour('x\n'.repeat(200_000)).length, 1)
  assert.equal(plain('a\nb').length, 2)
})
