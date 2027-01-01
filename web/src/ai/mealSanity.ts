import type { AnalysisResult } from './gemini'
import type { MealItem } from '../data/db'
import { CHECK_ESTIMATE, MISSING_ENERGY, MISSING_MACROS, macroCalories } from '../data/mealPortion'
import { macroBalance, mealScore } from './mealScore'
import { foodKey, referenceFor } from './foodReference'

// Keep absence distinct from a measured zero until after all checks.
type Raw = Record<string, unknown>
const value = (v: unknown) => {
  const n = typeof v === 'number' ? v : typeof v === 'string' && v.trim() ? Number(v) : NaN
  return Number.isFinite(n) && n >= 0 ? n : NaN
}
const clean = (v: unknown) => value(v) || 0
const round1 = (v: number) => Math.round(v * 10) / 10
const text = (v: unknown) => Array.isArray(v) ? v.filter(Boolean).join('\n') : String(v ?? '')
const close = (a: number, b: number) => Math.abs(a - b) <= Math.max(3, b * .05)
const mismatch = (kcal: number, macros: number) =>
  macros > 0 && kcal > 0 && Math.abs(kcal - macros) > Math.max(30, kcal * .25)
const nutrients = ['protein', 'fat', 'carbs'] as const
type Macro = typeof nutrients[number]

function checkItem(r: Raw) {
  const weight = clean(r.estimated_weight_g), density = clean(r.calorie_density)
  const source = r.nutrition_source
  const supplied = source === 'label' || source === 'user'
  const scaled = (key: Macro) => {
    const per100 = value(r[key + '_per_100g'])
    return supplied && weight > 0 && per100 <= 100 ? per100 * weight / 100 : value(r[key])
  }
  const raw = { protein: scaled('protein'), fat: scaled('fat'), carbs: scaled('carbs') }
  const full = nutrients.every(key => Number.isFinite(raw[key]))
  const portion = clean(weight * density / 100)
  const kcal = clean(r.calories) || portion || (full ? clean(macroCalories(raw)) : 0)
  const conflict = portion > 0 && !close(kcal, portion)
  const name = text(r.name).trim()
  const ref = !supplied && weight > 0 ? referenceFor(name) : undefined
  const typical = (ref?.kcal ?? 0) * weight / 100
  const unusual = typical > 0 && kcal > 0 && Math.abs(kcal - typical) > Math.max(40, .4 * typical)
  const notes = [
    kcal <= 0 && MISSING_ENERGY,
    !full && MISSING_MACROS,
    source === 'label' ? 'По этикетке.' : source === 'user' ? 'По вашим данным.' : ref && 'Оценка ИИ сверена со справочником USDA.',
    !conflict && kcal > 0 && full && text(r.breakdown).trim()
  ]
  const item: MealItem = {
    name, weightG: weight || (density > 0 ? clean(kcal / density * 100) : 0),
    calorieDensity: density, calories: kcal,
    protein: clean(raw.protein), fat: clean(raw.fat), carbs: clean(raw.carbs),
    breakdown: notes.filter(Boolean).join(' '), portionBasis: text(r.portion_basis)
  }
  return { item, raw, full, conflict, unusual }
}

/** Same rules and regression fixtures as Android MealSanity.kt. */
export function finalize(raw: Raw): AnalysisResult {
  const input = Array.isArray(raw.items) ? raw.items : []
  const rows = input.map(i => checkItem(i ?? {})).filter(r => r.item.name || r.item.calories > 0)
  const items = rows.map(r => r.item)
  const sum = items.reduce((s, i) => s + i.calories, 0)
  const total = clean(raw.calories)
  const full = nutrients.every(key => Number.isFinite(value(raw[key])))
  const energy = full ? clean(macroCalories({ protein: value(raw.protein), fat: value(raw.fat), carbs: value(raw.carbs) })) : 0
  const duplicate = new Set(items.map(i => JSON.stringify([foodKey(i.name), i.weightG, i.calories]))).size < items.length
  const consistent = !duplicate && rows.length > 0 && rows.length === input.length &&
    rows.every(r => r.item.calories > 0 && !r.conflict)
  const drift = total > 0 && sum > 0 && Math.abs(total - sum) > Math.max(30, total * .10)
  const macroSum = items.reduce((s, i) => s + macroCalories(i), 0)
  const backed = consistent && rows.every(r => r.full) && macroSum > 0 && !mismatch(sum, macroSum)
  const useSum = consistent && drift && (
    (energy > 0 && close(energy, sum) && !close(energy, total)) ||
    (backed && mismatch(total, energy) && items.length > 1)
  )
  const calories = useSum ? sum : total || (consistent ? sum : energy)
  const single = items.length === 1 ? items[0] : undefined
  const expected = single && single.calorieDensity ? single.weightG * single.calorieDensity / 100 : 0
  const confirmsPortion = single && expected > 0 && total > 0 && !close(single.calories, expected) &&
    close(total, expected) && foodKey(single.name) === foodKey(text(raw.name))
  const useMacros = backed && close(sum, calories) &&
    (useSum || mismatch(calories, energy) || (full && energy === 0))
  const canFill = consistent && !drift && close(sum, calories)
  const macro = (key: Macro) => {
    if (!useMacros && Number.isFinite(value(raw[key]))) return value(raw[key])
    if (useMacros || (canFill && rows.every(r => Number.isFinite(r.raw[key])))) {
      return items.reduce((s, i) => s + i[key], 0)
    }
    return NaN
  }
  const macros = { protein: macro('protein'), fat: macro('fat'), carbs: macro('carbs') }
  const missing = !nutrients.every(key => Number.isFinite(macros[key]))
  const conflict = rows.some(r => r.conflict)
  function reason() {
    if (duplicate) return 'Одинаковые позиции могут быть разными ракурсами. Уточните число порций.'
    if (conflict) return 'Вес и калорийность на 100 г расходятся с порцией. Уточните вес или этикетку.'
    if (useSum || useMacros) return 'Итог пересчитан по составу. Проверьте порции.'
    if (rows.some(r => r.item.calories <= 0)) return 'Часть состава без калорий. Учтена общая оценка блюда.'
    if (drift) return 'Сумма продуктов расходится с итогом. Проверьте состав и порции.'
    if (!missing && mismatch(calories, macroCalories(macros))) return 'Калории расходятся с БЖУ. Уточните состав.'
    const unusual = rows.find(r => r.unusual)
    if (unusual) return `Для продукта «${unusual.item.name}» сохранена оценка ИИ. Она отличается от справочной. Уточните вес или способ приготовления.`
    return text(raw.clarification).trim().slice(0, 160)
  }
  const warning = [reason(), missing && MISSING_MACROS].filter(Boolean).join(' ')
  const confidence = clean(raw.confidence_score)
  const balance = duplicate || conflict || drift || missing || rows.some(r => r.item.calories <= 0)
    ? null : macroBalance(calories, macros)
  return {
    name: text(raw.name).trim() || items.map(i => i.name).filter(Boolean).join(', ') || 'Приём пищи',
    calories: Math.round(clean(calories)),
    protein: round1(clean(macros.protein)), fat: round1(clean(macros.fat)), carbs: round1(clean(macros.carbs)),
    confidenceScore: confidence ? Math.min(warning ? 5 : 10, Math.max(1, confidence)) : 0,
    ...mealScore(value(raw.health_score), raw.health_note == null ? null : text(raw.health_note), raw.balance_support, balance),
    aiThoughts: warning && calories > 0 ? CHECK_ESTIMATE + ' ' + warning : text(raw.aiThoughts),
    reasoning: text(raw.reasoning),
    items: confirmsPortion && single
      ? [{ ...single, calories: total, protein: clean(macros.protein), fat: clean(macros.fat),
        carbs: clean(macros.carbs), breakdown: missing ? MISSING_MACROS : 'По весу порции.' }]
      : (drift && !useSum) || conflict || (duplicate && !close(sum, calories)) ? [] : items
  }
}
