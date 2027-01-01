import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

export function testMealScores({ gemini, insights, prompts }) {
  test('meal scores match Android, respect food roles, preserve nutrition and confidence', async () => {
    const cases = JSON.parse(await readFile('../app/src/test/resources/meal-score-cases.json', 'utf8'))
    for (const { input, stored, shown, note } of cases) {
      const result = gemini.finalize(input)
      assert.equal(result.healthScore, stored, input.name)
      assert.equal(insights.healthScoreOf(result), shown, input.name)
      if (note) assert.ok(result.healthNote?.includes(note), input.name)
      const plain = gemini.finalize({ ...input, health_score: null, health_note: null, balance_support: null })
      assert.deepEqual({ ...result, healthScore: null, healthNote: null }, plain, input.name)
    }
  })

  test('meal prompt separates composition from serving uncertainty and cutting', () => {
    const prompt = prompts.buildMealAnalysisPrompt('сушка', 'курица с овощами', '', 1)
    for (const anchor of ['balance_support', '95–100', 'confidence_score', 'перекуса', 'режима сушки']) {
      assert.ok(prompt.includes(anchor), anchor)
    }
  })
}
