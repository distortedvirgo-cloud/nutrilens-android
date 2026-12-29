// Subset of USDA SR Legacy. Never used to fill or replace the user's meal.
import foods from '../../../app/src/main/resources/nutrilens/foods.json'

export const foodKey = (s: string) => s.trim().toLowerCase().replace(/ё/g, 'е').replace(/\s+/g, ' ')
const byName = new Map(foods.flatMap(food => food.names.map(name => [foodKey(name), food] as const)))
export const referenceFor = (name: string) => byName.get(foodKey(name))
const grams = /(?:^\d+(?:[.,]\d+)?\s*(?:г|гр)\.?\s+|\s+\d+(?:[.,]\d+)?\s*(?:г|гр)\.?$)/g

export function referenceHint(note: string) {
  const matches = new Set(note.split('\n', 20).map(line => referenceFor(foodKey(line).replace(grams, ''))))
  const rows = [...matches].flatMap(f => f
    ? [`${f.names[0]} — ${f.kcal} ккал, Б ${f.protein}, Ж ${f.fat}, У ${f.carbs} г`] : []).slice(0, 5)
  if (!rows.length) return ''
  return 'Ориентиры USDA на 100 г съедобной части, только при точном совпадении продукта и приготовления. ' +
    'Уточнения пользователя и этикетка важнее. Не добавляй эти продукты к списку еды.\n' + rows.join('\n') + '\n'
}
