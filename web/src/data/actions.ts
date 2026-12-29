// Действия приложения: фото, очередь ИИ-анализа, чат, бэкапы.
import {
  DEFAULT_SETTINGS, type Job, type Meal, addChat, chatHistory, db, getMeal, getPhoto, getSettings,
  activityOn, jobs, lastCheckin, workoutOn, latestMeasurement, latestWeight, mealsBetween, mealsOn, notifyChanged, notifyJobsChanged, putBodyPhoto, putJob, putPhoto, recentMeals, uid,
  type BodyMeasurement, type Recipe } from './db'
import { openDB, type DBSchema, type IDBPDatabase } from 'idb'
import { MISSING_MACROS, refinementContext } from './mealPortion'
import { analyzeMeal, chat } from '../ai'
import { addDays, dayTotals, iso, nowTime } from './insights'
import { bodyContext, effectiveCalories, effectiveGoals, livePlan, FAT_TARGET_MAX, FAT_TARGET_MIN } from './body'
import { fatPlanFromFlat, fatPlanToFlat, parseFatPlan, parsePace } from './fatplan'
import { CHECKIN, type CheckIn, checkinContext, parseCheckin } from './checkin'
import { type DayActivity, SCORE, averageScore, clampStepGoal, parseActivity, scoreContext, scoreDay } from './dayscore'
import { dayGrades } from './plan'
import { parseProgram, programContext } from './program'

// ---------- Фото: сжатие перед ИИ и хранением ----------

async function decode(file: Blob): Promise<ImageBitmap | HTMLImageElement> {
  try {
    return await createImageBitmap(file, { imageOrientation: 'from-image' } as ImageBitmapOptions)
  } catch {
    const url = URL.createObjectURL(file)
    try {
      const img = new Image()
      img.src = url
      await img.decode()
      return img
    } finally {
      setTimeout(() => URL.revokeObjectURL(url), 1000)
    }
  }
}

async function toJpeg(src: ImageBitmap | HTMLImageElement, maxSide: number, quality: number): Promise<Blob> {
  const w = 'naturalWidth' in src ? src.naturalWidth : src.width
  const h = 'naturalHeight' in src ? src.naturalHeight : src.height
  const k = Math.min(1, maxSide / Math.max(w, h))
  const canvas = document.createElement('canvas')
  canvas.width = Math.max(1, Math.round(w * k))
  canvas.height = Math.max(1, Math.round(h * k))
  canvas.getContext('2d')!.drawImage(src, 0, 0, canvas.width, canvas.height)
  return new Promise((res, rej) => canvas.toBlob((b) => (b ? res(b) : rej(new Error('Не удалось сжать фото'))), 'image/jpeg', quality))
}

/** Декодируем по одному файлу. В памяти остаются только сжатые JPEG. */
async function preparePhoto(file: Blob) {
  const img = await decode(file)
  try {
    const full = await toJpeg(img, 1280, 0.85)
    const thumb = await toJpeg(img, 360, 0.8)
    return { id: uid(), full, thumb }
  } finally {
    if ('close' in img) img.close()
  }
}

export async function storePhoto(file: Blob): Promise<string> {
  const { id, full, thumb } = await preparePhoto(file)
  await putPhoto(id, full, thumb)
  return id
}

/** Новая подборка появляется в хранилище целиком или не появляется при ошибке. */
export async function storeMealPhotos(files: File[]): Promise<string[]> {
  const batch = []
  for (const file of files) batch.push(await preparePhoto(file))
  const tx = (await db()).transaction('photos', 'readwrite')
  await Promise.all([...batch.map((photo) => tx.store.add(photo)), tx.done])
  return batch.map((photo) => photo.id)
}

/** Фото прогресса тела: 1280 px для ИИ и сравнения, 360 px — миниатюра. Только на устройстве. */
export async function storeBodyPhoto(file: Blob, date: string): Promise<void> {
  const img = await decode(file)
  await putBodyPhoto({ id: uid(), date, full: await toJpeg(img, 1280, 0.85), thumb: await toJpeg(img, 360, 0.8) })
}

export async function blobToBase64(b: Blob): Promise<string> {
  const buf = new Uint8Array(await b.arrayBuffer())
  let s = ''
  for (let i = 0; i < buf.length; i += 0x8000) s += String.fromCharCode(...buf.subarray(i, i + 0x8000))
  return btoa(s)
}

// ---------- Очередь анализа ----------

function recentContext(meals: Meal[]): string {
  return meals
    .map((m) => `- [${m.date} ${m.time}]: ${m.name} (${Math.round(m.calories)} ккал, Б:${Math.round(m.protein)} Ж:${Math.round(m.fat)} У:${Math.round(m.carbs)})`)
    .join('\n')
}

const staleMeal = 'Запись изменилась или удалена. Открой блюдо заново.'
const sameMeal = (expected: Meal, current?: Meal) => JSON.stringify(expected) === JSON.stringify(current)

/** Сохраняем исходный снимок формы только если запись с тех пор не менялась. */
export async function saveMealEdit(original: Meal, revised: Meal): Promise<void> {
  if (original.id !== revised.id) throw new Error(staleMeal)
  if (sameMeal(original, revised)) return
  const tx = (await db()).transaction(['meals', 'jobs'], 'readwrite')
  const meals = tx.objectStore('meals')
  if (!sameMeal(original, await meals.get(original.id))) throw new Error(staleMeal)
  await meals.put(revised)
  const jobs = tx.objectStore('jobs')
  for (const job of await jobs.getAll()) {
    if (job.refineMealId === original.id && job.status !== 'FAILED') {
      await jobs.put({ ...job, status: 'FAILED', error: 'Блюдо изменено вручную. Повтори уточнение, если оно актуально.' })
    }
  }
  await tx.done
  notifyJobsChanged()
}

function matchesAttempt(current: Job | undefined, expected: Job): boolean {
  return current?.status === expected.status && current.note === expected.note && current.attempt === expected.attempt
}

// Чтение и смена статуса в одной транзакции: одновременно проснувшиеся
// вкладки не могут дважды взять одну задачу, даже если нет Web Locks.
async function changeJob(job: Job, patch: Partial<Job>): Promise<boolean> {
  const tx = (await db()).transaction('jobs', 'readwrite')
  if (!matchesAttempt(await tx.store.get(job.id), job)) return false
  await tx.store.put({ ...job, ...patch })
  await tx.done
  notifyJobsChanged()
  return true
}

const interrupted = 'Ответ не получен. Провайдер мог принять запрос. Повтори вручную, если нужно.'
const staleAfter = 30 * 60_000
let recoveryTimer: ReturnType<typeof setTimeout> | undefined
let running: Promise<void> | undefined
let runAgain = false

/** Автоматически отправляем только ещё не отправленные задачи. При закрытии
 * вкладки браузер освобождает Web Lock. Оставшийся RUNNING требует решения
 * пользователя: провайдер уже мог обработать и тарифицировать запрос. */
export function runQueue(onDone?: (meal: Meal) => void): Promise<void> {
  if (running) {
    runAgain = true
    return running
  }
  running = (async () => {
    try {
      do {
        runAgain = false
        if (navigator.locks) {
          await navigator.locks.request('nutrilens-jobs', () => drainQueue(true, onDone))
        } else {
          await drainQueue(false, onDone)
        }
      } while (runAgain)
    } finally {
      running = undefined
    }
  })()
  return running
}

async function drainQueue(withLock: boolean, onDone?: (meal: Meal) => void): Promise<void> {
  clearTimeout(recoveryTimer)
  let wait = Infinity
  for (const job of await jobs()) {
    if (job.status !== 'RUNNING') continue
    // Старые версии и браузеры без Web Locks не позволяют проверить, жива
    // ли соседняя вкладка. Даём время на все тайм-ауты провайдера.
    const remaining = (job.startedAt ?? job.createdAt) + staleAfter - Date.now()
    if ((withLock && job.withLock) || remaining <= 0) {
      await changeJob(job, { status: 'FAILED', error: interrupted })
    } else {
      wait = Math.min(wait, remaining)
    }
  }
  if (Number.isFinite(wait) && typeof window !== 'undefined') {
    recoveryTimer = setTimeout(() => { runQueue(onDone).catch(() => {}) }, wait)
  }
  while (navigator.onLine !== false) {
    const next = (await jobs()).find(job => job.status === 'QUEUED')
    if (!next) return
    const claimed: Job = { ...next, status: 'RUNNING', startedAt: Date.now(), attempt: uid(), withLock, error: null }
    if (!await changeJob(next, claimed)) continue
    try {
      const meal = await processJob(claimed)
      if (meal) onDone?.(meal)
    } catch (e) {
      if (e instanceof Error && 'beforeSend' in e && e.beforeSend === true) {
        // Проверка доступности не прошла, ни одного платного запроса ещё
        // не было. Не крутим цикл до события сети или нажатия «Повторить».
        await changeJob(claimed, { status: 'QUEUED', error: e.message })
        return
      }
      await changeJob(claimed, { status: 'FAILED', error: (e as Error).message })
    }
  }
}

async function processJob(job: Job): Promise<Meal | undefined> {
  const settings = await getSettings()
  const existing = job.refineMealId ? await getMeal(job.refineMealId) : undefined
  if (job.refineMealId && !existing) throw new Error('Это блюдо уже удалено')
  const images: string[] = []
  for (const id of existing?.photoIds ?? job.photoIds) {
    const p = await getPhoto(id)
    if (!p) throw new Error('Не удалось прочитать все снимки. Выбери фотографии заново.')
    images.push(await blobToBase64(p.full))
  }
  const recent = recentContext((await recentMeals(10)).filter(m => m.id !== existing?.id))
  const currentResultContext = existing ? refinementContext(existing) : ''
  // Пока читали фотографии, телефон мог уйти в офлайн, а пользователь —
  // изменить запись. До вызова провайдера задание можно безопасно отложить.
  if (!matchesAttempt(await (await db()).get('jobs', job.id), job)) return
  if (navigator.onLine === false) {
    await changeJob(job, { status: 'QUEUED' })
    return
  }
  const r = await analyzeMeal(settings, {
    images,
    userContext: settings.userContext || 'не указано',
    note: job.note,
    recentMealsContext: recent,
    currentResultContext
  })
  if (!(r.calories > 0) || !Number.isFinite(r.calories)) throw new Error('Не удалось определить калорийность блюда. Уточни состав или вес.')
  if (existing && r.aiThoughts.includes(MISSING_MACROS) && !existing.aiThoughts.includes(MISSING_MACROS) &&
    existing.protein + existing.fat + existing.carbs > 0) {
    throw new Error('В уточнении нет полных БЖУ. Старая запись сохранена. Уточни состав или измени порцию вручную.')
  }
  const submitted = new Date(job.createdAt)
  const meal: Meal = {
    id: existing?.id ?? job.id,
    date: existing?.date ?? iso(submitted),
    time: existing?.time ?? nowTime(submitted),
    name: r.name,
    calories: r.calories,
    protein: r.protein,
    fat: r.fat,
    carbs: r.carbs,
    aiThoughts: r.aiThoughts,
    reasoning: r.reasoning,
    confidenceScore: r.confidenceScore,
    healthScore: r.healthScore,
    healthNote: r.healthNote,
    dailyGoalSnapshot: existing?.dailyGoalSnapshot ?? effectiveCalories(settings),
    createdAt: existing?.createdAt ?? job.createdAt,
    items: r.items,
    photoIds: existing?.photoIds ?? job.photoIds
  }
  // Удаление задачи и запись результата должны переживать перезапуск вместе.
  const tx = (await db()).transaction(['meals', 'jobs'], 'readwrite')
  const meals = tx.objectStore('meals')
  if (existing && !sameMeal(existing, await meals.get(existing.id))) throw new Error(staleMeal)
  const active = await tx.objectStore('jobs').get(job.id)
  if (!matchesAttempt(active, job)) throw new Error(staleMeal)
  await meals.put(meal)
  await tx.objectStore('jobs').delete(job.id)
  await tx.done
  notifyJobsChanged()
  return meal
}

export async function enqueueAnalysis(note: string, photoIds: string[], refineMealId?: string): Promise<void> {
  await putJob({ id: uid(), status: 'QUEUED', note, photoIds, createdAt: Date.now(), error: null, refineMealId })
}

export async function retryJob(job: Job, newNote?: string): Promise<void> {
  if (job.status === 'FAILED') await changeJob(job, { status: 'QUEUED', error: null, note: newNote ?? job.note })
}

// ---------- Чат с диетологом ----------

export async function sendChat(text: string): Promise<void> {
  const settings = await getSettings()
  await addChat({ id: uid(), role: 'user', text, createdAt: Date.now() })
  const today = iso(new Date())
  const meals = await mealsOn(today)
  const t = dayTotals(meals)
  const w = (await latestWeight())?.weight ?? null
  const body = await latestMeasurement()
  const g = effectiveGoals(settings, w, body)
  const bodyLine = bodyContext(settings, w, body)
  // Итог последнего чек-ина — помощник знает, что поменялось в плане и над чем неделя.
  const ci = g.plan ? await lastCheckin() : undefined
  // Оценка дня (только в режиме): части сегодня и средняя за 7 прошлых дней.
  let scoreLine = ''
  if (g.plan) {
    const act = await activityOn(today)
    const sc = scoreDay({ kcal: t.calories, protein: t.protein, workout: await workoutOn(today), steps: act?.steps ?? null, sleptWell: act?.sleptWell ?? null },
      { calories: g.plan.calories, protein: g.plan.protein, stepGoal: settings.stepGoal || SCORE.stepGoalDefault })
    const past = await dayGrades(iso(addDays(new Date(), -7)), iso(addDays(new Date(), -1)), settings)
    scoreLine = scoreContext(sc, true, past ? averageScore([...past.values()]) : null)
  }
  const remaining = Math.round(g.calories) - Math.round(t.calories)
  const week = await mealsBetween(iso(addDays(new Date(), -6)), iso(addDays(new Date(), -1)))
  const byDay = new Map<string, number>()
  week.forEach((m) => byDay.set(m.date, (byDay.get(m.date) ?? 0) + m.calories))
  const recentDays = [...byDay.entries()].sort().map(([d, k]) => `${d}: ${Math.round(k)} ккал`).join('\n')
  const system = [
    'Ты ИИ-диетолог в приложении NutriLens: дружелюбный, спокойный, конкретный. Видишь дневник пользователя.',
    '',
    `СЕЙЧАС: ${today} ${nowTime()}.`,
    `ПОЛЬЗОВАТЕЛЬ: ${settings.userContext || 'о себе ничего не написал'}${w != null ? `. Вес ${w.toFixed(1)} кг` : ''}.`,
    `ЦЕЛЬ: ${Math.round(g.calories)} ккал/день${g.plan ? ' (режим «Сжигание жира»: калории и БЖУ посчитаны автоматически по весу и дневнику и этапу программы, меняется только на недельном чек-ине — не предлагай менять цель вручную; в перерыве и удержании калории на уровне расхода — это часть плана, не срыв)' : ''}. Сегодня съедено ${Math.round(t.calories)} ккал, ${remaining >= 0 ? `осталось ${remaining}` : `перебор ${-remaining}`} ккал. ` +
      `БЖУ сегодня: Б ${Math.round(t.protein)}/${g.protein} г, Ж ${Math.round(t.fat)}/${g.fat} г, У ${Math.round(t.carbs)}/${g.carbs} г (съедено/цель).`,
    bodyLine ? `СОСТАВ ТЕЛА: ${bodyLine}` : '',
    g.plan && settings.program ? `ПРОГРАММА: ${programContext(settings.program, today)}` : '',
    ci ? `ЧЕК-ИН: ${checkinContext(ci)}` : '',
    scoreLine ? `ОЦЕНКА ДНЯ (калории, белок, движение — силовая или шаги, сон 8 часов): ${scoreLine}` : '',
    `СЕГОДНЯ В ДНЕВНИКЕ: ${meals.map((m) => `${m.name} — ${Math.round(m.calories)} ккал`).join('; ') || 'пока ничего'}.`,
    recentDays ? `ПОСЛЕДНИЕ ДНИ:\n${recentDays}` : '',
    '',
    'Как отвечать:',
    '- Опирайся на цифры выше: остаток калорий, недобор или перебор по БЖУ, время дня. Не проси данные, которые уже есть.',
    '- Совет — конкретный: продукт, примерная порция в граммах и её ккал/белок. Без общих слов.',
    '- Коротко: 2–6 предложений или короткий список. Markdown можно, таблицы — нет.',
    '- Не осуждай выбор еды. Не ставь диагнозов и не назначай лечение; при признаках расстройства пищевого поведения мягко посоветуй специалиста.'
  ].join('\n')
  const history = (await chatHistory()).slice(-12).map((m) => ({ role: m.role, text: m.text }))
  const reply = await chat(settings, { system, history })
  await addChat({ id: uid(), role: 'model', text: reply, createdAt: Date.now() })
}

// ---------- Бэкап: формат совместим с Android NutriLens ----------

interface BrowserSnapshot {
  file: Blob
  // Снимки блюд неизменяемы и уже хранятся на устройстве. Сохраняем их привязку к записям.
  photos: Map<string, string[]>
}

async function snapshot(): Promise<BrowserSnapshot> {
  const d = await db()
  const tx = d.transaction(['settings', 'meals', 'favorites', 'weights', 'measurements', 'water',
    'workouts', 'habits', 'checkins', 'activity', 'chat', 'recipes'], 'readonly')
  const s = { ...DEFAULT_SETTINGS, ...await tx.objectStore('settings').get(1) }
  const meals = await tx.objectStore('meals').getAll()
  const checkins = await tx.objectStore('checkins').getAll()
  const lastCheckInDate = [s.program?.resumedAt, checkins.at(-1)?.date].filter(Boolean).sort().at(-1)
  const data = {
    settings: {
      id: 1,
      apiMode: s.provider === 'gemini' ? 'free' : 'simple', dailyGoal: s.dailyGoal, proteinGoal: s.proteinGoal, fatGoal: s.fatGoal,
      carbsGoal: s.carbsGoal, userContext: s.userContext, leaderboardNickname: s.nickname,
      heightCm: s.heightCm, sex: s.sex, targetFatPercent: s.targetFatPercent,
      // План режима «Сжигание жира»: целиком для веба и плоскими полями, как их
      // пишет Android. Старые версии эти поля просто не знают.
      fatPlan: s.fatPlan,
      ...fatPlanToFlat(livePlan(s) ?? s.fatPlan),
      lastCheckInDate,
      // День чек-ина — ISO 1..7 (1 — понедельник, 7 — воскресенье), как java.time.DayOfWeek.
      checkinWeekday: s.checkinWeekday,
      workoutGoal: s.workoutGoal,
      // Темп программы (3.28) — то же поле, что у Android.
      fatBurnPace: s.fatBurnPace ?? null,
      // Шаги (3.23): цель и включена ли плитка.
      stepGoal: s.stepGoal,
      stepsEnabled: s.stepsEnabled,
      // Программа с этапами (3.24): блоки, перерывы, удержание — целиком.
      program: s.program
    },
    meals: meals.map(({ items: _i, photoIds: _p, ...m }) => m),
    meal_items: meals.flatMap((m) => m.items.map((i) => ({ ...i, mealId: m.id }))),
    favorites: await tx.objectStore('favorites').getAll(),
    weights: await tx.objectStore('weights').getAll(),
    body_measurements: await tx.objectStore('measurements').getAll(),
    water: await tx.objectStore('water').getAll(),
    workouts: await tx.objectStore('workouts').getAll(),
    habits: (await tx.objectStore('habits').getAll()).map((h) => ({ date: h.date, habitId: h.habitId })),
    checkins,
    // Активность по дням (3.23): шаги, источник и «поспал 8 часов».
    daily_activity: (await tx.objectStore('activity').getAll()).map((a) => ({ date: a.date, steps: a.steps, stepsSource: a.stepsSource, sleptWell: a.sleptWell })),
    chat_history: (await tx.objectStore('chat').getAll()).map((c) => ({ role: c.role, text: c.text })),
    // Рецепты — тем же форматом читает и Android-приложение. Обложки-фото не
    // переносятся (фото живут отдельно), ссылки-превью остаются.
    recipes: (await tx.objectStore('recipes').getAll()).map((r) => ({ ...r, cover: r.cover?.startsWith('photo:') ? null : r.cover })),
    version: 1,
    source: 'nutrilens-web'
  }
  await tx.done
  checkBackup(data)
  return {
    file: new Blob([JSON.stringify(data)], { type: 'application/json' }),
    photos: new Map(meals.map(meal => [meal.id, meal.photoIds]))
  }
}

export async function exportBackup(): Promise<Blob> {
  return (await snapshot()).file
}

interface ArchiveSchema extends DBSchema {
  copies: { key: number; value: BrowserSnapshot }
}

let archives: Promise<IDBPDatabase<ArchiveSchema>> | undefined
function archiveDb() {
  return archives ??= openDB<ArchiveSchema>('nutrilens-local-backups', 1, {
    upgrade(database) { database.createObjectStore('copies') }
  })
}

export async function localBackupDates(): Promise<number[]> {
  return (await (await archiveDb()).getAllKeys('copies')).reverse()
}

const INTERVAL = 3 * 24 * 60 * 60 * 1000

// Проверяем при старте и возврате в приложение, в том числе после офлайн-перерыва.
export async function backupIfDue(now = Date.now()): Promise<void> {
  const settings = await getSettings()
  if (!settings.onboarded || settings.autoBackups === false) return
  const last = (await localBackupDates())[0]
  if (last && now - last < INTERVAL) return
  const copy = await snapshot()
  const tx = (await archiveDb()).transaction('copies', 'readwrite')
  try {
    // Другая вкладка могла успеть сохранить данные, пока мы читали дневник.
    const times = (await tx.store.getAllKeys()).reverse()
    if (!times.length || now - times[0] >= INTERVAL) {
      await tx.store.add(copy, now)
      for (const old of times.slice(2)) await tx.store.delete(old)
    }
    await tx.done
  } catch (error) {
    try { tx.abort() } catch { /* запись уже отменена */ }
    await tx.done.catch(() => {})
    throw error
  }
  notifyChanged()
}

export async function restoreLocalBackup(time: number): Promise<number> {
  const copy = await (await archiveDb()).get('copies', time)
  if (!copy) throw new Error('Этой копии уже нет')
  return importBackup(copy.file, copy.photos)
}

type Row = Record<string, unknown>

function checkBackup(root: Row) {
  function requireValid(condition: unknown): asserts condition {
    if (!condition) throw new Error('Файл неполный или повреждён. Дневник оставлен без изменений.')
  }
  const record = (v: unknown): v is Row => !!v && typeof v === 'object' && !Array.isArray(v)
  const number = (v: unknown) => typeof v === 'number' && Number.isFinite(v) && v >= 0
  requireValid(record(root) && ('settings' in root) && (root.settings === null || record(root.settings)))
  requireValid(!('source' in root) || ['nutrilens-web', 'nutrilens-android'].includes(String(root.source)))
  requireValid(!('version' in root) || root.version === 1)
  if (record(root.settings)) {
    const s = root.settings
    requireValid(s.dailyGoal == null || (number(s.dailyGoal) && Number(s.dailyGoal) > 0))
    for (const k of ['proteinGoal', 'fatGoal', 'carbsGoal', 'targetFatPercent']) requireValid(s[k] == null || number(s[k]))
  }
  const mealIds = new Set<string>()
  const required = ['meals', 'favorites', 'weights', 'water', 'workouts', 'habits']
  const optional = ['meal_items', 'chat_history', 'recipes', 'body_measurements', 'checkins', 'daily_activity']
  for (const key of [...required, ...optional]) {
    if (optional.includes(key) && !(key in root)) continue
    const entries = root[key]
    requireValid(Array.isArray(entries))
    const seen = new Set<string>()
    for (const entry of entries) {
      requireValid(record(entry))
      if (!['favorites', 'recipes', 'meal_items', 'chat_history'].includes(key)) {
        const d = entry.date
        requireValid(typeof d === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(d))
        const date = new Date(d + 'T00:00:00Z')
        requireValid(Number.isFinite(date.getTime()) && date.toISOString().startsWith(d))
        if (key !== 'meals' && key !== 'habits') {
          requireValid(!seen.has(d))
          seen.add(d)
        }
      }
      if (['meals', 'favorites', 'meal_items'].includes(key)) {
        requireValid(typeof entry.name === 'string' && ['calories', 'protein', 'fat', 'carbs'].every(k => number(entry[k])))
      }
      if (['meals', 'favorites', 'recipes'].includes(key)) {
        requireValid(typeof entry.id === 'string' && !!entry.id && !seen.has(entry.id))
        seen.add(entry.id)
        if (key === 'meals') mealIds.add(entry.id)
      }
      if (key === 'meal_items') requireValid(mealIds.has(String(entry.mealId)) && number(entry.weightG))
      if (key === 'weights') requireValid(number(entry.weight) && Number(entry.weight) > 0)
      if (key === 'water') requireValid(number(entry.ml))
      if (key === 'workouts') requireValid(typeof entry.done === 'boolean')
      if (key === 'habits') requireValid(typeof entry.habitId === 'string')
      if (key === 'recipes') requireValid(typeof entry.title === 'string' && Array.isArray(entry.ingredients))
      if (key === 'chat_history') requireValid(typeof entry.text === 'string')
      if (key === 'checkins') requireValid(number(entry.weight) && parseCheckin(entry))
      if (key === 'body_measurements') requireValid(number(entry.fatPercent))
      if (key === 'daily_activity') requireValid(entry.steps == null || number(entry.steps))
    }
  }
}

/** Импорт бэкапа из Android или веба. Заменяет данные на устройстве. */
export async function importBackup(file: Blob, photos?: Map<string, string[]>): Promise<number> {
  let root: Record<string, unknown>
  try {
    root = JSON.parse(await file.text())
  } catch {
    throw new Error('Это не файл бэкапа NutriLens')
  }
  if (!root || !Array.isArray(root.meals)) throw new Error('В файле нет дневника NutriLens')
  if ('check_ins' in root) root.checkins = root.check_ins
  if ('day_activity' in root) root.daily_activity = root.day_activity
  checkBackup(root)
  const d = await db()
  const items = new Map<string, Meal['items']>()
  for (const raw of (root.meal_items as Record<string, unknown>[] | undefined) ?? []) {
    const id = String(raw.mealId ?? '')
    const list = items.get(id) ?? []
    list.push({
      name: String(raw.name ?? ''), weightG: Number(raw.weightG ?? 0), calories: Number(raw.calories ?? 0),
      protein: Number(raw.protein ?? 0), fat: Number(raw.fat ?? 0), carbs: Number(raw.carbs ?? 0),
      breakdown: String(raw.breakdown ?? ''), portionBasis: String(raw.portionBasis ?? ''),
      calorieDensity: Number(raw.calorieDensity ?? 0)
    })
    items.set(id, list)
  }
  // Замеры тела: старые бэкапы их не содержат — тогда текущие не трогаем.
  const body = Array.isArray(root.body_measurements) ? parseMeasurements(root.body_measurements) : null
  // Чек-ины: как замеры — нет в файле (старый бэкап) — текущие не трогаем.
  const cis = Array.isArray(root.checkins) ? (root.checkins as unknown[]).map(parseCheckin).filter((c): c is CheckIn => c != null) : null
  // Активность: нет в файле (бэкап до 3.23) — текущие записи не трогаем.
  const acts = Array.isArray(root.daily_activity) ? (root.daily_activity as unknown[]).map(parseActivity).filter((a): a is DayActivity => a != null) : null
  const meals = root.meals as Record<string, unknown>[]
  const tx = d.transaction(['meals', 'favorites', 'weights', 'water', 'workouts', 'habits', 'settings', 'chat', 'measurements', 'checkins', 'activity', 'recipes', 'jobs'], 'readwrite')
  try {
    if ((await tx.objectStore('jobs').getAll()).some(j => j.status !== 'FAILED')) {
      throw new Error('Дождись завершения анализа и повтори импорт')
    }
    await tx.objectStore('jobs').clear()
    const previousMeals = new Map((await tx.objectStore('meals').getAll()).map(meal => [meal.id, meal]))
    for (const recipe of (root.recipes as Recipe[] | undefined) ?? []) {
      await tx.objectStore('recipes').put(recipe)
    }
    if (acts) {
      await tx.objectStore('activity').clear()
      for (const a of acts) await tx.objectStore('activity').put(a)
    }
    if (body) {
      await tx.objectStore('measurements').clear()
      for (const m of body) await tx.objectStore('measurements').put(m)
    }
    if (cis) {
      await tx.objectStore('checkins').clear()
      for (const c of cis) await tx.objectStore('checkins').put(c)
    }
    await Promise.all(['meals', 'favorites', 'weights', 'water', 'workouts', 'habits', 'chat'].map((s) => tx.objectStore(s as 'meals').clear()))
    for (const m of meals) {
      const id = String(m.id ?? uid())
      await tx.objectStore('meals').put({
        id,
        date: String(m.date), time: String(m.time ?? '12:00'), name: String(m.name ?? 'Приём пищи'),
        calories: Number(m.calories ?? 0), protein: Number(m.protein ?? 0), fat: Number(m.fat ?? 0), carbs: Number(m.carbs ?? 0),
        aiThoughts: String(m.aiThoughts ?? ''), reasoning: String(m.reasoning ?? ''),
        confidenceScore: Number(m.confidenceScore ?? 0),
        healthScore: m.healthScore == null ? null : Number(m.healthScore),
        healthNote: m.healthNote == null ? null : String(m.healthNote),
        dailyGoalSnapshot: m.dailyGoalSnapshot == null ? null : Number(m.dailyGoalSnapshot),
        createdAt: Number(m.createdAt ?? Date.now()),
        items: items.get(id) ?? (root.meal_items == null ? previousMeals.get(id)?.items ?? [] : []),
        photoIds: photos?.get(id) ?? previousMeals.get(id)?.photoIds ?? []
      })
    }
    for (const f of (root.favorites as Record<string, unknown>[] | undefined) ?? []) {
      await tx.objectStore('favorites').put({
        id: String(f.id ?? uid()), name: String(f.name), calories: Number(f.calories ?? 0),
        protein: Number(f.protein ?? 0), fat: Number(f.fat ?? 0), carbs: Number(f.carbs ?? 0)
      })
    }
    for (const w of (root.weights as { date: string; weight: number }[] | undefined) ?? []) await tx.objectStore('weights').put({ date: w.date, weight: Number(w.weight) })
    for (const w of (root.water as { date: string; ml: number }[] | undefined) ?? []) await tx.objectStore('water').put({ date: w.date, ml: Number(w.ml) })
    for (const w of (root.workouts as { date: string; done: boolean }[] | undefined) ?? []) await tx.objectStore('workouts').put({ date: w.date, done: !!w.done })
    for (const h of (root.habits as { date: string; habitId: string }[] | undefined) ?? []) await tx.objectStore('habits').put({ key: `${h.date}:${h.habitId}`, date: h.date, habitId: h.habitId })
    let t = Date.now() - 100000
    for (const c of (root.chat_history as { role: string; text: string }[] | undefined) ?? []) {
      if (!c?.text) continue
      await tx.objectStore('chat').put({ id: uid(), role: c.role === 'user' ? 'user' : 'model', text: c.text, createdAt: t++ })
    }
    const s = root.settings as Record<string, unknown> | null
    if (s) {
      const current = await tx.objectStore('settings').get(1)
      await tx.objectStore('settings').put({
        ...DEFAULT_SETTINGS,
        ...current,
        id: 1,
        provider: ['free', 'gemini'].includes(String(s.analysisMode ?? s.apiMode)) ? 'gemini' : 'nanogpt',
        dailyGoal: Number(s.dailyGoal ?? 2000),
        proteinGoal: s.proteinGoal == null ? null : Number(s.proteinGoal),
        fatGoal: s.fatGoal == null ? null : Number(s.fatGoal),
        carbsGoal: s.carbsGoal == null ? null : Number(s.carbsGoal),
        userContext: String(s.userContext ?? ''),
        nickname: String(s.leaderboardNickname ?? current?.nickname ?? ''),
        heightCm: optNum(s.heightCm, current?.heightCm),
        sex: s.sex === 'male' || s.sex === 'female' ? s.sex : (current?.sex ?? null),
        targetFatPercent: 'targetFatPercent' in s
          ? (s.targetFatPercent == null ? null : Math.min(FAT_TARGET_MAX, Math.max(FAT_TARGET_MIN, Number(s.targetFatPercent))))
          : (current?.targetFatPercent ?? null),
        // Веб-план, иначе Android-поля; старый бэкап без плана — null, и план
        // пересчитается по импортированным данным.
        fatPlan: parseFatPlan(s.fatPlan) ?? fatPlanFromFlat(s),
        checkinWeekday: intIn(s.checkInWeekday ?? s.checkinWeekday, 1, 7) ?? current?.checkinWeekday ?? CHECKIN.weekdayDefault,
        workoutGoal: intIn(s.workoutGoal, CHECKIN.workoutGoalMin, CHECKIN.workoutGoalMax) ?? current?.workoutGoal ?? CHECKIN.workoutGoalDefault,
        stepGoal: s.stepGoal != null && Number.isFinite(Number(s.stepGoal)) ? clampStepGoal(Number(s.stepGoal)) : (current?.stepGoal ?? SCORE.stepGoalDefault),
        stepsEnabled: typeof s.stepsEnabled === 'boolean' ? s.stepsEnabled : (current?.stepsEnabled ?? false),
        fatBurnPace: parsePace(s.fatBurnPace) ?? current?.fatBurnPace ?? null,
        // Программы нет в файле (бэкап до 3.24) — null: при запуске она создастся
        // из импортированных замеров и чек-инов, как у тех, кто обновился.
        program: parseProgram(s.program ?? s.fatBurnProgram, s.sex === 'female', s.lastCheckInDate),
        onboarded: true
      })
    }
    await tx.done
  } catch (error) {
    try { tx.abort() } catch { /* IndexedDB уже откатил запись */ }
    await tx.done.catch(() => {})
    throw error
  }
  notifyChanged()
  return meals.length
}

const intIn = (v: unknown, lo: number, hi: number): number | null => {
  const n = Number(v)
  return v != null && Number.isInteger(n) && n >= lo && n <= hi ? n : null
}

const optNum = (v: unknown, fallback: number | null | undefined): number | null => {
  const n = Number(v)
  return v != null && Number.isFinite(n) && n > 0 ? n : (fallback ?? null)
}

function parseMeasurements(list: unknown[]): BodyMeasurement[] {
  const out: BodyMeasurement[] = []
  for (const raw of list as Record<string, unknown>[]) {
    const date = String(raw?.date ?? '')
    const fat = Number(raw?.fatPercent)
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) || !Number.isFinite(fat)) continue
    const m: BodyMeasurement = { date, waistCm: Number(raw.waistCm ?? 0), neckCm: Number(raw.neckCm ?? 0), fatPercent: fat }
    if (raw.hipsCm != null && Number.isFinite(Number(raw.hipsCm))) m.hipsCm = Number(raw.hipsCm)
    if (raw.manualFatPercent != null && Number.isFinite(Number(raw.manualFatPercent))) m.manualFatPercent = Number(raw.manualFatPercent)
    out.push(m)
  }
  return out
}
