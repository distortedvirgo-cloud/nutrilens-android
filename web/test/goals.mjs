import { test } from 'node:test'
import assert from 'node:assert/strict'

export function testGoals({ fatplan, checkin, program }) {
  const { addIsoDays, assessData, computePlan, activityFromSteps } = fatplan
  const today = '2026-03-29'
  const date = daysAgo => addIsoDays(today, -daysAgo)
  const input = {
    today, female: false, weight: 80, fatPercent: 20, targetFat: 13, activity: 1.4,
    prev: null, phaseStart: date(36),
    weights: Array.from({ length: 22 }, (_, i) => ({ date: date(i), weight: 80 })),
    days: Array.from({ length: 21 }, (_, i) => ({ date: date(i + 1), kcal: 2450, goal: 2000 }))
  }

  test('calibration needs enough food records between weigh-ins', () => {
    assert.equal(computePlan(input).tdee, 2450)
    const partial = { ...input, days: input.days.map((d, i) => i < 10 ? { ...d, kcal: 900 } : d) }
    assert.equal(assessData(partial).logDays, 11)
    assert.equal(computePlan(partial).observed, false)
    const disjoint = { ...input, weights: input.weights.slice(0, 11), days: input.days.slice(-10) }
    assert.equal(assessData(disjoint).logDays, 0)
    assert.equal(computePlan(disjoint).observed, false)
    const resumed = { ...input, phaseStart: date(7), tdeeHint: 2400 }
    assert.equal(computePlan(resumed).observed, false)
    assert.equal(computePlan(resumed).tdee, 2400)
    const sparse = { ...input, weights: [0, 7, 14, 21].map(i => ({ date: date(i), weight: i === 0 ? 81 : 80 })) }
    assert.equal(computePlan(sparse).tdee, 2450)
    assert.ok(Math.abs(activityFromSteps(Array(14).fill(7499)) - activityFromSteps(Array(14).fill(7500))) < 0.0001)
  })

  test('check-in does not cut calories if intake differs from the plan', () => {
    const prev = { ...computePlan(input), calories: 2000, date: date(7) }
    const run = kcal => {
      const days = input.days.map(day => ({ ...day, kcal, protein: 170 }))
      return checkin.buildCheckin({
        today, plan: { ...input, days, prev }, days, workouts: [date(2), date(4)],
        weights: input.weights, measurements: [], workoutGoal: 2,
        prev: { date: date(7), decisionRate: 0, flatWeeks: 1 },
        ratings: {}, phaseStart: input.phaseStart, inBlock: true
      })
    }
    for (const kcal of [1600, 2450]) {
      const result = run(kcal)
      assert.equal(result.plan.calories, 2000)
      assert.equal(result.checkin.flatWeeks, 0)
      assert.equal(result.checkin.decisionRate, null)
    }
    assert.equal(run(2000).plan.calories, 1900)
  })

  test('resuming records the new boundary and clears old plateau evidence', () => {
    const p = program.createProgram({ today: date(36), fat: 20, weight: 80, female: false, target: 13 })
    p.phases[0].flatWeeks = 2
    const resumed = program.resumeProgram(program.pauseProgram(p, date(15)), date(5))
    assert.equal(resumed.resumedAt, date(5))
    assert.equal(resumed.phases[0].flatWeeks, 0)
    assert.equal(resumed.phases[0].pausedDays, 10)
  })
}
