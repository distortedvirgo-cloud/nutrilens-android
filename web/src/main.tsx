import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import App from './App'
import './styles.css'
import { applyCachedMode } from './ui/theme'
import { onReconnect } from './data/connectivity'
import { waitForInstall } from './data/update'

applyCachedMode()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>
)

// Не ждём window.load: на нестабильной сети загрузка картинок и шрифтов
// может задержать установку. После неудачи пробуем при восстановлении сети.
if (import.meta.env.PROD && 'serviceWorker' in navigator) {
  let pending = false
  const install = async () => {
    if (pending || navigator.onLine === false) return
    pending = true
    try {
      const reg = await navigator.serviceWorker.register('./sw.js', { updateViaCache: 'none' })
      await waitForInstall(reg)
      stop()
    } catch { /* без SW дневник доступен через обычную загрузку */ }
    finally { pending = false }
  }
  const stop = onReconnect(install)
  install()
}
