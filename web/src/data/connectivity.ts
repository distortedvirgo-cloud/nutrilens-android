// Событие online не гарантировано при смене VPN или Wi‑Fi. Safari также
// может вернуть замороженную страницу без повторной инициализации приложения.
export function onReconnect(run: () => void): () => void {
  const connection = (navigator as Navigator & { connection?: EventTarget }).connection
  const resume = () => {
    if (document.visibilityState === 'visible') run()
  }
  window.addEventListener('online', run)
  connection?.addEventListener('change', resume)
  window.addEventListener('focus', resume)
  window.addEventListener('pageshow', resume)
  document.addEventListener('visibilitychange', resume)
  return () => {
    window.removeEventListener('online', run)
    connection?.removeEventListener('change', resume)
    window.removeEventListener('focus', resume)
    window.removeEventListener('pageshow', resume)
    document.removeEventListener('visibilitychange', resume)
  }
}
