import assert from 'node:assert/strict'
import { test } from 'node:test'
import { addressOf, placeOf, PROXY_VIEWS, TOOLS } from './tools.ts'

test('every tool and every part of Proxy has an address that leads back to it', () => {
  for (const tool of TOOLS) assert.equal(placeOf(addressOf({ tool, proxyView: 'Intercept' })).tool, tool)
  for (const proxyView of PROXY_VIEWS) assert.deepEqual(placeOf(addressOf({ tool: 'Proxy', proxyView })), { tool: 'Proxy', proxyView })
})

test('an unknown address leads to the start, and leaving Proxy keeps its open part', () => {
  assert.equal(placeOf('#nonsense').tool, 'Proxy')
  assert.equal(placeOf('#repeater', { tool: 'Proxy', proxyView: 'Intercept' }).proxyView, 'Intercept')
})
