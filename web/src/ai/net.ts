export class AiNetworkError extends Error {}

// Запрос с тайм-аутом. Без него зависший ответ (iPhone приостановил сайт в фоне,
// VPN оборвал соединение, медленная очередь провайдера) держал крутилку вечно:
// промис fetch просто никогда не завершался. Тайм-аут покрывает и чтение тела.
export async function fetchText(url: string, init: RequestInit, timeoutMs: number, who: string): Promise<{ status: number; ok: boolean; text: string }> {
  const ctrl = new AbortController()
  const outer = init.signal
  if (outer?.aborted) throw new AiNetworkError('Отменено')
  const onOuter = () => ctrl.abort()
  outer?.addEventListener('abort', onOuter)
  let timedOut = false
  const timer = setTimeout(() => { timedOut = true; ctrl.abort() }, timeoutMs)
  try {
    const resp = await fetch(url, {
      ...init, redirect: 'error', credentials: 'omit', signal: ctrl.signal,
      // Google keys may restrict allowed websites by the calling origin.
      referrerPolicy: init.referrerPolicy ?? 'no-referrer'
    })
    const text = await resp.text()
    return { status: resp.status, ok: resp.ok, text }
  } catch (e) {
    if (timedOut) throw new AiNetworkError(`${who} не ответил за ${Math.round(timeoutMs / 60000) || 1} мин. Проверь подключение к интернету`)
    if (outer?.aborted) throw new AiNetworkError('Отменено')
    throw new AiNetworkError(`Нет ответа от ${who}. Проверь подключение к интернету.`, { cause: e })
  } finally {
    clearTimeout(timer)
    outer?.removeEventListener('abort', onOuter)
  }
}
