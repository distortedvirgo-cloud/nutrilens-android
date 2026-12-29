import { test } from 'node:test'
import assert from 'node:assert/strict'

export function testMealPortions({ portion, actions, database }) {
  const lunch = {
    id: 'test-portion', date: '2026-02-03', time: '12:45', name: 'Обед', createdAt: 1,
    calories: 600, protein: 40, fat: 20, carbs: 65, dailyGoalSnapshot: 2200,
    healthScore: null, healthNote: null, aiThoughts: 'Съедено 400 г', reasoning: 'Итого 600 ккал',
    confidenceScore: 7, photoIds: [],
    items: [
      { name: 'Рис', weightG: 150, calorieDensity: 160, calories: 240, protein: 20, fat: 8, carbs: 22, breakdown: '150 г × 160 ккал/100 г' },
      { name: 'Курица', weightG: 250, calories: 360, protein: 20, fat: 12, carbs: 43, breakdown: '' }
    ]
  }

  test('rescaling uses unrounded data, respects recipe yield and aggregates the entire portion', () => {
    const half = portion.scaleMeal(lunch, .5)
    assert.equal(half.calories, 300)
    assert.equal(half.protein, 20)
    assert.equal(half.fat, 10)
    assert.equal(half.carbs, 32.5)
    assert.equal(half.dailyGoalSnapshot, 2200)
    assert.equal(half.items[0].weightG, 75)
    assert.equal(half.items[0].calorieDensity, 160)
    assert.equal(half.items.reduce((a, x) => a + x.calories, 0), half.calories)
    assert.equal(portion.grams(half), 200)
    assert.doesNotMatch(portion.refinementContext(half), /600 ккал/)
    assert.doesNotMatch(half.items[0].breakdown, /150 г/)
    assert.equal(portion.parseAmount('0,5'), .5)
    assert.equal(portion.parseAmount('1.2.3'), null)
    for (const invalid of [0, -1, Infinity, NaN]) assert.equal(portion.scaleMeal(lunch, invalid), null)
    assert.equal(portion.grams({ ...lunch, items: [{ ...lunch.items[0], weightG: 0 }, lunch.items[1]] }), null)
    const recipe = { ...lunch, aiThoughts: 'Из книги рецептов · 200 г' }
    assert.equal(portion.grams(recipe), 200)
    assert.equal(portion.grams(portion.scaleMeal(recipe, .5)), 100)
    assert.equal(portion.grams({ ...lunch, aiThoughts: 'Из книги рецептов · 1,5 порц.' }), null)
  })

  test('manual totals preserve weights and never imply zero nutrients or stale calories in refinement', () => {
    const manual = portion.manualMeal(lunch, { calories: 300, protein: 40, fat: 20, carbs: 65 })
    assert.equal(portion.grams(manual), 400)
    assert.ok(portion.energyConflict(manual))
    assert.equal(portion.knownEnergy(manual.items[0]), false)
    assert.doesNotMatch(portion.refinementContext(manual), /240 ккал|Б 0/)
    assert.ok(portion.refinementContext(manual).includes('300 ккал'))
    assert.equal(portion.knownEnergy(portion.scaleMeal(manual, .5).items[0]), false)
  })

  test('editing a portion cannot resurrect a meal or let an older AI request overwrite it', async () => {
    const d = await database.db()
    await d.put('meals', lunch)
    const half = portion.scaleMeal(lunch, .5)
    await d.put('jobs', { id: 'test-edit', refineMealId: lunch.id, status: 'QUEUED', note: 'поправь', photoIds: [], createdAt: 1 })
    await actions.saveMealEdit(lunch, half)
    assert.equal((await d.get('jobs', 'test-edit')).status, 'FAILED')
    await assert.rejects(actions.saveMealEdit(lunch, portion.scaleMeal(lunch, 2)))
    assert.equal((await d.get('meals', lunch.id)).calories, 300)
    await d.delete('meals', lunch.id)
    await assert.rejects(actions.saveMealEdit(half, lunch))
    assert.equal(await d.get('meals', lunch.id), undefined)
    await d.delete('jobs', 'test-edit')
  })
}
