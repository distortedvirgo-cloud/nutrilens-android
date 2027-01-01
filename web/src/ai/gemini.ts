import { finalize } from './mealSanity'
export { finalize }
// Gemini из браузера: тот же запрос, схема ответа и пост-обработка, что в
// Android (GeminiApi.kt + MealSanity.kt). Ключ хранится только на устройстве.
import { buildMealAnalysisPrompt } from './prompt'
import type { MealItem } from '../data/db'

const MODEL = 'gemini-3.1-flash-lite'
const BASE = 'https://generativelanguage.googleapis.com/v1beta/models'
import { fetchText } from './net'

export interface AnalysisResult {
  name: string
  calories: number
  protein: number
  fat: number
  carbs: number
  aiThoughts: string
  reasoning: string
  confidenceScore: number
  healthScore: number | null
  healthNote: string | null
  items: MealItem[]
}

export const SAFETY = ['HARM_CATEGORY_HATE_SPEECH', 'HARM_CATEGORY_SEXUALLY_EXPLICIT', 'HARM_CATEGORY_DANGEROUS_CONTENT', 'HARM_CATEGORY_HARASSMENT']
  .map((category) => ({ category, threshold: 'BLOCK_NONE' }))

const S = { type: 'STRING' }, N = { type: 'NUMBER' }
const SCHEMA = {
  type: 'OBJECT',
  properties: {
    name: S, calories: N, protein: N, fat: N, carbs: N, aiThoughts: S, reasoning: S,
    clarification: S, confidence_score: N, balance_support: S, health_score: N, health_note: S,
    items: {
      type: 'ARRAY',
      items: {
        type: 'OBJECT',
        properties: {
          name: S, estimated_weight_g: N, portion_basis: S, calorie_density: N,
          nutrition_source: S, protein_per_100g: N, fat_per_100g: N, carbs_per_100g: N,
          calories: N, protein: N, fat: N, carbs: N, breakdown: S
        },
        // Сначала чем оценён вес и расчёт, потом числа — модель считает, а не подгоняет.
        propertyOrdering: ['name', 'portion_basis', 'estimated_weight_g', 'nutrition_source', 'calorie_density', 'protein_per_100g', 'fat_per_100g', 'carbs_per_100g', 'breakdown', 'calories', 'protein', 'fat', 'carbs'],
        required: ['name', 'estimated_weight_g', 'portion_basis', 'calorie_density', 'calories', 'protein', 'fat', 'carbs', 'breakdown']
      }
    }
  },
  propertyOrdering: ['reasoning', 'items', 'name', 'calories', 'protein', 'fat', 'carbs', 'aiThoughts', 'clarification', 'confidence_score', 'balance_support', 'health_score', 'health_note'],
  required: ['name', 'calories', 'protein', 'fat', 'carbs', 'aiThoughts', 'reasoning', 'confidence_score', 'items']
}

// Бесплатный тир Gemini режет запросы в минуту (RPM) и в сутки (RPD, сброс в
// полночь по Тихоокеанскому времени), квоты — на каждую модель отдельно.
// Минутный лимит — ждём retryDelay и повторяем; суточный — резервная модель.
const RESERVE_MODEL = 'gemini-flash-latest'
export const DAILY_LIMIT = 'Дневной лимит бесплатного Gemini исчерпан'
const EXHAUSTED_KEY = 'nl-gemini-exhausted'

const pacificDate = () => new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Los_Angeles' }).format(new Date())

/** Местное время сброса суточной квоты (полночь по Тихоокеанскому). */
export function dailyResetTime(): string {
  const parts = new Intl.DateTimeFormat('en-GB', { timeZone: 'America/Los_Angeles', hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23' })
    .formatToParts(new Date())
  const get = (t: string) => Number(parts.find((p) => p.type === t)?.value ?? 0)
  const left = 86400 - (get('hour') * 3600 + get('minute') * 60 + get('second'))
  return new Date(Date.now() + left * 1000).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })
}

class DailyQuotaError extends Error {}

const USAGE_KEY = 'nl-gemini-usage'

/** Сколько запросов к Gemini ушло за текущие «сутки Google» и упёрлись ли в лимит. */
export function usageToday(): { count: number; exhausted: boolean } {
  try {
    const u = JSON.parse(localStorage.getItem(USAGE_KEY) ?? '{}')
    return { count: u.date === pacificDate() ? u.count ?? 0 : 0, exhausted: localStorage.getItem(EXHAUSTED_KEY) === pacificDate() }
  } catch {
    return { count: 0, exhausted: false }
  }
}

function countRequest() {
  try {
    const today = pacificDate()
    const u = JSON.parse(localStorage.getItem(USAGE_KEY) ?? '{}')
    localStorage.setItem(USAGE_KEY, JSON.stringify({ date: today, count: (u.date === today ? u.count ?? 0 : 0) + 1 }))
  } catch { /* приватный режим */ }
}

const sleep = (ms: number, signal?: AbortSignal) => new Promise<void>((res, rej) => {
  const t = setTimeout(res, ms)
  signal?.addEventListener('abort', () => { clearTimeout(t); rej(new Error('Отменено')) })
})

function friendly(status: number, text: string): string {
  if ((status === 400 || status === 403) && /location|region.*not supported/i.test(text)) return 'Google ограничил доступ к Gemini в этой сети. В профиле можно выбрать NanoGPT со своим ключом.'
  if (/safety|blocked/i.test(text)) return 'Запрос заблокирован фильтрами безопасности Gemini'
  if (status === 400 && /API_KEY_INVALID|API key/i.test(text)) return 'Ключ Gemini не подходит — проверь его в Профиле'
  if (status === 403) return 'Ключ Gemini не подходит или API не включён'
  if (status === 404) return 'Модель Gemini не найдена'
  if (status === 500 || status === 503) return 'Серверы Gemini перегружены — попробуй чуть позже'
  return `Gemini ${status}: ${text.slice(0, 200)}`
}

async function postModel(model: string, apiKey: string, body: unknown, signal?: AbortSignal): Promise<string> {
  let minuteRetries = 0, serverRetries = 0
  for (;;) {
    const resp = await fetchText(`${BASE}/${model}:generateContent`, {
      method: 'POST', referrerPolicy: 'strict-origin',
      headers: { 'Content-Type': 'application/json', 'x-goog-api-key': apiKey.trim() },
      body: JSON.stringify(body),
      signal
    }, 150_000, 'Gemini')
    const text = resp.text
    if (resp.ok) { countRequest(); return text }
    if (resp.status === 429) {
      const perDay = /PerDay/i.test(text) && !/PerMinute/i.test(text)
      if (perDay) throw new DailyQuotaError(`${DAILY_LIMIT} — обновится в ${dailyResetTime()}`)
      const wait = Number(/"retryDelay"\s*:\s*"(\d+)/.exec(text)?.[1] ?? 20)
      if (minuteRetries < 2 && wait <= 45) { minuteRetries++; await sleep(wait * 1000 + 500, signal); continue }
      throw new Error('Бесплатный Gemini: слишком много запросов подряд — подожди минуту')
    }
    if ((resp.status === 500 || resp.status === 503) && serverRetries < 1) { serverRetries++; await sleep(2500, signal); continue }
    throw new Error(friendly(resp.status, text))
  }
}

/** Общий вызов generateContent с учётом лимитов бесплатного тира (рецепты, анализ, чат). */
export async function post(apiKey: string, body: unknown, signal?: AbortSignal): Promise<string> {
  if (!apiKey.trim()) throw new Error('Укажи ключ Gemini в Профиле → Нейросеть')
  const today = pacificDate()
  let exhausted = false
  try { exhausted = localStorage.getItem(EXHAUSTED_KEY) === today } catch { /* приватный режим */ }
  const models = exhausted ? [RESERVE_MODEL] : [MODEL, RESERVE_MODEL]
  let dailyErr: Error | null = null
  let text = ''
  for (const model of models) {
    try {
      text = await postModel(model, apiKey, body, signal)
      dailyErr = null
      break
    } catch (e) {
      if (e instanceof DailyQuotaError) {
        if (model === MODEL) { try { localStorage.setItem(EXHAUSTED_KEY, today) } catch { /* ignore */ } }
        dailyErr = e
        continue
      }
      throw dailyErr ?? e
    }
  }
  if (dailyErr || !text) throw dailyErr ?? new Error('Пустой ответ модели')
  const json = JSON.parse(text)
  const out = (json.candidates?.[0]?.content?.parts ?? [])
    .map((p: { text?: string }) => p.text ?? '')
    .join('')
    .trim()
  if (!out) throw new Error('Пустой ответ модели')
  return out
}

export const stripFence = (s: string) => s.replace(/^```(?:json)?\s*/i, '').replace(/```\s*$/, '').trim()
export async function analyzeMealGemini(opts: {
  apiKey: string
  images: string[] // base64 JPEG без префикса
  userContext: string
  note: string
  recentMealsContext: string
  currentResultContext?: string
  signal?: AbortSignal
}): Promise<AnalysisResult> {
  const prompt = buildMealAnalysisPrompt(opts.userContext, opts.note, opts.recentMealsContext, opts.images.length, opts.currentResultContext ?? '')
  const body = {
    contents: [{ parts: [{ text: prompt }, ...opts.images.map((data) => ({ inline_data: { mime_type: 'image/jpeg', data } }))] }],
    generationConfig: { responseMimeType: 'application/json', responseSchema: SCHEMA },
    safetySettings: SAFETY
  }
  const text = await post(opts.apiKey, body, opts.signal)
  let parsed: Record<string, unknown>
  try {
    parsed = JSON.parse(stripFence(text))
  } catch {
    throw new Error('ИИ вернул непонятный ответ — попробуй ещё раз')
  }
  return finalize(parsed)
}

export async function chatGemini(opts: {
  apiKey: string
  system: string
  history: { role: 'user' | 'model'; text: string }[]
  signal?: AbortSignal
}): Promise<string> {
  const body = {
    system_instruction: { parts: [{ text: opts.system }] },
    contents: opts.history.map((m) => ({ role: m.role, parts: [{ text: m.text }] })),
    safetySettings: SAFETY
  }
  return post(opts.apiKey, body, opts.signal)
}

/** Быстрая проверка ключа: список моделей. */
export async function checkKey(apiKey: string): Promise<true | string> {
  try {
    const r = await fetchText(`${BASE}?pageSize=1`, { referrerPolicy: 'strict-origin', headers: { 'x-goog-api-key': apiKey.trim() } }, 20_000, 'Gemini')
    return r.ok || friendly(r.status, r.text)
  } catch (e) {
    return (e as Error).message
  }
}
