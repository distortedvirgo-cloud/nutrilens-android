// Проверка новой версии: собранный сайт кладёт рядом version.json, открытое
// приложение сравнивает его со своей версией. Выбор пользователя запоминается:
// «позже» — тишина на сутки, «не напоминать» — молчим про эту версию.
export interface UpdateInfo { version: string; title: string; items: string[] }

const SNOOZE_KEY = 'nl-update-snooze'
const SKIP_KEY = 'nl-update-skip'
const DAY = 24 * 60 * 60 * 1000

const read = (k: string) => { try { return localStorage.getItem(k) } catch { return null } }
const write = (k: string, v: string) => { try { localStorage.setItem(k, v) } catch { /* приватный режим */ } }

export async function checkUpdate(): Promise<UpdateInfo | null> {
  if (Date.now() < Number(read(SNOOZE_KEY) ?? 0)) return null
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), 8000)
  try {
    const r = await fetch(`./version.json?t=${Date.now()}`, { cache: 'no-store', signal: controller.signal })
    if (!r.ok) return null
    const info = (await r.json()) as UpdateInfo
    if (typeof info.version !== 'string' || !/^\d+(\.\d+)*$/.test(info.version) ||
        info.version.localeCompare(__APP_VERSION__, 'en', { numeric: true }) <= 0 || read(SKIP_KEY) === info.version) return null
    if (!Array.isArray(info.items) || !info.items.every(item => typeof item === 'string')) return null
    return info
  } catch {
    return null
  } finally {
    clearTimeout(timer)
  }
}

export const remindLater = () => write(SNOOZE_KEY, String(Date.now() + DAY))
export const skipVersion = (v: string) => write(SKIP_KEY, v)

// register() и update() завершаются ещё до загрузки всех файлов.
// Перезагрузка в этот момент вернула бы страницу предыдущего релиза.
export function waitForInstall(reg: ServiceWorkerRegistration): Promise<void> {
  const worker = reg.installing ?? reg.waiting ?? reg.active
  if (!worker) return Promise.reject(new Error('Нет доступной версии'))
  return new Promise((resolve, reject) => {
    const check = () => {
      if (worker.state !== 'activated' && worker.state !== 'redundant') return
      worker.removeEventListener('statechange', check)
      if (worker.state === 'activated') resolve()
      else reject(new Error('Установка обновления прервана'))
    }
    worker.addEventListener('statechange', check)
    check()
  })
}

// version.json can reach the CDN before sw.js. An older active worker would
// reload its own cached index and show the very same update prompt.
export async function verifyActiveVersion(worker: ServiceWorker | null, expected: string): Promise<void> {
  if (!worker) throw new Error('Нет активной версии')
  const { port1, port2 } = new MessageChannel()
  let timer: ReturnType<typeof setTimeout> | undefined
  try {
    const version = await new Promise<string>((resolve, reject) => {
      timer = setTimeout(() => reject(new Error('Нет ответа от приложения')), 3000)
      port1.onmessage = event => resolve(event.data)
      worker.postMessage('nutrilens-version', [port2])
    })
    if (version !== expected) throw new Error('Новая версия ещё недоступна')
  } finally {
    clearTimeout(timer)
    port1.close()
    port2.close()
  }
}

export async function applyUpdate(expected: string): Promise<void> {
  if (navigator.onLine === false) throw new Error('Нет сети')
  const refresh = async () => {
    const reg = await navigator.serviceWorker?.getRegistration()
    if (reg) {
      if (!reg.installing && !reg.waiting) await reg.update()
      await waitForInstall(reg)
      await verifyActiveVersion(reg.active, expected)
    }
  }
  let timer: ReturnType<typeof setTimeout> | undefined
  try {
    await Promise.race([refresh(), new Promise((_, reject) => {
      timer = setTimeout(() => reject(new Error('Истекло время обновления')), 20_000)
    })])
    location.reload()
  } finally {
    clearTimeout(timer)
  }
}
