import type { Meal, MealItem } from './db'

// Эти пометки переносятся вместе с дневником между браузером и Android.
export const MANUAL_NUTRITION = 'КБЖУ указаны вручную.'
export const MISSING_MACROS = 'БЖУ указаны не полностью.'
export const MISSING_ENERGY = 'Нет данных о калорийности.'
export const CHECK_ESTIMATE = 'Проверьте оценку.'
export const EDITED_PORTION = 'Порция изменена вручную.'
const RECIPE = 'Из книги рецептов'
export const fromRecipe = (meal: Meal) => meal.aiThoughts.startsWith(RECIPE)
const servingSize = (meal: Meal) => /^Из книги рецептов · ([0-9]+(?:[.,][0-9]+)?) (г|порц[.])/.exec(meal.aiThoughts)

function servingNote(meal: Meal, factor: number): string {
  if (!fromRecipe(meal)) return ''
  const match = servingSize(meal)
  if (!match) return RECIPE
  const size = (parseAmount(match[1]) ?? 0) * factor
  return Number.isFinite(size) && size > 0 ? `${RECIPE} · ${amount(size)} ${match[2]}` : RECIPE
}

type Nutrition = Pick<Meal, 'calories' | 'protein' | 'fat' | 'carbs'>

export const amount = (value: number) => String(Number(value.toFixed(2))).replace('.', ',')
export function parseAmount(input: string): number | null {
  const text = input.trim().replace(',', '.')
  if (!/^(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)$/.test(text)) return null
  const value = Number(text)
  return Number.isFinite(value) ? value : null
}

const valid = (...values: number[]) => values.every(n => Number.isFinite(n) && n >= 0 && n <= 2147483647)
export const knownEnergy = (item: MealItem) => !item.breakdown.includes(MISSING_ENERGY)
export const macroCalories = (food: Omit<Nutrition, 'calories'>) => 4 * food.protein + 9 * food.fat + 4 * food.carbs

export function energyConflict(meal: Meal) {
  const estimate = macroCalories(meal)
  return !meal.aiThoughts.includes(MISSING_MACROS) && estimate > 0 &&
    Math.abs(estimate - meal.calories) > Math.max(30, meal.calories * 0.25)
}

export function grams(meal: Meal): number | null {
  if (fromRecipe(meal)) {
    // Сумма сырых ингредиентов не равна массе готового блюда.
    const value = servingSize(meal)
    return value?.[2] === 'г' ? parseAmount(value[1]) || null : null
  }
  if (!meal.items.length || meal.items.some(i => !(i.weightG > 0))) return null
  const total = meal.items.reduce((sum, i) => sum + i.weightG, 0)
  return Number.isFinite(total) ? total : null
}

// Любой пересчёт идёт от исходной порции, без промежуточного округления.
export function scaleMeal(meal: Meal, factor: number): Meal | null {
  if (!(factor > 0) || !Number.isFinite(factor)) return null
  if (factor === 1) return meal
  const scaled = (item: Nutrition) => ({
    calories: item.calories * factor, protein: item.protein * factor,
    fat: item.fat * factor, carbs: item.carbs * factor
  })
  const totals = scaled(meal)
  const items = meal.items.map(item => ({
    ...item, ...scaled(item), weightG: item.weightG * factor,
    portionBasis: EDITED_PORTION,
    breakdown: [MISSING_ENERGY, MISSING_MACROS].filter(flag => item.breakdown.includes(flag)).join(' ')
  }))
  if (!valid(...Object.values(totals)) || items.some(i => !valid(i.weightG, i.calories, i.protein, i.fat, i.carbs))) return null
  const flags = [MANUAL_NUTRITION, CHECK_ESTIMATE, MISSING_MACROS].filter(flag => meal.aiThoughts.includes(flag))
  return { ...meal, ...totals, items, aiThoughts: [servingNote(meal, factor), ...flags, EDITED_PORTION].filter(Boolean).join(' '), reasoning: '', healthNote: null }
}

export function manualMeal(meal: Meal, totals: Nutrition): Meal | null {
  if (!valid(...Object.values(totals))) return null
  if ((Object.keys(totals) as (keyof Nutrition)[]).every(k => totals[k] === meal[k])) return meal
  // Вклад отдельного продукта неизвестен. Сохраняем его имя и вес.
  const items = meal.items.map(item => ({
    ...item, calories: 0, protein: 0, fat: 0, carbs: 0, calorieDensity: 0, portionBasis: '',
    breakdown: MISSING_ENERGY + ' ' + MISSING_MACROS
  }))
  return { ...meal, ...totals, items, aiThoughts: [servingNote(meal, 1), MANUAL_NUTRITION].filter(Boolean).join(' '), reasoning: '', healthScore: null, healthNote: null, confidenceScore: 0 }
}

export function refinementContext(meal: Meal): string {
  const facts = [meal.name]
  if (fromRecipe(meal)) facts.push(servingNote(meal, 1) + '. Веса ингредиентов могут быть до приготовления.')
  if (meal.aiThoughts.includes(MANUAL_NUTRITION)) facts.push('Итог пользователь ввёл вручную. Сохрани его, если правка его не меняет.')
  if (meal.aiThoughts.includes(EDITED_PORTION)) facts.push('Пользователь изменил размер порции. Учтена съеденная часть, фото может показывать больше.')
  const macros = (m: Nutrition) => `Б ${amount(m.protein)} Ж ${amount(m.fat)} У ${amount(m.carbs)}`
  facts.push(`${amount(meal.calories)} ккал, ${meal.aiThoughts.includes(MISSING_MACROS) ? MISSING_MACROS : macros(meal)}`)
  for (const item of meal.items) {
    const row = [item.name]
    if (item.weightG > 0) row.push(amount(item.weightG) + ' г')
    if (knownEnergy(item) && item.calories > 0) row.push(amount(item.calories) + ' ккал')
    if (!item.breakdown.includes(MISSING_MACROS) && macroCalories(item) > 0) row.push(macros(item))
    facts.push(row.join(' '))
  }
  return facts.join('\n')
}
