// Vite подставляет список файлов релиза, включая экраны, загружаемые по требованию.
const SHELL = {"assets/manrope-500-BQBLCE9m.woff2":"sha256-Eil9LxlsLvTVbmAYu4wOfqjX33R2K+2FLyHbHwqZ3lA=","assets/manrope-400-C_1vjGuS.woff2":"sha256-BS2n+0hbX8bUwLuezOBsdhHRQfDBrTnM252FWuCkxEk=","assets/manrope-600-jszE6bFZ.woff2":"sha256-Anr1ubSY+Do1j5CDR8zdnwIyYfEzpOF2uHh+EppXQl0=","assets/manrope-700-CNhdsK4l.woff2":"sha256-IwA4VP5UlxUeLHHgtxafcuXwJa4Q4gPLfWev9KL/FJk=","assets/manrope-800-ChngLlBo.woff2":"sha256-T4fUB4r96aiIzlLivBoQAXGNiyEUtrF5rDJ3/GA3KtQ=","assets/index-CWPsIVKU.css":"sha256-3vg0JgTQc7OaaLk2JEjp+rS9mlyazn7Xa4iaHDIV3Tc=","assets/index-CtEkCaJc.js":"sha256-FhhYDO8h7AxEFd6w/Tb7FsYnOjsbfPkiJ0Wdin8WzIA=","assets/Onboarding-CgkG0jG8.js":"sha256-CfLbZSuNw6yBLh7L6c+YsSLKTDLuwCqSG/fdoIgOlfY=","assets/Leaderboard-BnApwphh.js":"sha256-vkPwK6LcQaR4+yIBwjIxC4OJKiichiIas9z1vKUXA0E=","assets/RecipeDetail-BmwJ5xR8.js":"sha256-a4iLtRbY5F7Csc7ZsIk8C0UwgH80U22Kn15wE059qBs=","assets/Recipes-CiIo9UOB.js":"sha256-NpKDEvHVXt9M8fxoHUSfThnkg0TnY1sAqMAzDeAf/5g=","index.html":"sha256-AkELDlQhuw42aEJqfNBwBVHO+J2mHnVBj2QLFGmjUUU=","manifest.webmanifest":"sha256-8g5OiropnnsemSwGyerjCyccSVeQFfcb7tYfjb1Rt9o=","icons/apple-touch-icon.png":"sha256-jnON0no7y7pz3bSq0HgBBzuqzFqDrVyauP+uRnFjl4c=","icons/favicon-32.png":"sha256-Zt8esPpEH/dSxJC5NX7mOB1B2QgXigMPyHAPyyPlXEI=","icons/icon-192.png":"sha256-MbYVY1u3s2IcXeACuVS9wfYczwjzPslXyiRTBA4Wjko=","icons/icon-512.png":"sha256-UDeGmtLBnsG8WoCspkNTS6YjvI4CiEQd8NoTI6JNxyE=","icons/icon-maskable-512.png":"sha256-mWccOxiaNri915EQL+PWttGw/f7vGpeN6RzcRAuMZzw="}
const SCOPE = self.registration.scope
const PREFIX = 'nutrilens-shell:' + new URL(SCOPE).pathname + ':'
const CACHE = PREFIX + '6a605ad25931f691'

self.addEventListener('message', event => {
  if (event.data === 'nutrilens-version') event.ports[0]?.postMessage('3.37')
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
