import { macroCalories } from '../data/mealPortion'

type Macros = { protein: number; fat: number; carbs: number }

// Keep in sync with MealScore.kt. These broad scoring bands are not dietary targets.
export function macroBalance(kcal: number, macros: Macros): number | null {
  const { protein, fat, carbs } = macros
  if (!Number.isFinite(kcal) || kcal <= 0 || protein < 0 || fat < 0 || carbs < 0) return null
  const energy = macroCalories(macros)
  if (!Number.isFinite(energy) || energy <= 0 || Math.abs(energy - kcal) > Math.max(8, kcal * .20)) return null
  const p = protein * 4 / energy * 100, f = fat * 9 / energy * 100, c = carbs * 4 / energy * 100
  const penalty = Math.max(16 - p, 0) * 1.5 +
    Math.max(8 - f, 0) + Math.max(f - 42, 0) * .7 +
    Math.max(15 - c, 0) + Math.max(c - 65, 0) * .55
  return Math.max(0, Math.min(90, Math.round(90 - penalty)))
}

// Only on a new analysis. The model identifies a meaningful portion in context.
export function mealScore(score: number, healthNote: string | null, support: unknown, balance: number | null) {
  const healthScore = Number.isFinite(score) && score >= 0 ? Math.min(100, Math.round(score)) : null
  const portion = support === 'vegetables' ? 'овощей' : support === 'fruit' ? 'фруктов или ягод' : support === 'legumes' ? 'бобовых' : null
  if (!portion || healthScore == null || healthScore < 55 || balance == null || balance < 80 || healthScore >= balance) {
    return { healthScore, healthNote }
  }
  return {
    healthScore: Math.round((healthScore + 2 * balance) / 3),
    healthNote: `Учтены баланс БЖУ и заметная порция ${portion}.`
  }
}
