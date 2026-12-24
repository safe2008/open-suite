import assert from 'node:assert/strict'
import { test } from 'node:test'
import { decoded, inspectRequest, inspectResponse, withValue } from './inspect.ts'

const REQUEST = 'POST /a/b?x=1&y=%20z&flag HTTP/1.1\nHost: h:80\nCookie: s=2; t=a=b\nContent-Type: application/x-www-form-urlencoded\n\nu=3&v='

test('a request is taken apart, and every value is where it says it is', () => {
  const parts = inspectRequest(REQUEST)
  const listed = (key: keyof typeof parts) => parts[key].map((p) => [p.name, p.value])
  assert.deepEqual(listed('attributes'), [['Method', 'POST'], ['Path', '/a/b']])
  assert.deepEqual(listed('query'), [['x', '1'], ['y', '%20z'], ['flag', '']])
  assert.deepEqual(listed('cookies'), [['s', '2'], ['t', 'a=b']])
  assert.deepEqual(listed('body'), [['u', '3'], ['v', '']])
  assert.equal(parts.headers.length, 3)
  for (const p of Object.values(parts).flat()) assert.equal(REQUEST.slice(p.start, p.end), p.value)
})

test('changing one value leaves the rest as it was', () => {
  const { cookies, body, headers } = inspectRequest(REQUEST)
  assert.equal(withValue(REQUEST, cookies[0], 'new'), REQUEST.replace('s=2', 's=new'))
  assert.equal(withValue(REQUEST, body[1], '4'), `${REQUEST}4`)
  assert.equal(withValue(REQUEST, headers[0], 'other'), REQUEST.replace('h:80', 'other'))
})

test('a message half typed, a body that is no form and a response are read too', () => {
  assert.deepEqual(inspectRequest('').attributes, [])
  assert.deepEqual(inspectRequest('GET').headers, [])
  assert.deepEqual(inspectRequest('POST / HTTP/1.1\n\na=b').body, [])
  assert.deepEqual(inspectResponse('HTTP/1.1 200 OK\nA: b\nEmpty:\n\nC: d').map((h) => h.name), ['A', 'Empty'])
})

test('an encoded value is decoded only when that says something else', () => {
  assert.equal(decoded('a%20b+c'), 'a b c')
  assert.equal(decoded('abc'), null)
  assert.equal(decoded('%zz'), null)
})
