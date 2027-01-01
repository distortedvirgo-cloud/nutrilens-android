import { testMealScores } from './mealScore.mjs'
import { testConnections } from './connections.mjs'
import { testPwa } from './pwa.mjs'
import { testMealPortions } from './mealPortion.mjs'
import 'fake-indexeddb/auto'
import { testRecipes } from './recipes.mjs'
import { testGoals } from './goals.mjs'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { build } from 'vite'

if (!globalThis.navigator) globalThis.navigator = {}
const bundle = await build({
  configFile: false, logLevel: 'error',
  build: {
    lib: { entry: 'test/modules.ts', formats: ['es'] },
    write: false, minify: false, target: 'node20'
  }
})
const source = bundle[0].output.find(chunk => chunk.isEntry).code
const modules = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'))
testGoals(modules)
const { actions, database, nano, insights, gemini } = modules
const { exportBackup, importBackup, runQueue } = actions
const { db, saveSettings, getSettings, putJob } = database
const { NANO_SENIOR, NANO_BACKUP, analyzeMealNano, complete } = nano
const { calcStreak, macroGoals } = insights
const { finalize } = gemini
const response = content => Response.json({ choices: [{ message: { content: JSON.stringify(content) } }] })
const file = obj => new Blob([JSON.stringify(obj)])
const date = '2026-03-02'

test('Android JSON retains meals, check-ins, steps, paused days and device credentials', async () => {
  const d = await db()
  await saveSettings({ apiKey: 'key1', nanoApiKey: 'key2', playerSecret: 'local', nanoEndpoint: 'local-server' })
  const program = {
    startDate: date, startWeight: 80, startFat: 22, target: 17, current: 1,
    pausedSince: '2026-04-04', pausedDays: 4, phases: [{type: 'block'}, {type: 'break'}]
  }
  const input = {
    source: 'nutrilens-android', version: 1,
    settings: { apiKey: 'old', nanoApiEndpoint: 'other', analysisMode: 'nanogpt', checkInWeekday: 2, fatBurnProgram: JSON.stringify(program) },
    meals: [{ id: 'm', date, name: 'Рис', calories: 100, protein: 2, fat: 0, carbs: 23 }],
    meal_items: [{ mealId: 'm', weightG: 100, name: 'Рис', calories: 100, protein: 2, fat: 0, carbs: 23 }],
    weights: [], workouts: [], favorites: [], habits: [], water: [],
    day_activity: [{ date, steps: 8045, sleptWell: true }],
    check_ins: [{ date, caloriesAfter: 2100, proteinAfter: 133, weight: 79, muscleSignal: 'green', nextAction: 'Сон', weeklyRatePercent: 0.6 }]
  }
  assert.equal(await importBackup(file(input)), 1)
  const settings = await getSettings()
  assert.equal(settings.program.pausedSince, program.pausedSince)
  assert.equal(settings.program.phases[1].pausedDays, 4)
  assert.equal(settings.checkinWeekday, 2)
  assert.equal(settings.apiKey, 'key1')
  assert.equal(settings.nanoEndpoint, 'local-server')
  const exported = JSON.parse(await (await exportBackup()).text())
  assert.equal(exported.meal_items[0].mealId, 'm')
  assert.equal(exported.checkins[0].planAfter.protein, 133)
  assert.equal(exported.checkins[0].action, 'Сон')
  assert.equal(exported.daily_activity[0].steps, 8045)
  assert.equal(exported.web_player, undefined)
  assert.doesNotMatch(JSON.stringify(exported), /key1|key2|local-server|playerSecret|apiKey/i)
  assert.equal(await importBackup(file(exported)), 1)
  for (const invalid of [{}, { meals: [] }, { ...input, day_activity: [{}] }, { ...input, meals: [input.meals[0], input.meals[0]] }]) {
    await assert.rejects(importBackup(file(invalid)))
    assert.equal((await d.get('meals', 'm')).items.length, 1)
  }
})

test('fallback only on model outage, no video retry or credential cascade', async t => {
  const calls = []
  const unavailable = () => Response.json({ error: { type: 'service_unavailable', param: 'model' } }, { status: 503 })
  const req = { endpoint: 'https://stub.invalid', apiKey: 'stub', model: NANO_SENIOR, jsonMode: true, messages: [{ role: 'user', text: 'test', images: ['image'] }] }
  t.mock.method(globalThis, 'fetch', async (_, init) => {
    const body = JSON.parse(init.body)
    calls.push(body)
    return body.model === NANO_BACKUP ? response({ calories: 100 }) : unavailable()
  })
  await complete(req)
  assert.deepEqual(calls.map(x => x.model), [NANO_SENIOR, NANO_BACKUP])
  assert.ok(calls.every(x => !('service_tier' in x)))
  assert.deepEqual(calls[0].messages, calls[1].messages)
  await assert.rejects(complete({ ...req, messages: [{ role: 'user', text: 'test', videos: ['video'] }] }))
  assert.equal(calls.length, 3)
  for (const status of [401, 402, 403, 429]) {
    let count = 0
    fetch.mock.mockImplementation(async () => { count++; return new Response('', { status }) })
    await assert.rejects(analyzeMealNano({ ...req, images: ['image'], note: '', userContext: '', recentMealsContext: '' }))
    assert.equal(count, 1)
  }
})

test('one ordered photo batch, one meal, original date, no revival after deletion', async t => {
  const d = await db()
  const at = new Date(2026, 2, 2, 23, 58).getTime()
  await saveSettings({ nanoApiKey: 'stub', provider: 'nanogpt', nanoEndpoint: 'https://stub.invalid' })
  const job = { id: 'batch', status: 'QUEUED', createdAt: at, note: '', photoIds: ['b','a'], error: null }
  for (const id of job.photoIds) await d.put('photos', { id, full: new Blob([id]) })
  const messages = []
  t.mock.method(globalThis, 'fetch', async (_, init) => {
    messages.push(JSON.parse(init.body).messages.at(-1).content)
    return messages.length === 1 ? response({ complexity: 8 }) : response({ name: 'Омлет', calories: 215, items: [{name:'Яйцо'}] })
  })
  await putJob(job)
  await runQueue()
  assert.equal(messages.length, 2)
  for (const content of messages) {
    assert.deepEqual(content.slice(1).map(x => x.image_url.url.split(',')[1]), job.photoIds.map(id => btoa(id)))
  }
  assert.equal((await d.get('meals', job.id)).calories, 215)
  assert.equal((await d.get('meals', job.id)).date, date)
  assert.equal(await d.count('jobs'), 0)
  await d.delete('meals', job.id)
  await putJob({ ...job, id: 'ref', refineMealId: 'batch' })
  await runQueue()
  assert.equal(await d.get('meals', 'batch'), undefined)
  assert.equal(messages.length, 2)
})

test('streak through yesterday and remaining calorie budget', () => {
  assert.equal(calcStreak(new Set([date, '2026-03-01']), new Date(2026, 2, 3)), 2)
  const goals = macroGoals(null, null, null, 2000, 100)
  assert.ok(Math.abs(goals.protein * 4 + goals.fat * 9 + goals.carbs * 4 - 2000) <= 2)
  assert.equal(finalize({ calories: 480, items: [{name:'Суп', calories:150},{name:'Хлеб'}] }).calories, 480)
})

test('automatic browser snapshots rotate every three days and preserve meal photo references', async () => {
  const d = await db()
  const day = 86400000
  const start = Date.UTC(2026, 2, 1)
  await saveSettings({ onboarded: true })
  const meal = { ...await d.get('meals', 'm'), photoIds: ['a','b'] }
  await d.put('meals', meal)
  await Promise.all([actions.backupIfDue(start), actions.backupIfDue(start)])
  await actions.backupIfDue(start + 2 * day)
  assert.deepEqual(await actions.localBackupDates(), [start])
  for (const days of [3, 6, 9]) await actions.backupIfDue(start + days * day)
  assert.deepEqual(await actions.localBackupDates(), [9, 6, 3].map(n => start + n * day))
  await saveSettings({ autoBackups: false })
  await actions.backupIfDue(start + 12 * day)
  assert.equal((await actions.localBackupDates())[0], start + 9 * day)
  await d.delete('meals', 'm')
  await actions.restoreLocalBackup(start + 3 * day)
  assert.deepEqual((await d.get('meals', 'm')).photoIds, ['a','b'])
  assert.equal((await getSettings()).autoBackups, false)
})

testRecipes(modules)

testMealPortions(modules)
testMealScores(modules)
testPwa(modules)

test('same meals as Android, with confidence and admission checks', async () => {
  const { readFile } = await import('node:fs/promises')
  const cases = JSON.parse(await readFile('../app/src/test/resources/meal-cases.json', 'utf8'))
  for (const { title, input, expected, warn } of cases) {
    const meal = finalize(input)
    assert.deepEqual([meal.calories, meal.protein, meal.fat, meal.carbs], expected, title)
    assert.equal(meal.confidenceScore <= 5, warn, title)
    assert.equal(meal.calories > 0 && Number.isFinite(meal.calories), expected[0] > 0, title)
    if (warn && meal.calories) assert.match(meal.aiThoughts, /^Проверьте оценку/, title)
  }
})

test('only unambiguous products receive advisory USDA context', () => {
  const { referenceHint, referenceFor } = modules.references
  assert.equal(referenceFor('  РИС  отварной ').kcal, 130)
  assert.equal(referenceFor('рис сухой').kcal, 365)
  assert.match(referenceHint('200 г рис варёный'), /130/)
  for (const note of ['рис с курицей 200 г', 'рис', 'рис отварной 200 г с маслом']) assert.equal(referenceHint(note), '')
  assert.doesNotMatch(modules.prompts.buildMealAnalysisPrompt('', 'рис отварной', '', 0, 'Рецепт'), /Ориентиры USDA/)
})

test('incomplete AI refinement keeps the previous complete meal', async t => {
  const d = await db()
  await saveSettings({ nanoApiKey: 'stub', provider: 'nanogpt', nanoEndpoint: 'https://stub.invalid' })
  const original = { id: 'before', date, time: '13:14', name: 'Йогурт', calories: 150, protein: 18, fat: 6,
    carbs: 6, photoIds: [], items: [], aiThoughts: '', createdAt: Date.now() }
  await d.put('meals', original)
  t.mock.method(globalThis, 'fetch', async () => response({ name: 'Йогурт', calories: 120, protein: 15 }))
  await putJob({ id: 'correction', refineMealId: original.id, status: 'QUEUED', note: 'уточнение', photoIds: [], createdAt: Date.now() })
  await runQueue()
  assert.deepEqual(await d.get('meals', original.id), original)
  assert.match((await d.get('jobs', 'correction')).error, /запись сохранена/)
  await d.delete('meals', original.id)
  await d.delete('jobs', 'correction')
})

testConnections(modules)
