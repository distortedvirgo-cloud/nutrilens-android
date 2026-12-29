import { test } from 'node:test'
import assert from 'node:assert/strict'
import { runInNewContext } from 'node:vm'
import { createHash } from 'node:crypto'
import { build } from 'vite'

function override(t, object, key, value) {
  const old = Object.getOwnPropertyDescriptor(object, key)
  Object.defineProperty(object, key, { value, writable: true, configurable: true })
  t.after(() => old ? Object.defineProperty(object, key, old) : delete object[key])
}

const pending = id => ({ id, note: 'Огурец', photoIds: [], createdAt: Date.now(), error: null, status: 'QUEUED' })
const result = () => Response.json({ choices: [{ message: {
  content: JSON.stringify({ name: 'Огурец', calories: 17, protein: 0.8, fat: 0, carbs: 3.45 })
} }] })

export function testPwa({ database, actions, connectivity, updates }) {
  test('offline queue waits, resumes once and never replays a completed or ambiguous request', async t => {
    const d = await database.db()
    await database.saveSettings({ nanoApiKey: 'stub', provider: 'nanogpt', nanoEndpoint: 'https://stub.invalid' })
    const request = t.mock.method(globalThis, 'fetch', async () => result())
    override(t, navigator, 'onLine', false)
    override(t, navigator, 'locks', { request: (_, run) => run() })
    const job = pending('offline')
    const interrupted = { ...pending('lost'), status: 'RUNNING', withLock: true, attempt: 'old' }
    await database.putJob(job)
    await database.putJob(interrupted)
    await actions.runQueue()
    assert.deepEqual(await d.get('jobs', job.id), job)
    const failed = await d.get('jobs', interrupted.id)
    assert.equal(failed.status, 'FAILED')
    assert.match(failed.error, /вручную/)
    assert.equal(request.mock.callCount(), 0)

    navigator.onLine = true
    await Promise.all([actions.runQueue(), actions.runQueue(), actions.runQueue()])
    assert.equal(request.mock.callCount(), 1)
    assert.equal((await d.get('meals', job.id)).calories, 17)
    assert.equal(await d.get('meals', interrupted.id), undefined)

    await actions.retryJob(failed)
    await database.deleteJob(failed) // устаревшая кнопка из соседней вкладки
    await actions.runQueue()
    await actions.retryJob(failed)
    await actions.runQueue()
    assert.equal(request.mock.callCount(), 2)
    assert.equal(await d.get('jobs', interrupted.id), undefined)
    await d.delete('meals', job.id)
    await d.delete('meals', interrupted.id)
  })

  test('failed preflight preserves the photo and pauses until the next wake, lost POST stays manual', async t => {
    const d = await database.db()
    await database.saveSettings({ nanoApiKey: 'stub', provider: 'nanogpt', nanoEndpoint: '' })
    const job = { ...pending('probe'), photoIds: ['waiting'] }
    await d.put('photos', { id: 'waiting', full: new Blob(['JPEG']) })
    await database.putJob(job)
    let reachable = false
    const calls = []
    t.mock.method(globalThis, 'fetch', async (_, init) => {
      calls.push(init.method)
      if (reachable && init.method === 'HEAD') return new Response(null, { headers: { 'Content-Type': 'application/json' } })
      throw new TypeError('offline')
    })
    await actions.runQueue()
    const waiting = await d.get('jobs', job.id)
    assert.equal(waiting.status, 'QUEUED')
    assert.deepEqual(waiting.photoIds, job.photoIds)
    assert.ok(waiting.error)
    assert.deepEqual(calls, ['HEAD', 'HEAD'])
    reachable = true
    await actions.runQueue()
    await actions.runQueue()
    assert.equal((await d.get('jobs', job.id)).status, 'FAILED')
    assert.deepEqual(calls, ['HEAD', 'HEAD', 'HEAD', 'POST'])
    await d.delete('jobs', job.id)
    await d.delete('photos', 'waiting')
  })

  test('without Web Locks, a second tab leaves a fresh RUNNING job alone and never replays old jobs', async t => {
    const d = await database.db()
    override(t, navigator, 'locks', undefined)
    const request = t.mock.method(globalThis, 'fetch', async () => result())
    const running = { ...pending('another-tab'), status: 'RUNNING' }
    const old = { ...running, id: 'old', createdAt: Date.now() - 3600_000 }
    await database.putJob(running)
    await database.putJob(old)
    await actions.runQueue()
    assert.deepEqual(await d.get('jobs', running.id), running)
    assert.equal((await d.get('jobs', old.id)).status, 'FAILED')
    assert.equal(request.mock.callCount(), 0)
    await d.delete('jobs', running.id)
    await d.delete('jobs', old.id)
  })

  test('VPN changes, reconnection, focus and restored pages wake the app, including Safari without connection API', t => {
    override(t, globalThis, 'window', new EventTarget())
    override(t, globalThis, 'document', Object.assign(new EventTarget(), { visibilityState: 'visible' }))
    override(t, navigator, 'connection', new EventTarget())
    const run = t.mock.fn()
    const off = connectivity.onReconnect(run)
    window.dispatchEvent(new Event('online'))
    window.dispatchEvent(new Event('pageshow'))
    window.dispatchEvent(new Event('focus'))
    navigator.connection.dispatchEvent(new Event('change'))
    document.dispatchEvent(new Event('visibilitychange'))
    off()
    navigator.connection.dispatchEvent(new Event('change'))
    assert.equal(run.mock.callCount(), 5)
    navigator.connection = undefined
    const offSafari = connectivity.onReconnect(run)
    window.dispatchEvent(new Event('focus'))
    offSafari()
    assert.equal(run.mock.callCount(), 6)
  })

  test('update waits for the shell to activate and fails safely on interrupted installation', async () => {
    const worker = Object.assign(new EventTarget(), { state: 'installing' })
    const reg = { installing: worker, active: { state: 'activated' } }
    const pending = updates.waitForInstall(reg)
    worker.state = 'redundant'
    worker.dispatchEvent(new Event('statechange'))
    await assert.rejects(pending)
    worker.state = 'activated'
    await updates.waitForInstall(reg)
  })

  test('production SW installs the whole shell, keeps the previous release, skips APIs and serves navigation without network', async () => {
    const { output } = await build({ logLevel: 'error', build: { write: false } })
    const worker = output.find(file => file.fileName === 'sw.js').source
    const scope = 'https://example.test/nutrilens-android/'
    const prefix = 'nutrilens-shell:/nutrilens-android/:'
    const listeners = {}, files = new Map(), removed = []
    const self = {
      registration: { scope },
      addEventListener(event, callback) { listeners[event] = callback },
      skipWaiting() {}, clients: { claim() {} }
    }
    const caches = {
      open: async () => ({ addAll: async requests => requests.forEach(req => files.set(req.url, req.integrity)) }),
      keys: async () => ['another-app', prefix + 'v1', prefix + 'v2'],
      delete: async key => removed.push(key),
      match: async url => files.get(url)
    }
    runInNewContext(worker, { self, caches, URL, Request, fetch: () => assert.fail('unexpected network request') })
    const run = (type, request) => {
      let promise
      const respond = p => { promise = p }
      listeners[type]({ request, respondWith: respond, waitUntil: respond })
      return promise
    }
    const info = JSON.parse(output.find(file => file.fileName === 'version.json').source)
    const active = { postMessage: (data, ports) => listeners.message({ data, ports }) }
    await updates.verifyActiveVersion(active, info.version)
    await assert.rejects(updates.verifyActiveVersion(active, 'other-release'))
    await run('install')
    await run('activate')
    assert.deepEqual(removed, [prefix + 'v1'])
    for (const file of output.filter(f => f.fileName.startsWith('assets/') || f.fileName === 'index.html')) {
      const expected = 'sha256-' + createHash('sha256').update(file.code ?? file.source).digest('base64')
      assert.equal(files.get(scope + file.fileName), expected, file.fileName)
    }
    assert.ok(files.has(scope + 'manifest.webmanifest'))
    assert.ok(files.has(scope + 'icons/icon-192.png'))
    const index = files.get(scope + 'index.html')
    const nav = { method: 'GET', mode: 'navigate', headers: new Headers() }
    assert.equal(await run('fetch', { ...nav, url: scope + '?source=pwa' }), index)
    assert.equal(await run('fetch', { ...nav, url: scope + 'index.html' }), index)
    for (const path of ['version.json', 'version.json?t=1', 'api/chat', 'assets/private.js?token=abc']) {
      assert.equal(run('fetch', new Request(scope + path)), undefined)
      assert.ok(!files.has(scope + path))
    }
    assert.equal(run('fetch', new Request(scope + 'index.html', { headers: { Authorization: 'stub' } })), undefined)
    assert.equal(run('fetch', new Request(scope + 'api', { method: 'POST' })), undefined)
    assert.equal(run('fetch', new Request('https://outside.test/assets/a.js')), undefined)
  })
}
