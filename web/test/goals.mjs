import { test } from 'node:test'
import assert from 'node:assert/strict'

export function testGoals({ fatplan, checkin, program, plan, database, insights }) {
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

  const facts = (trendFat, other = {}) => ({ today, weight: 82, trendFat, confirmFat: trendFat, diaryComplete: true, flat: false, ...other })
  const create = (elapsed = 14) => program.createProgram({ today: date(elapsed), weight: 80, fat: 20, target: 16, female: false })

  test('weight after a pause needs three distinct days spanning four days, with two days of water excluded', () => {
    const resumed = date(7)
    const m = [{ date: date(5), fatPercent: 23 }, { date: today, fatPercent: 22 }]
    const assess = ages => checkin.bodyEvidence(today, ages.map(age => ({ date: date(age), weight: age > 5 ? 90 : 82 })), m, date(40), resumed)
    for (const ages of [[7,6,2,0], [5,5,0], [3,2,0], [7,5,2,-1]]) {
      const result = assess(ages)
      assert.equal(result.weightReady, false)
      assert.equal(result.weight, null)
      assert.equal(result.trendFat, null)
    }
    const stale = checkin.bodyEvidence(today, [14,12,8].map(age => ({ date: date(age), weight:82 })), m, date(40), date(21))
    assert.equal(stale.weightReady, false)
    const result = assess([7,6,5,2,1,-1])
    assert.equal(result.weight, 82)
    assert.equal(result.trendFat, 22.5)
    assert.equal(result.confirmFat, 23)
  })

  test('fat confirmation needs an independent recent pair, including for daily measurements', () => {
    const evidence = (pairs, phase = 50) => checkin.bodyEvidence(today, [],
      pairs.map(([age, fatPercent]) => ({ date: date(age), fatPercent })), date(phase))
    for (const pairs of [[[0,18]], [[0,18],[0,18]], [[0,18],[2,18]], [[0,18],[21,18]],
      [[8,18],[11,18]], [[0,18],[7,20.1]], [[0,18],[-3,18]]]) {
      assert.equal(evidence(pairs).confirmFat, null)
    }
    assert.equal(evidence([[0,18],[7,18]], 6).confirmFat, null)
    assert.equal(evidence([[7,18],[20,20]]).confirmFat, 20)
    const daily = evidence([[0,17],[1,17],[2,17],[3,18],[4,24]])
    assert.equal(daily.confirmFat, 18)
    assert.equal(daily.earlier.date, date(3))
    assert.equal(daily.trendFat, 17.5)
  })

  test('confirmed gain rebuilds only the remaining blocks and preserves the mandatory break and pace', () => {
    const p = program.resumeProgram(program.pauseProgram(create(42), date(21)), date(7))
    const fast = program.checkinProgram(p, facts(26, { pace: 'fast' })).program
    const gentle = program.checkinProgram(p, facts(26, { pace: 'gentle' })).program
    assert.equal(gentle.startDate, p.startDate)
    assert.equal(gentle.startFat, 20)
    assert.equal(gentle.target, 16)
    assert.equal(gentle.phases[0].pausedDays, 14)
    assert.equal(gentle.phases[0].plannedWeeks, 8)
    assert.equal(gentle.phases[0].checkins, 1)
    assert.equal(gentle.phases[1].type, 'break')
    assert.equal(gentle.phases[1].plannedWeeks, 2)
    assert.equal(gentle.phases.at(-1).type, 'maintenance')
    assert.equal(gentle.phases.at(-2).targetFat, 16)
    assert.ok(gentle.phases[0].targetFat > 16)
    assert.ok(program.remainingWeeks(gentle, today) > program.remainingWeeks(fast, today))
    assert.equal(gentle.calibratedAt, today)
    assert.equal(program.programSummary(p, today, 17, 81, null).fatKgLost, null)
    assert.ok(program.programSummary(gentle, today, 26, 82, null).fatKgLost < 0)
    const parsed = program.parseProgram(JSON.stringify(gentle))
    assert.equal(parsed.calibratedFatPercent, 26)
    assert.equal(parsed.calibratedAt, today)
    const short = program.createProgram({today:date(7),fat:18,target:16,weight:82,female:false})
    const shortened = program.checkinProgram(short, facts(17)).program
    assert.equal(shortened.phases.length, 2)
    assert.equal(shortened.phases[0].plannedWeeks, 1 + program.estimateWeeks(17, 16, 82, false))
  })

  test('calibration never bypasses an expired block, an ongoing break or confirmation at target', () => {
    const p = create(56)
    const due = program.checkinProgram(p, facts(27)).program
    assert.equal(program.currentPhase(due).type, 'break')
    assert.equal(due.phases[0].endReason, 'time')
    const after = program.checkinProgram(due, facts(24, { today: addIsoDays(today, 7) })).program
    assert.deepEqual(after.phases[0], due.phases[0])
    assert.equal(after.currentPhase, 1)
    assert.equal(after.phases[2].index, 2)
    assert.equal(after.phases[2].type, 'block')
    const near = create()
    const unconfirmed = program.checkinProgram(near, facts(16.2, { confirmFat: null })).program
    assert.equal(unconfirmed.currentPhase, 0)
    assert.equal(unconfirmed.calibratedAt, undefined)
    assert.equal(program.currentPhase(program.checkinProgram(near, facts(16.2)).program).type, 'maintenance')
  })

  test('resuming a pre-upgrade pause in IndexedDB ignores holiday measurements, goals, steps and future dates', async t => {
    const d = await database.db()
    const now = insights.iso(new Date())
    const ago = n => addIsoDays(now, -n)
    const p = program.createProgram({ today: ago(35), fat: 22, weight: 80, target: 16, female: false })
    const old = { ...computePlan(input), tdee: 2500, calories: 2500, target: 16 }
    const tables = ['settings','measurements','weights','activity','meals','checkins']
    t.after(async () => { for (const name of tables) await d.clear(name) })
    await database.saveSettings({
      targetFatPercent:16, program:program.pauseProgram(p, ago(11)), fatPlan:old,
      stepsEnabled:true, checkinWeekday:checkin.isoWeekday(now)
    })
    for (const age of [20,15,10,9,0,-1]) {
      await database.setWeight(ago(age), age > 11 ? 81 : 90)
      await database.putMeasurement({date:ago(age), fatPercent: age > 11 ? 21 : 30})
    }
    for (let i=1;i<=10;i++) await d.put('activity',{date:ago(i),steps:31000})
    await d.put('meals',{id:'holiday', date:ago(5),calories:4000})
    await plan.setProgramPaused(false)
    const restored = await database.getSettings()
    assert.equal(restored.program.pausedSince, null)
    assert.equal(restored.program.resumedAt, now)
    assert.equal(restored.program.pauseWeightKg, 81)
    assert.equal(restored.program.pauseFatPercent, 21)
    assert.equal(restored.fatPlan.weight, 81)
    assert.equal(restored.fatPlan.fatPercent, 21)
    assert.ok(restored.fatPlan.calories < old.calories - 150)
    assert.equal((await plan.checkinStatus()).next, addIsoDays(now, 7))
    await d.put('checkins', {date:now})
    const fifthDay = checkin.isoWeekday(addIsoDays(now, 5))
    assert.equal((await plan.checkinStatus({ ...restored, checkinWeekday:fifthDay })).next, addIsoDays(now, 12))
    await d.clear('checkins')
    assert.equal((await plan.loadPlanInput()).days.length, 0)
    assert.equal(await plan.completeCheckin({}, restored.fatPlan), null)
    assert.equal(await d.count('checkins'), 0)
    await plan.setProgramPaused(true)
    const paused = (await database.getSettings()).program
    assert.equal(paused.pauseCalories, restored.fatPlan.calories)
    assert.equal(paused.pauseWeightKg, 81)
    assert.equal(paused.pauseFatPercent, 21)
    const parsed = program.parseProgram(JSON.stringify(paused))
    assert.equal(parsed.pauseCalories, paused.pauseCalories)
    await plan.setProgramPaused(false)
    assert.ok(Math.abs((await database.getSettings()).fatPlan.calories - paused.pauseCalories) <= 150)
  })

  test('a valid first check-in updates macros and forecast without a compensatory cut or replay', async t => {
    const d = await database.db()
    const now = insights.iso(new Date())
    const ago = n => addIsoDays(now, -n)
    const p = program.resumeProgram(program.pauseProgram(program.createProgram({ today: ago(35), fat: 20, weight: 80, target: 16, female: false }),
      ago(20), {pauseWeightKg:80, pauseFatPercent:20, pauseCalories:2000}), ago(7))
    const old = { ...computePlan(input), date:ago(7), calories:2000, protein:130, target:16 }
    t.after(async () => { for (const name of ['settings','measurements','weights','checkins']) await d.clear(name) })
    await database.saveSettings({targetFatPercent:16, program:p, fatPlan:old, checkinWeekday:checkin.isoWeekday(now)})
    for (const n of [10,7,6,5,3,0]) {
      await database.setWeight(ago(n), n > 5 ? 89 : 83)
      await database.putMeasurement({date:ago(n), fatPercent:n > 5 ? 15 : 25})
    }
    const result = await plan.completeCheckin({}, old)
    assert.equal(result.planAfter.calories, old.calories)
    assert.notEqual(result.planAfter.protein, old.protein)
    assert.equal(result.ratePerWeek, null)
    assert.equal(result.signal, 'yellow')
    assert.equal(result.redWeeks, 0)
    assert.match(result.signalText, /неполному дневнику/)
    assert.equal(result.weight, 83)
    assert.equal(result.fatChange, 0)
    assert.equal(result.fatPercent, 25)
    const current = await database.getSettings()
    assert.equal(current.program.calibratedFatPercent, 25)
    assert.equal(current.program.calibratedAt, now)
    assert.equal(current.fatPlan.weight, 83)
    assert.equal(current.fatPlan.fatPercent, 25)
    assert.ok(program.blockCount(current.program) > program.blockCount(p))
    assert.equal((await plan.loadPlanInput()).fatPercent, 25)
    assert.deepEqual(await plan.completeCheckin({}, old), result)
    const secondTab = await database.savePlanCheckin(old, p, { ...result, note:'stale' })
    assert.deepEqual(secondTab, result)
    assert.equal((await database.getSettings()).program.calibratedFatPercent, 25)
    assert.equal(await d.count('checkins'), 1)
    assert.equal((await database.getSettings()).program.phases[0].checkins, 1)
  })
}
