import assert from 'node:assert/strict'
import { test } from 'node:test'
import { addressOf, placeOf, TOOLS, viewOf, viewsOf } from './tools.ts'

test('every tool and every part of one has an address that leads back to it', () => {
  const { views } = placeOf('')
  for (const tool of TOOLS) {
    assert.equal(placeOf(addressOf({ tool, views })).tool, tool)
    for (const view of viewsOf(tool)) assert.equal(viewOf(placeOf(addressOf({ tool, views: { ...views, [tool]: view } }))), view)
  }
})

test('an unknown address leads to the start, and leaving a tool keeps its open part', () => {
  assert.equal(placeOf('#nonsense').tool, 'Proxy')
  assert.equal(placeOf('#proxy', placeOf('#repeater', placeOf('#proxy/intercept'))).views.Proxy, 'Intercept')
})
