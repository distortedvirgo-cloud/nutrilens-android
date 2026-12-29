// Vite подставляет список файлов релиза, включая экраны, загружаемые по требованию.
const SHELL = __SHELL__
const SCOPE = self.registration.scope
const PREFIX = 'nutrilens-shell:' + new URL(SCOPE).pathname + ':'
const CACHE = PREFIX + '__BUILD__'

self.addEventListener('message', event => {
  if (event.data === 'nutrilens-version') event.ports[0]?.postMessage('__VERSION__')
})

self.addEventListener('install', (event) => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE)
    // addAll атомарен. При обрыве соединения или несовпадении хешей остаётся
    // активным предыдущий SW с его полной рабочей копией.
    try {
      await cache.addAll(Object.entries(SHELL).map(([path, integrity]) =>
        new Request(new URL(path, SCOPE), { cache: 'reload', integrity })))
    } catch (error) {
      // Не оставляем пустой кэш, который вытеснит предыдущий при активации.
      if (!await cache.match(new URL('index.html', SCOPE))) await caches.delete(CACHE)
      throw error
    }
    await self.skipWaiting()
  })())
})

self.addEventListener('activate', (event) => {
  event.waitUntil((async () => {
    // Соседняя вкладка может ещё запрашивать модули прошлого релиза.
    const ours = (await caches.keys()).filter(key => key.startsWith(PREFIX) && key !== CACHE)
    await Promise.all(ours.slice(0, -1).map(key => caches.delete(key)))
    await self.clients.claim()
  })())
})

async function cached(request, path) {
  const url = new URL(path, SCOPE).href
  try {
    const hit = await caches.match(url, { cacheName: CACHE })
    if (hit) return hit
    if (path.startsWith('assets/')) {
      const previous = (await caches.keys()).find(key => key.startsWith(PREFIX) && key !== CACHE)
      if (previous) {
        const old = await caches.match(url, { cacheName: previous })
        if (old) return old
      }
    }
  } catch { /* Хранилище недоступно — браузер ещё может загрузить файл по сети. */ }
  return fetch(request)
}

self.addEventListener('fetch', (event) => {
  const req = event.request
  if (req.method !== 'GET' || !req.url.startsWith(SCOPE) || req.headers.has('Authorization')) return
  const url = new URL(req.url)
  const path = url.pathname.slice(new URL(SCOPE).pathname.length)
  if (req.mode === 'navigate' && (!path || path === 'index.html')) {
    event.respondWith(cached(req, 'index.html'))
  } else if (!url.search && (Object.prototype.hasOwnProperty.call(SHELL, path) || /^assets\/[\w-]+\.(js|css|woff2)$/.test(path))) {
    // Только файлы приложения. Ни version.json, ни API, ни URL с параметрами.
    event.respondWith(cached(req, path))
  }
})
