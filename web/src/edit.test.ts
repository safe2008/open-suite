import assert from 'node:assert/strict'
import { test } from 'node:test'
import { MARK, parts, retype, toBytes, toEditable } from './edit.ts'

const bytes = (s: string) => new Uint8Array(Buffer.from(s, 'latin1'))
const latin1 = (b: Uint8Array) => Buffer.from(b).toString('latin1')

function edit(message: string, change: (shown: string) => string): string {
  const e = toEditable(bytes(message))
  assert.ok(!e.text.includes('\r'), 'a text box holds no carriage returns')
  return latin1(toBytes(e, change(e.text)))
}

test('a message that was not edited keeps every byte', () => {
  const all = String.fromCharCode(...Array.from({ length: 256 }, (_, i) => i))
  for (const m of ['GET / HTTP/1.1\r\nHost: a\r\n\r\n', 'A\nB\r\nC\rD\r\r\n\n', `POST / HTTP/1.1\r\n\r\n${all}`, '\xef\xbb\xbfbom', '']) {
    assert.equal(edit(m, (t) => t), m)
  }
})

test('a header typed in ends as the headers do', () => {
  assert.equal(
    edit('GET / HTTP/1.1\r\nHost: a\r\n\r\n', (t) => t.replace('Host: a\n', 'Host: a\nX-New: 1\n')),
    'GET / HTTP/1.1\r\nHost: a\r\nX-New: 1\r\n\r\n',
  )
})

test('a body line ends as the body does, and mixed endings elsewhere stay', () => {
  const head = 'POST / HTTP/1.1\r\nHost: a\r\n\r\n'
  assert.equal(edit(`${head}one\ntwo\n`, (t) => t.replace('two', 'two\nthree')), `${head}one\ntwo\nthree\n`)
  assert.equal(edit(`${head}one\r\ntwo\r\n`, (t) => t.replace('two', 'two\nthree')), `${head}one\r\ntwo\r\nthree\r\n`)
  assert.equal(edit(`${head}a\nb\r\nc\n`, (t) => t.replace('Host: a', 'Host: b')), `${head.replace('Host: a', 'Host: b')}a\nb\r\nc\n`)
})

test('a body added to a message without one leaves the headers alone', () => {
  assert.equal(edit('POST / HTTP/1.1\r\nHost: a\r\n\r\n', (t) => `${t}x=1\ny=2`), 'POST / HTTP/1.1\r\nHost: a\r\n\r\nx=1\ny=2')
})

test('everything can be replaced or removed', () => {
  assert.equal(edit('GET / HTTP/1.1\r\nHost: a\r\n\r\n', () => 'GET /b HTTP/1.1\nHost: b\n\n'), 'GET /b HTTP/1.1\r\nHost: b\r\n\r\n')
  assert.equal(edit('GET / HTTP/1.1\r\n\r\n', () => ''), '')
})

test('binary bytes survive an edit beside them', () => {
  assert.equal(edit('POST /a HTTP/1.1\r\n\r\n\xff\x00\x80\r\n', (t) => t.replace('/a', '/b')), 'POST /b HTTP/1.1\r\n\r\n\xff\x00\x80\r\n')
  const e = toEditable(bytes('\xff'))
  assert.throws(() => toBytes(e, 'é€'), /cannot go into this message/)
})

test('text outside ASCII is sent as UTF-8', () => {
  const e = toEditable(new TextEncoder().encode('q=สวัสดี'))
  assert.equal(new TextDecoder().decode(toBytes(e, `${e.text}!`)), 'q=สวัสดี!')
})

test('two edits made one after the other leave what is between them alone', () => {
  let e = toEditable(bytes('GET /a HTTP/1.1\r\nA: 1\nB: 2\r\nC: 3\r\n\r\nend'))
  e = retype(e, e.text.replace('/a', '/b'))
  e = retype(e, e.text.replace('end', 'END'))
  assert.equal(latin1(toBytes(e, e.text)), 'GET /b HTTP/1.1\r\nA: 1\nB: 2\r\nC: 3\r\n\r\nEND')
})

test('a marked request comes apart at its marks, and together again unchanged', () => {
  for (const [body, latin1] of [['a\nb\r\n', false], ['\xff\n', true]] as const) {
    const bytes = Uint8Array.from(`POST /1 HTTP/1.1\r\nHost: a\r\n\r\n${body}`, (c) => c.charCodeAt(0))
    const shown = toEditable(bytes)
    assert.equal(shown.utf8, !latin1)
    const pieces = parts(retype(shown, `${shown.text.slice(0, 6)}${MARK}1${MARK}${shown.text.slice(7)}`))
    assert.equal(pieces.length, 3)
    assert.deepEqual(Uint8Array.from(pieces.flatMap((p) => [...p])), bytes)
  }
})
