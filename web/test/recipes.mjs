import { test } from 'node:test'
import assert from 'node:assert/strict'

export function testRecipes({ recipeAi, recipes, database }) {
  const parse = input => recipeAi.parseRecipe(JSON.stringify({ title: 'Обед', steps: ['Смешать'], ...input }))

  test('recipe uses edible oil and dry ingredient masses, retains per-item macros in the diary', async () => {
    const draft = parse({
      servings: 3,
      ingredients: [
        { name: 'Рис', amount: 200, unit: 'г', kcal_per_100g: 350, protein_per_100g: 7, fat_per_100g: 1, carbs_per_100g: 78 },
        { name: 'Масло', amount: 20, unit: 'г', grams: 5, kcal_per_100g: 900, protein_per_100g: 0, fat_per_100g: 100, carbs_per_100g: 0 }
      ],
      nutrition_per_serving: { calories: 270, protein: 4, fat: 1, carbs: 60 }
    })
    assert.equal(draft.nutrition.calories * 3, 745)
    assert.equal(draft.nutrition.protein * 3, 14)
    assert.equal(draft.nutrition.fat * 3, 7)
    assert.equal(draft.nutrition.carbs * 3, 156)
    const recipe = { ...draft, id: 'rice-test', cover: null, cookedCount: 0, createdAt: Date.now() }
    const d = await database.db()
    await d.put('recipes', recipe)
    const count = recipes.portionsForWeight(6, 900, 225)
    assert.equal(count, 1.5)
    const meal = await recipes.logRecipe(recipe, count, 225)
    assert.equal(meal.calories, 372.5)
    assert.equal(meal.items[1].fat, 2.5)
    assert.equal(meal.items[0].protein, 7)
    assert.equal(meal.aiThoughts, 'Из книги рецептов · 225 г')
    assert.equal((await d.get('recipes', recipe.id)).cookedCount, 1)
    await d.delete('meals', meal.id)
    await d.delete('recipes', recipe.id)
  })

  test('a placeholder zero for one ingredient cannot reduce a 600 kcal recipe to 100', () => {
    const r = parse({ servings: 1, ingredients: [{ name: 'Хлеб', calories: 100 }, { name: 'Мясо', calories: 0 }],
      nutrition_per_serving: { calories: 600 } })
    assert.equal(r.nutrition.calories, 600)
    assert.equal(r.nutrition.incomplete, true)
  })

  test('recipe treats missing mass and macros separately, reports unknown yield', () => {
    const result = parse({
      ingredients: [{ name: 'Йогурт', grams: 200, protein_per_100g: 9, fat_per_100g: -1 }],
      nutrition_per_serving: { calories: 150, fat: 5, carbs: 8 }
    })
    assert.equal(result.servings, 1)
    assert.equal(result.nutrition.calories, 150)
    assert.equal(result.nutrition.protein, 18)
    assert.equal(result.nutrition.fat, 5)
    assert.equal(result.ingredients[0].calories, null)
    assert.ok(result.tips.some(t => t.includes('всё блюдо')))
    assert.equal(recipes.portionsForWeight(2, 500, 501), null)
    assert.equal(recipes.portionsForWeight(2, 500, NaN), null)
  })
}
