import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readTopics } from './events.ts'

test('events are read however the stream is cut, and unknown ones and comments are passed over', async () => {
  const text = 'event: history\ndata: {}\n\n: still here\n\nevent: else\ndata: {}\n\nevent: issues\ndata: {}\n\n'
  for (const size of [1, 7, text.length]) {
    const body = new ReadableStream<Uint8Array>({
      start(stream) {
        for (let i = 0; i < text.length; i += size) stream.enqueue(new TextEncoder().encode(text.slice(i, i + size)))
        stream.close()
      },
    })
    const topics: string[] = []
    await readTopics(body, (t) => topics.push(t))
    assert.deepEqual(topics, ['history', 'issues'])
  }
})
