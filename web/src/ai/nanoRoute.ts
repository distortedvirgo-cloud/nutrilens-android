import { AiNetworkError } from './net'

// https://docs.nano-gpt.com/api-reference/miscellaneous/api-hosts
export const NANO_DIRECT = 'https://api.nano-gpt.com/api/v1'
export const NANO_WEBSITE = 'https://nano-gpt.com/api/v1'

function pinnedBase(endpoint: string): string {
  let url: URL
  try {
    url = new URL(endpoint)
    if (!/^https:\/\//i.test(endpoint) || url.username || url.password || url.href.includes('?') || url.href.includes('#')) throw new Error()
  } catch {
    throw new AiNetworkError('Проверь адрес NanoGPT. Нужен HTTPS-адрес без ключа.')
  }
  const path = url.pathname.replace(/\/+$/, '').replace(/\/chat\/completions$/, '')
  const suffix = path.endsWith('/v1') ? '' : path.endsWith('/api') ? '/v1' : '/api/v1'
  return url.origin + path + suffix
}

class NanoUnavailable extends AiNetworkError {
  constructor(readonly beforeSend: boolean) {
    super('Оба адреса NanoGPT недоступны. Проверь подключение к интернету.' +
      (beforeSend ? ' Данные не отправлены.' : ''))
  }
}

// Browsers cannot tell whether a failed POST has reached the service. Probe
// without credentials or meal data before sending anything billable. Repeat
// for each call because changing VPNs may not trigger an "online" event.
export async function nanoBase(endpoint: string, signal?: AbortSignal, firstMealRequest = false): Promise<string> {
  if (signal?.aborted) throw new AiNetworkError('Отменено')
  if (endpoint.trim()) return pinnedBase(endpoint.trim())
  for (const base of [NANO_DIRECT, NANO_WEBSITE]) {
    const ctrl = new AbortController()
    const cancel = () => ctrl.abort()
    signal?.addEventListener('abort', cancel)
    const timer = setTimeout(cancel, 4_000)
    try {
      const res = await fetch(`${base}/models`, {
        method: 'HEAD', redirect: 'error', credentials: 'omit', cache: 'no-store',
        referrerPolicy: 'no-referrer', signal: ctrl.signal
      })
      // Reject captive portal pages, even if they respond with HTTP 200.
      if (res.ok && /^application\/json\b/i.test(res.headers.get('Content-Type') ?? '')) return base
    } catch {
      // No user data has been sent, so trying the other official host is safe.
    } finally {
      clearTimeout(timer)
      signal?.removeEventListener('abort', cancel)
    }
    if (signal?.aborted) throw new AiNetworkError('Отменено')
  }
  throw new NanoUnavailable(firstMealRequest)
}
