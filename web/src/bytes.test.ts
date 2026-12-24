import assert from 'node:assert/strict'
import { test } from 'node:test'
import { fromBase64, hexOf, textOf, toBase64, utf8 } from './bytes.ts'

test('every byte survives Base64, however many there are', () => {
  const all = Uint8Array.from({ length: 20_000 }, (_, i) => i % 256)
  assert.deepEqual(fromBase64(toBase64(all)), all)
})

test('text is read as UTF-8 when it is, and byte by byte when it is not', () => {
  assert.equal(textOf(utf8('caf\u00e9 \u{1f600}')), 'caf\u00e9 \u{1f600}')
  assert.equal(textOf(Uint8Array.of(0xff, 0x41)), '\u00ffA')
})

test('a hex row has its place, its bytes and what can be printed', () => {
  assert.equal(hexOf(utf8('0123456789abcdef\n')).split('\n')[1], `00000010  0a${' '.repeat(45)}  .`)
})
