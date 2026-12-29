import { test } from 'node:test'
import assert from 'node:assert/strict'

const direct = 'https://api.nano-gpt.com/api/v1'
const web = 'https://nano-gpt.com/api/v1'
const ready = () => new Response(null, { headers: { 'Content-Type': 'application/json; charset=utf-8' } })
const reply = content => Response.json({ choices: [{ message: { content } }] })
const opts = { endpoint: '', apiKey: 'test-token', messages: [{ role: 'user', text: 'meal' }], model: 'test' }
const meal = { ...opts, images: ['meal.jpg'], userContext: '', note: '', recentMealsContext: '' }

export function testConnections({ nano, recipeAi, gemini }) {
  test('switching networks rechecks official hosts without tokens or photos', async t => {
    let accessible = web
    const posts = [], heads = []
    t.mock.method(globalThis, 'fetch', async (url, init) => {
      assert.equal(init.redirect, 'error')
      assert.equal(init.credentials, 'omit')
      if (init.method === 'HEAD') {
        heads.push(url)
        assert.equal(init.body, undefined)
        assert.equal(init.headers, undefined)
        assert.equal(init.cache, 'no-store')
        if (url.startsWith(accessible)) return ready()
        throw new TypeError('unreachable')
      }
      posts.push(url)
      assert.equal(init.headers.Authorization, 'Bearer test-token')
      return reply('ok')
    })
    assert.equal(await nano.complete(opts), 'ok')
    accessible = direct
    assert.equal(await nano.complete(opts), 'ok')
    assert.deepEqual(heads, [direct,web,direct].map(host => host + '/models'))
    assert.deepEqual(posts, [web,direct].map(host => host + '/chat/completions'))
  })

  test('captive portal or failed DNS before first POST allows the queue to wait', async t => {
    const calls = []
    t.mock.method(globalThis, 'fetch', async (url, init) => {
      calls.push(init.method)
      if (url.startsWith(direct)) return new Response(null, { headers: { 'Content-Type': 'text/html' } })
      throw new TypeError('offline')
    })
    await assert.rejects(nano.analyzeMealNano(meal), e => e.beforeSend === true)
    assert.deepEqual(calls, ['HEAD','HEAD'])
  })

  test('no repeated meal, recipe, or chat request after a lost POST response', async t => {
    const calls = []
    t.mock.method(globalThis, 'fetch', async (url, init) => {
      if (init.method === 'HEAD') return ready()
      calls.push(url)
      throw new TypeError('connection lost')
    })
    await assert.rejects(nano.analyzeMealNano(meal), /Нет ответа/)
    await assert.rejects(nano.analyzeMealNano({ ...meal, images: [] }), /Нет ответа/)
    await assert.rejects(nano.chatNano({ ...opts, history: [], system: '' }), /Нет ответа/)
    await assert.rejects(recipeAi.extractRecipe({ provider: 'nanogpt', nanoApiKey: 'stub', nanoEndpoint: '' },
      { kind: 'youtube', url: 'https://www.youtube.com/watch?v=abcdefghijk' }), /Нет ответа/)
    assert.deepEqual(calls, Array(4).fill(direct + '/chat/completions'))
  })

  test('no queue replay when the network fails after the complexity call', async t => {
    let posts = 0
    t.mock.method(globalThis, 'fetch', async (url, init) => {
      if (posts) throw new TypeError('offline')
      if (init.method === 'HEAD') return ready()
      posts++
      return reply('{"complexity":8}')
    })
    await assert.rejects(nano.analyzeMealNano(meal), e => e.beforeSend === false)
    assert.equal(posts, 1)
  })

  test('connection errors and region restrictions do not invalidate Gemini credentials', async t => {
    t.mock.method(globalThis, 'fetch', async () => { throw new TypeError('offline') })
    assert.match(await gemini.checkKey('stub'), /интернет/)
    fetch.mock.mockImplementation(async () => new Response('User location is not supported', { status: 400 }))
    assert.match(await gemini.checkKey('stub'), /ограничил доступ/)
    assert.equal(fetch.mock.calls[0].arguments[1].referrerPolicy, 'strict-origin')
  })

  test('pinned addresses are isolated and normalized, even if offline', async t => {
    const calls = []
    t.mock.method(globalThis, 'fetch', async url => { calls.push(url); throw new TypeError('offline') })
    for (const prefix of ['', '/api', '/api/v1/', '/api/v1/chat/completions']) {
      await assert.rejects(nano.complete({ ...opts, endpoint: 'https://test.invalid' + prefix }), /Нет ответа/)
    }
    for (const endpoint of ['http://test.invalid', 'https://a@host.invalid', 'https://host.invalid?token=abc']) {
      await assert.rejects(nano.complete({ ...opts, endpoint }), /HTTPS/)
    }
    assert.deepEqual(calls, Array(4).fill('https://test.invalid/api/v1/chat/completions'))
  })

  test('cancel during a probe prevents fallback and upload', async t => {
    const ctrl = new AbortController()
    const mock = t.mock.method(globalThis, 'fetch', async () => { ctrl.abort(); throw new Error('cancel') })
    await assert.rejects(nano.complete({ ...opts, signal: ctrl.signal }), /Отменено/)
    assert.equal(mock.mock.callCount(), 1)
  })
}
