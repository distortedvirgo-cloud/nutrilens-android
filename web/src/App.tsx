// Корень NutriLens Web: вкладки «Сегодня · Прогресс · [+] · Помощник · Профиль»,
// листы добавления и деталей, чат, онбординг для iPhone.
import { Component, lazy, Suspense, useEffect, useState } from 'react'
import { type Meal, type Settings, getSettings, onDataChanged } from './data/db'
import { backupIfDue, runQueue } from './data/actions'
import { onReconnect } from './data/connectivity'
import { fatGoalOn } from './data/body'
import { ensureFatPlan } from './data/plan'
import { inDeficit } from './data/program'
import { applyMode } from './ui/theme'
import { applyUpdate, checkUpdate, remindLater, skipVersion, type UpdateInfo } from './data/update'
import { TodayScreen } from './screens/Today'
import { ProgressScreen } from './screens/Progress'
import { CoachScreen, ChatScreen } from './screens/Coach'
import { ProfileScreen } from './screens/Profile'
import { ComposeSheet, QuickAddSheet, WeightSheet } from './screens/AddFlow'
import { MealSheet } from './screens/MealSheet'
// Редкие экраны грузятся отдельными кусками, когда их открыли: первый запуск быстрее.
const Onboarding = lazy(() => import('./screens/Onboarding').then((m) => ({ default: m.Onboarding })))
const LeaderboardScreen = lazy(() => import('./screens/Leaderboard').then((m) => ({ default: m.LeaderboardScreen })))
const RecipesScreen = lazy(() => import('./screens/Recipes').then((m) => ({ default: m.RecipesScreen })))
const RecipeDetail = lazy(() => import('./screens/RecipeDetail').then((m) => ({ default: m.RecipeDetail })))
import { schedulePush } from './data/leaderboard'
import { hasSelectedKey } from './ai'
import { Sheet, ToastHost, useSheetClose, useToast } from './ui/kit'
import { IcBook, IcChart, IcHome, IcPlus, IcSpark } from './ui/icons'

type Tab = 'today' | 'progress' | 'recipes' | 'coach' | 'profile'
type Overlay =
  | { kind: 'add' }
  | { kind: 'compose'; photos: string[]; focusText?: boolean; refine?: Meal }
  | { kind: 'meal'; id: string }
  | { kind: 'weight' }
  | { kind: 'update'; info: UpdateInfo }
  | null

const loading = <div className="screen col gap-12" role="status">
  <div className="title">Загружаем NutriLens…</div>
</div>

function RetryScreen({ message }: { message: string }) {
  return <div className="screen col gap-16" role="alert">
    <div className="h1">NutriLens</div>
    <div className="small">{message}</div>
    <button className="btn btn-brand full" onClick={() => location.reload()}>Открыть заново</button>
  </div>
}

// Если браузер удалил кэш и для редкого экрана нужен новый модуль,
// показываем явный выход из ошибки. Автоперезагрузка могла бы прервать анализ.
export default class App extends Component {
  state = { failed: false }
  static getDerivedStateFromError() { return { failed: true } }
  render() {
    if (this.state.failed) return <RetryScreen message="Не удалось открыть экран. Проверь подключение к интернету и попробуй ещё раз." />
    return <ToastHost><Shell /></ToastHost>
  }
}

function Shell() {
  const [tab, setTab] = useState<Tab>('today')
  const [chat, setChat] = useState<{ q?: string } | null>(null)
  const [board, setBoard] = useState(false)
  const [recipeId, setRecipeId] = useState<string | null>(null)
  const [overlay, setOverlay] = useState<Overlay>(null)
  const toast = useToast()

  useEffect(() => {
    const check = () => {
      if (document.visibilityState === 'visible') {
        backupIfDue().catch(() => toast('Не удалось создать автокопию. Проверь свободное место в браузере.'))
      }
    }
    check()
    const timer = setInterval(check, 60 * 60 * 1000)
    document.addEventListener('visibilitychange', check)
    return () => {
      clearInterval(timer)
      document.removeEventListener('visibilitychange', check)
    }
  }, [])

  // Очередь ИИ: при запуске, возврате в приложение и появлении сети.
  useEffect(() => {
    const run = () => runQueue((meal) => toast(`Готово: ${meal.name} — ${Math.round(meal.calories)} ккал`))
      .catch(() => toast('Не удалось открыть очередь анализа. Открой приложение заново.'))
    run()
    return onReconnect(run)
  }, [toast])

  // Настройки: первый запуск → онбординг; плашка «подключи нейросеть», пока нет ключа.
  const [settings, setSettings] = useState<Settings | null>(null)
  const [storageError, setStorageError] = useState(false)
  const [profileAi, setProfileAi] = useState(0)
  useEffect(() => {
    const load = () => getSettings().then(setSettings).catch(() => setStorageError(true))
    // План «Сжигание жира» пересчитывается сам, когда пора: при запуске, при
    // возврате в приложение (новый день) и после изменений (включили режим,
    // сменили цель, первый замер). Не пора — ничего не пишет.
    const plan = () => { ensureFatPlan().catch(() => {}) }
    load()
    plan()
    schedulePush(1500)
    const onVis = () => document.visibilityState === 'visible' && plan()
    document.addEventListener('visibilitychange', onVis)
    const off = onDataChanged(() => { load(); plan(); schedulePush() })
    return () => { off(); document.removeEventListener('visibilitychange', onVis) }
  }, [])
  // Акцент приложения: оранжевый только в блоке дефицита программы (без паузы) —
  // в перерыве, удержании и на паузе приложение возвращается к спокойному зелёному.
  const fatMode = settings ? fatGoalOn(settings) && inDeficit(settings.program) : null
  useEffect(() => { if (fatMode != null) applyMode(fatMode) }, [fatMode])
  const openAiSetup = () => { setChat(null); setBoard(false); setRecipeId(null); setTab('profile'); setProfileAi((n) => n + 1) }

  // Новая версия на сервере — окно со сводкой. Проверяем при входе и при
  // возвращении в приложение (на iPhone PWA часто не перезапускается неделями).
  useEffect(() => {
    let last = 0
    const check = () => {
      if (navigator.onLine === false || Date.now() - last < 30 * 60 * 1000) return
      last = Date.now()
      checkUpdate().then((info) => {
        if (info) setOverlay((o) => o ?? { kind: 'update', info })
      })
    }
    const t = setTimeout(check, 1500)
    const off = onReconnect(check)
    return () => { clearTimeout(t); off() }
  }, [])

  const close = () => setOverlay(null)

  if (!settings) return storageError
    ? <RetryScreen message="Нет доступа к дневнику. Проверь, разрешено ли браузеру хранить данные сайта." />
    : loading
  if (!settings.onboarded) {
    return (
      <div className="app">
        <div className="aurora" />
        <Suspense fallback={loading}><Onboarding settings={settings} onDone={(openAi) => { if (openAi) openAiSetup() }} /></Suspense>
      </div>
    )
  }

  return (
    <div className="app">
      <div className="aurora" />
      <Suspense fallback={loading}>
      {recipeId ? (
        <RecipeDetail id={recipeId} onBack={() => setRecipeId(null)} />
      ) : board ? (
        <LeaderboardScreen onBack={() => setBoard(false)} />
      ) : chat ? (
        <ChatScreen initial={chat.q} onBack={() => setChat(null)} />
      ) : (
        <>
          {tab === 'today' && (
            <TodayScreen
              onOpenMeal={(m) => setOverlay({ kind: 'meal', id: m.id })}
              onAddPhoto={() => setOverlay({ kind: 'add' })}
              onOpenCoach={() => setTab('coach')}
              onWeigh={() => setOverlay({ kind: 'weight' })}
              onOpenProgress={() => setTab('progress')}
              onOpenLeaderboard={() => setBoard(true)}
              onOpenProfile={() => setTab('profile')}
              needsKey={!hasSelectedKey(settings)}
              onSetupAi={openAiSetup}
            />
          )}
          {tab === 'progress' && <ProgressScreen />}
          {tab === 'recipes' && <RecipesScreen onOpen={setRecipeId} />}
          {tab === 'coach' && <CoachScreen onOpenChat={(q) => setChat({ q })} />}
          {tab === 'profile' && <ProfileScreen openAi={profileAi} onOpenLeaderboard={() => setBoard(true)} onBack={() => setTab('today')} />}
          <TabBar tab={tab} onTab={setTab} onAdd={() => setOverlay({ kind: 'add' })} />
        </>
      )}
      </Suspense>

      {overlay?.kind === 'add' && (
        <QuickAddSheet onClose={close}
          onCompose={(photos, focusText) => setOverlay({ kind: 'compose', photos, focusText })}
          onWeigh={() => setOverlay({ kind: 'weight' })} onRecipe={() => { setChat(null); setBoard(false); setTab('recipes') }} />
      )}
      {overlay?.kind === 'compose' && (
        <ComposeSheet initialPhotos={overlay.photos} focusText={overlay.focusText} refineMeal={overlay.refine}
          onClose={close} onSent={() => setTab('today')} onSetupAi={openAiSetup} />
      )}
      {overlay?.kind === 'meal' && (
        <MealSheet mealId={overlay.id} onClose={close} onRefine={(m) => setOverlay({ kind: 'compose', photos: [], refine: m })} />
      )}
      {overlay?.kind === 'weight' && <WeightSheet onClose={close} />}
      {overlay?.kind === 'update' && (
        <Sheet label="Обновление" onClose={() => { remindLater(); close() }}>
          <UpdatePrompt info={overlay.info} onSkip={() => { skipVersion(overlay.info.version); close() }} />
        </Sheet>
      )}
    </div>
  )
}

function TabBar({ tab, onTab, onAdd }: { tab: Tab; onTab: (t: Tab) => void; onAdd: () => void }) {
  const item = (t: Tab, label: string, icon: React.ReactNode) => (
    <button className="tab" role="tab" aria-selected={tab === t} onClick={() => onTab(t)}>{icon}{label}</button>
  )
  return (
    <nav className="tabbar" role="tablist" aria-label="Основное меню">
      {item('today', 'Сегодня', <IcHome size={24} />)}
      {item('progress', 'Прогресс', <IcChart size={24} />)}
      <button className="fab" aria-label="Добавить" onClick={onAdd}><IcPlus size={28} strokeWidth={2.6} /></button>
      {item('recipes', 'Рецепты', <IcBook size={24} />)}
      {item('coach', 'Помощник', <IcSpark size={24} />)}
    </nav>
  )
}

function UpdatePrompt({ info, onSkip }: { info: UpdateInfo; onSkip: () => void }) {
  const close = useSheetClose()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(false)
  const update = async () => {
    setBusy(true)
    setError(false)
    try { await applyUpdate(info.version) }
    catch { setError(true); setBusy(false) }
  }
  return (
    <div className="col gap-16">
      <img src="./icons/icon-192.png" alt="" style={{ width: 64, height: 64, borderRadius: 16, boxShadow: 'var(--glow)' }} />
      <div>
        <div className="label" style={{ color: 'var(--primary)' }}>Вышло обновление · {__APP_VERSION__} → {info.version}</div>
        <div className="h1" style={{ marginTop: 4 }}>{info.title || `NutriLens ${info.version}`}</div>
      </div>
      {info.items.length > 0 && (
        <div className="card pad-16 col gap-10" style={{ background: 'color-mix(in srgb, var(--primary) 9%, var(--surface))' }}>
          {info.items.map((it, i) => (
            <div key={i} className="row gap-10" style={{ alignItems: 'flex-start' }}>
              <span style={{ width: 6, height: 6, borderRadius: 3, background: 'var(--primary)', marginTop: 8, flex: 'none' }} />
              <span style={{ fontSize: 15, lineHeight: 1.45 }}>{it}</span>
            </div>
          ))}
        </div>
      )}
      {error && <div className="small" role="alert">Не удалось загрузить обновление целиком. Текущая версия сохранена. Попробуй ещё раз чуть позже.</div>}
      <button className="btn btn-brand full" disabled={busy} onClick={update}>
        {busy ? <span className="spinner" /> : null}{busy ? 'Обновляем…' : 'Обновить'}
      </button>
      <button className="btn btn-soft full" onClick={close}>Напомнить позже</button>
      <button className="btn full" style={{ height: 44, color: 'var(--text-2)', fontWeight: 700 }} onClick={onSkip}>Не напоминать об этой версии</button>
    </div>
  )
}
