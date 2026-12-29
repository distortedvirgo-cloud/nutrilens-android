import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import { createHash } from 'node:crypto'
import { readFileSync, readdirSync } from 'node:fs'

// Версия веб-версии = versionName Android-приложения (app/build.gradle.kts),
// чтобы обе платформы называли один релиз одним номером. «Что нового» —
// из web/changelog.json: запись этой версии, иначе самая свежая.
// Сборка кладёт рядом version.json: открытое приложение сверяет с ним свою
// версию и предлагает обновиться.
const gradle = readFileSync(new URL('../app/build.gradle.kts', import.meta.url), 'utf-8')
const appVersion = /versionName\s*=\s*"([^"]+)"/.exec(gradle)?.[1] ?? '0'
const changelog = JSON.parse(readFileSync(new URL('./changelog.json', import.meta.url), 'utf-8'))
const latest = { ...(changelog.find((e: { version: string }) => e.version === appVersion) ?? changelog[0]), version: appVersion }

const release = (): Plugin => ({
  name: 'nutrilens-release',
  generateBundle: {
    // Vite дописывает пути ленивых модулей в свой generateBundle.
    order: 'post',
    handler(_, bundle) {
      this.emitFile({ type: 'asset', fileName: 'version.json', source: JSON.stringify(latest) })
      // Имена ленивых модулей известны только после сборки. Хеши защищают от
      // смешивания двух релизов, если CDN ещё отдаёт прежний index.html.
      const shell: Record<string, string> = {}
      const add = (name: string, data: string | Uint8Array) => {
        shell[name] = 'sha256-' + createHash('sha256').update(data).digest('base64')
      }
      for (const [name, file] of Object.entries(bundle)) {
        if (name === 'index.html' || /^assets\/[^/]+\.(js|css|woff2)$/.test(name)) {
          add(name, file.type === 'chunk' ? file.code : file.source)
        }
      }
      if (!shell['index.html']) throw new Error('Нет index.html для автономного запуска')
      const icons = readdirSync(new URL('./public/icons/', import.meta.url)).filter(name => name.endsWith('.png'))
      for (const name of ['manifest.webmanifest', ...icons.map(icon => 'icons/' + icon)]) {
        add(name, readFileSync(new URL('./public/' + name, import.meta.url)))
      }
      const worker = readFileSync(new URL('./public/sw.js', import.meta.url), 'utf8')
      const hash = createHash('sha256').update(worker).update(JSON.stringify(shell)).digest('hex').slice(0, 16)
      this.emitFile({
        type: 'asset', fileName: 'sw.js',
        source: worker.replace('__VERSION__', appVersion).replace('__BUILD__', hash).replace('__SHELL__', JSON.stringify(shell))
      })
    }
  }
})

// base './' — приложение живёт в подпапке GitHub Pages (/nutrilens-android/),
// относительные пути работают и там, и локально.
export default defineConfig({
  base: './',
  plugins: [react(), release()],
  define: { __APP_VERSION__: JSON.stringify(appVersion) },
  build: {
    target: 'es2020',
    assetsInlineLimit: 0
  }
})
