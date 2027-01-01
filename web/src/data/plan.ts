// Связка плана «Сжигание жира» с хранилищем: собрать вход из IndexedDB,
// пересчитать, если пора, и сохранить в настройки. Сам алгоритм — в fatplan.ts,
// правила чек-ина — в checkin.ts, этапы программы — в program.ts.
import {
  activityBetween, checkins, getSettings, lastCheckin, measurements, mealsBetween, saveSettings, savePlanCheckin,
  weightsBetween, workoutsBetween, type Settings
} from './db'
import { activityFactor, bodyProfile, fatGoalOn, livePlan } from './body'
import { type DataStatus, type FatPlan, type PlanInput, PLAN, activityFromSteps, addIsoDays, assessData, computePlan, parsePace, phaseRate, planDue } from './fatplan'
import { type CheckIn, type Ratings, CHECKIN, bodyEvidence, buildCheckin, checkinPeriod, nextCheckinDate, trendByCount } from './checkin'
import { iso } from './insights'
import { type DayGrade, SCORE, gradeDay } from './dayscore'
import {
  type PhaseChange, type Program, activePlan, checkinProgram, createProgram, currentPhase, fmtPct, forecast, inDeficit, pauseProgram, resumeProgram,
  retargetProgram, tickProgram
} from './program'

const M_GEN = ['января', 'февраля', 'марта', 'апреля', 'мая', 'июня', 'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря']
const dayMonth = (d: string) => `${Number(d.slice(8, 10))} ${M_GEN[Number(d.slice(5, 7)) - 1]}`

/**
 * Вход для алгоритма; null — режим выключен или веса ещё нет (без веса плана не посчитать).
 * target — цель для предпросмотра программы, когда режим ещё не включён.
 */
export async function loadPlanInput(s?: Settings, target?: number) {
  s ??= await getSettings()
  if (target == null && !fatGoalOn(s)) return null
  const today = iso(new Date())
  const program = target == null ? s.program : null
  const resumed = program?.resumedAt
  const phase = program && currentPhase(program)
  const yesterday = addIsoDays(today, -1)
  const since = (days: number) => {
    const start = addIsoDays(today, -days)
    return resumed && resumed > start ? resumed : start
  }
  // В день возобновления диапазон [сегодня, вчера] пуст. IndexedDB
  // выбрасывает DataError на таком запросе, и раньше «Продолжить» не сохранялось.
  const meals = since(PLAN.windowDays) <= yesterday ? await mealsBetween(since(PLAN.windowDays), yesterday) : []
  const byDay = new Map<string, { kcal: number; goal?: number | null }>()
  for (const m of meals) {
    const day = byDay.get(m.date) ?? { kcal: 0 }
    day.kcal += m.calories
    day.goal ??= m.dailyGoalSnapshot
    byDay.set(m.date, day)
  }
  const allMeasurements = (await measurements()).filter(m =>
    m.date <= today && m.fatPercent >= 3 && m.fatPercent <= 60 && (!program?.pausedSince || m.date < program.pausedSince))
  const recent = (await weightsBetween(addIsoDays(today, -90), today))
    .filter(w => !program?.pausedSince || w.date < program.pausedSince)
  const body = bodyEvidence(today, recent, allMeasurements, phase?.startDate, resumed)
  const weight = program?.pausedSince && program.pauseWeightKg ? program.pauseWeightKg : body.weight ??
    (resumed ? program?.pauseWeightKg ?? program?.startWeight
      : (await weightsBetween('1900-01-01', program?.pausedSince ? addIsoDays(program.pausedSince, -1) : today))
        .reverse().find(w => w.weight >= 30 && w.weight <= 300)?.weight ?? program?.startWeight)
  if (!weight || weight < 30 || weight > 300) return null
  const steps = s.stepsEnabled && since(14) <= yesterday
    ? (await activityBetween(since(14), yesterday)).map((a) => a.steps ?? 0)
    : []
  const baseline = program
    ? (program.pausedSince ? program.pauseFatPercent : program.calibratedFatPercent) ??
      program.pauseFatPercent ?? phase?.startFat ?? program.startFat
    : trendByCount(allMeasurements.map(m => ({ date: m.date, value: m.fatPercent }))).at(-1)?.value ?? null
  return {
    female: bodyProfile(s).female ?? program?.female ?? false,
    weight: Math.round(weight * 10) / 10,
    weights: body.weightReady ? body.weights.filter(w => w.date >= since(PLAN.windowDays)) : [],
    days: [...byDay].map(([date, day]) => ({ date, ...day })),
    fatPercent: baseline,
    body,
    targetFat: target ?? s.targetFatPercent!,
    activity: activityFromSteps(steps) ?? activityFactor(s),
    prev: target != null ? null : s.fatPlan,
    today,
    pace: parsePace(s.fatBurnPace),
    phaseStart: target != null ? null : [phase?.startDate, resumed].filter((d): d is string => !!d).sort().at(-1) ?? null,
    tdeeHint: target != null ? null : s.fatPlan?.tdee ?? null,
    hintObserved: s.fatPlan?.observed
  } satisfies PlanInput & { body: ReturnType<typeof bodyEvidence> }
}

/** Что уже накоплено для расчёта по данным — для карточки плана (живое, не из сохранённого плана). */
export interface PlanDataStatus extends DataStatus {
  rate: number | null
  evidence: ReturnType<typeof bodyEvidence>
}

export async function planDataStatus(s?: Settings): Promise<PlanDataStatus | null> {
  const input = await loadPlanInput(s)
  return input ? { ...assessData(input), rate: phaseRate(input), evidence: input.body } : null
}

// Пересчёт без чек-ина и сохранение чек-ина не должны перетереть друг друга:
// оба пишут fatPlan и program. Идут по очереди — следующий ждёт предыдущий.
let queue: Promise<unknown> = Promise.resolve()
function serial<T>(fn: () => Promise<T>): Promise<T> {
  const run = queue.then(fn, fn)
  queue = run.catch(() => {})
  return run
}

let pending = false

/**
 * Пересчитывает план, если пора: режим только включили, сменили цель или
 * появился первый замер. Недельные изменения — только через чек-ин.
 * Заодно ведёт программу: создаёт её у тех, кто был в режиме до 3.24, и
 * начинает следующий блок, когда 14 дней перерыва прошли.
 * Вызывается при запуске и при изменении данных — дёшево: без пересчёта читает
 * только настройки и последний замер.
 */
export function ensureFatPlan(): Promise<void> {
  // Пока один пересчёт ждёт в очереди, второй не нужен — он прочтёт свежие данные.
  if (pending) return Promise.resolve()
  pending = true
  return serial(async () => {
    pending = false
    let s = await getSettings()
    if (!fatGoalOn(s)) return
    const today = iso(new Date())
    if (s.program?.pausedSince && s.fatPlan?.weight) return
    const fatPercent = s.fatPlan?.fatPercent ?? s.program?.startFat ??
      (await measurements()).filter(m => m.date <= today).at(-1)?.fatPercent ?? null
    if (!s.fatPlan?.weight || planDue(s.fatPlan, { today, targetFat: s.targetFatPercent!, fatPercent })) {
      const input = await loadPlanInput(s)
      if (input) {
        // В старом Android-бэкапе план плоский, без веса и процента жира.
        const plan = computePlan({ ...input, prev: input.prev?.weight ? input.prev : null })
        const last = await lastCheckin()
        s = await saveSettings({ fatPlan: { ...plan, nextDate: nextCheckinDate(last?.date ?? plan.date, s.checkinWeekday) } })
      }
    }
    if (!s.program) await migrateToProgram(s)
    else await tickBreak(s)
  })
}

/**
 * Был в режиме до 3.24 — программы нет. Создаём её без мастера запуска: блок 1
 * начался тогда же, когда план (первый чек-ин или дата плана), и один раз
 * показываем карточку, что режим стал программой.
 */
async function migrateToProgram(s: Settings): Promise<void> {
  const today = iso(new Date())
  const ms = (await measurements()).filter(m => m.date <= today)
  const cis = (await checkins()).filter(c => c.date <= today)
  const starts = [cis[0]?.periodStart, s.fatPlan?.date].filter((d): d is string => !!d).sort()
  const start = starts[0] ?? ms[0]?.date ?? today
  const ws = (await weightsBetween('1900-01-01', today)).sort((a, b) => a.date.localeCompare(b.date))
  const w = [...ws].reverse().find((x) => x.date <= start) ?? ws[0]
  if (!w) return // без веса нет и плана — создадим, когда вес появится
  const m = [...ms].reverse().find((x) => x.date <= start) ?? ms[0]
  const female = bodyProfile(s).female ?? false
  const fat = m?.fatPercent ?? s.fatPlan?.fatPercent ?? (female ? 32 : 25)
  const p = createProgram({ today, startDate: start, fat, weight: w.weight, female, target: s.targetFatPercent! })
  // Счётчик «вес стоит» переносим: плато могло начаться ещё до перехода.
  p.phases[0] = { ...p.phases[0], checkins: cis.length, flatWeeks: cis.at(-1)?.flatWeeks ?? 0 }
  p.notice = {
    title: 'Режим стал программой: этапы и перерывы',
    text: `Теперь это путь из этапов: блоки дефицита до 8 недель и обязательные 2 недели перерыва на уровне расхода между ними. Твой первый блок идёт с ${dayMonth(start)}. Этапы меняются на чек-ине — весь путь виден в «Прогрессе».`
  }
  await saveSettings({ program: p })
}

/** 14 дней перерыва прошли — следующий блок со свежим дефицитом, не дожидаясь чек-ина. */
async function tickBreak(s: Settings): Promise<void> {
  const today = iso(new Date())
  const p = s.program!
  if (currentPhase(p).type !== 'break') return
  const { program, change } = tickProgram(p, today, p.calibratedFatPercent ?? p.pauseFatPercent ?? currentPhase(p).startFat)
  if (!change) return
  const input = await loadPlanInput({ ...s, program })
  const fresh = input ? computePlan({ ...input, prev: null }) : null
  await saveSettings({
    program: { ...program, notice: { title: change.title, text: change.text } },
    ...(fresh ? { fatPlan: { ...fresh, note: 'Новый блок — свежий дефицит по твоему текущему расходу', nextDate: s.fatPlan?.nextDate ?? fresh.nextDate } } : {})
  })
}

export interface CheckinStatus {
  due: boolean
  /** Дата ближайшего чек-ина (или с какого дня он ждёт). */
  next: string
  last: CheckIn | null
}

// Период итогов не короче недели. Дождёмся целой недели после паузы,
// иначе в него попадут дни питания на поддержании.
function nextAfterResume(date: string, weekday: number) {
  return nextCheckinDate(addIsoDays(date, CHECKIN.minPeriod - CHECKIN.minGapDays), weekday)
}

/** Пора ли чек-ин; null — режим выключен или плана ещё нет (нечего подводить). На паузе чек-ин не ждёт. */
export async function checkinStatus(s?: Settings): Promise<CheckinStatus | null> {
  s ??= await getSettings()
  if (!fatGoalOn(s) || !s.fatPlan) return null
  const today = iso(new Date())
  const last = (await checkins()).filter(c => c.date <= today).at(-1) ?? null
  // Новая программа после старой: отсчёт с её старта, иначе чек-ин «ждал» бы с прошлого раза.
  let anchor = last?.date ?? s.fatPlan.date
  if (s.program && s.program.startDate > anchor) anchor = s.program.startDate
  const resumed = s.program?.resumedAt
  const next = resumed && (!last || resumed >= last.date)
    ? nextAfterResume(resumed, s.checkinWeekday)
    : nextCheckinDate(anchor, s.checkinWeekday)
  return { due: !s.program?.pausedSince && today >= next, next, last }
}

/** Тексты итога чек-ина, когда этап сменился или идёт перерыв/удержание. */
function phaseTexts(change: PhaseChange | null, before: Program, after: Program, live: FatPlan): { note: string; action: string } | null {
  const kcal = `≈ ${live.calories} ккал`
  if (change) {
    if (change.to === 'block') return { note: `${change.text} План: ${live.calories} ккал, белок ${live.protein} г.`, action: `Новый блок: держи ${live.calories} ккал и белок ${live.protein} г, силовые — как обычно.` }
    if (change.to === 'completed') return { note: change.text, action: 'Выбери на «Сегодня»: остаться на удержании или выключить режим.' }
    return { note: `${change.text} Сейчас это ${kcal}.`, action: `Ешь около ${live.calories} ккал и держи белок ${live.protein} г — это часть плана, не срыв.` }
  }
  if (inDeficit(before)) return null
  const cur = currentPhase(after)
  const where = before.pausedSince ? 'Программа на паузе' : before.completedDate ? 'Удержание' : cur.type === 'break' ? 'Перерыв' : 'Удержание'
  return {
    note: `${where}: калории на уровне расхода — ${kcal}. Расход уточнил по твоим данным.`,
    action: `Ешь около ${live.calories} ккал и держи белок ${live.protein} г.`
  }
}

/**
 * Подводит неделю: собирает дневник, силовые, вес и замеры за период, считает
 * итог и новый план, ведёт этап программы, сохраняет чек-ин, план и программу.
 * prevPlan — план на момент открытия чек-ина (в перерыве — на уровне расхода):
 * замер внутри чек-ина мог уже пересчитать план, а «было» должно показывать то,
 * по чему человек жил неделю.
 */
export function completeCheckin(ratings: Ratings, prevPlan: FatPlan): Promise<CheckIn | null> {
  return serial(async () => {
    const s = await getSettings()
    if (s.program?.pausedSince) return null
    const input = await loadPlanInput(s)
    if (!input || !s.fatPlan) return null
    const today = input.today
    const last = (await checkins()).filter(c => c.date <= today).at(-1)
    if (last?.date === today) return last
    const resumed = s.program?.resumedAt
    const prev = last && (!input.phaseStart || last.date >= input.phaseStart) && (!resumed || last.date > resumed) ? last : null
    if (resumed && (!last || last.date <= resumed)) {
      if (today < nextAfterResume(resumed, s.checkinWeekday)) return null
      prevPlan = { ...prevPlan, date: resumed }
    }
    const { start } = checkinPeriod(prev?.date ?? prevPlan.date, today)
    const meals = await mealsBetween(start, addIsoDays(today, -1))
    const byDay = new Map<string, { kcal: number; protein: number; goal?: number | null }>()
    meals.forEach((m) => {
      const d = byDay.get(m.date) ?? { kcal: 0, protein: 0 }
      byDay.set(m.date, { kcal: d.kcal + m.calories, protein: d.protein + m.protein, goal: d.goal ?? m.dailyGoalSnapshot })
    })
    const body = input.body
    const latest = body.last
    const confirmed = body.trendFat != null && latest && latest.date >= start && (!last || latest.date > last.date)
    const trendFat = confirmed ? body.trendFat : null
    if (trendFat != null) input.fatPercent = trendFat
    const { checkin, plan, breakNote } = buildCheckin({
      today,
      plan: { ...input, prev: prevPlan },
      days: [...byDay].map(([date, v]) => ({ date, ...v })),
      workouts: await workoutsBetween(start, addIsoDays(today, -1)),
      activity: await activityBetween(start, addIsoDays(today, -1)),
      stepGoal: s.stepGoal || SCORE.stepGoalDefault,
      weights: body.weightReady ? body.weights.filter(w => w.date >= addIsoDays(start, -30) &&
        (!input.phaseStart || w.date >= input.phaseStart)) : [],
      body,
      rawWeight: body.weights.find(w => w.date === today)?.weight,
      workoutGoal: s.workoutGoal || CHECKIN.workoutGoalDefault,
      prev,
      ratings,
      phaseStart: input.phaseStart,
      inBlock: !!s.program && s.program.phases[s.program.currentPhase]?.type === 'block' && !s.program.pausedSince && !s.program.completedDate
    })
    const nextDate = nextCheckinDate(today, s.checkinWeekday)
    const before = s.program
    if (!before) {
      // Программы ещё нет (создастся при следующем запуске) — как в 3.23.
      return savePlanCheckin({ ...plan, nextDate }, null, checkin)
    }

    // Этап программы: переходы — только здесь (и конец перерыва при открытии).
    const { program, change } = checkinProgram(before, {
      today,
      trendFat,
      confirmFat: confirmed ? body.confirmFat : null,
      pace: input.pace,
      flat: checkin.decisionRate != null && checkin.decisionRate < CHECKIN.flat,
      diaryComplete: checkin.diaryDays >= Math.ceil(CHECKIN.diaryDays * checkin.periodDays / 7),
      weight: input.weight
    })

    // Хранимый план — всегда дефицитный план блока. В блоке он меняется по
    // правилам чек-ина; в перерыве и удержании калории блока «замораживаются»,
    // а расход уточняется — по нему считаются калории на уровне расхода.
    let stored: FatPlan
    if (change?.to === 'block') stored = { ...computePlan({ ...input, prev: null, phaseStart: today }), note: 'Новый блок — свежий дефицит по твоему текущему расходу' }
    else if (inDeficit(before)) stored = plan
    else stored = { ...s.fatPlan, tdee: plan.tdee, bmr: plan.bmr, observed: plan.observed, actualRate: plan.actualRate, weight: plan.weight, fatPercent: plan.fatPercent, date: today }
    stored = { ...stored, date: today, nextDate }

    const live = activePlan(stored, program)!
    const texts = phaseTexts(change, before, program, live)
    const out: CheckIn = {
      ...checkin,
      planAfter: { calories: live.calories, protein: live.protein, fat: live.fat, carbs: live.carbs },
      phaseTitle: change?.title ?? null,
      phaseText: change?.text ?? null
    }
    if (texts) { out.note = texts.note; out.action = texts.action }
    else if (breakNote) {
      // Совет 3.22 «поешь 1–2 недели на уровне расхода» теперь — обязательный перерыв
      // по плато внутри блока. Здесь плато блока ещё не набралось — не советуем лишнего.
      out.note = 'Вес стоит не первую неделю. Если так пойдёт и дальше в этом блоке, перерыв начнётся раньше — это часть плана.'
      out.action = 'Продолжай так же: записывай еду и взвешивайся 3–4 раза в неделю.'
    }
    if (trendFat != null) {
      const updated = forecast(program, today)
      const explanation = ` По свежим замерам тренд жира — ${fmtPct(trendFat)}.` +
        (updated ? ` Прогноз достижения цели — ${updated.text}.` : '')
      out.note += explanation
      if (inDeficit(program)) stored = { ...stored, note: stored.note + explanation }
    } else if (resumed && !program.calibratedAt) {
      out.note += body.weightReady
        ? ' Для уточнения срока нужны два близких замера процента жира с интервалом от трёх дней.'
        : ' После паузы жду три утренних взвешивания за пять дней или дольше.'
    }
    return savePlanCheckin(stored, { ...program, notice: null }, out)
  })
}

/**
 * Оценки дней за даты (включительно) — для полосы недели и «Прогресса».
 * Прошлые дни считаем от текущего плана (в перерыве — на уровне расхода):
 * исторических планов по дням нет, а шаг плана за неделю — не больше ±150 ккал.
 * null — режим выключен или плана ещё нет.
 */
export async function dayGrades(start: string, end: string, s?: Settings): Promise<Map<string, DayGrade> | null> {
  s ??= await getSettings()
  const plan = livePlan(s)
  if (!plan) return null
  const today = iso(new Date())
  const food = new Map<string, { kcal: number; protein: number }>()
  for (const m of await mealsBetween(start, end)) {
    const d = food.get(m.date) ?? { kcal: 0, protein: 0 }
    food.set(m.date, { kcal: d.kcal + m.calories, protein: d.protein + m.protein })
  }
  const workouts = new Set(await workoutsBetween(start, end))
  const act = new Map((await activityBetween(start, end)).map((a) => [a.date, a]))
  const t = { calories: plan.calories, protein: plan.protein, stepGoal: s.stepGoal || SCORE.stepGoalDefault }
  const out = new Map<string, DayGrade>()
  for (let d = start; d <= end; d = addIsoDays(d, 1)) {
    if (d > today) break
    const f = food.get(d)
    out.set(d, gradeDay({ kcal: f?.kcal ?? 0, protein: f?.protein ?? 0, workout: workouts.has(d) }, act.get(d) ?? null, t, d === today))
  }
  return out
}

// ---------- Запуск, пауза, выключение ----------

/** Предпросмотр для мастера запуска: программа и план на сегодня, режим ещё не включён. */
export async function previewProgram(target: number): Promise<{ program: Program; plan: FatPlan } | null> {
  const s = await getSettings()
  const input = await loadPlanInput(s, target)
  const m = (await measurements()).filter(m => m.date <= iso(new Date())).at(-1)
  if (!input || !m) return null
  const plan = computePlan(input)
  return { program: createProgram({ today: input.today, fat: m.fatPercent, weight: input.weight, female: input.female, target, pace: input.pace }), plan }
}

/** «Начать программу»: включает режим, план и программу одним сохранением. */
export function startProgram(target: number): Promise<boolean> {
  return serial(async () => {
    const pv = await previewProgram(target)
    if (!pv) return false
    const s = await getSettings()
    await saveSettings({
      targetFatPercent: target,
      fatPlan: { ...pv.plan, nextDate: nextCheckinDate(pv.plan.date, s.checkinWeekday) },
      program: pv.program
    })
    return true
  })
}

/**
 * Сменить темп (3.28): в блоке — сразу свежий план под новый темп, в перерыве и
 * удержании — только запоминаем (понадобится в следующем блоке).
 */
export function setPace(key: string): Promise<void> {
  return serial(async () => {
    const pace = parsePace(key)
    if (!pace) return
    const s = await saveSettings({ fatBurnPace: pace })
    if (!fatGoalOn(s) || (s.program && !inDeficit(s.program))) return
    const input = await loadPlanInput(s)
    if (!input) return
    const fresh = computePlan({ ...input, prev: null })
    const program = s.program ? retargetProgram(s.program, input.targetFat, input.fatPercent, input.weight, pace) : null
    await saveSettings({ program, fatPlan: { ...fresh, note: `Новый темп — план пересчитан: ${fresh.note.charAt(0).toLowerCase()}${fresh.note.slice(1)}`, nextDate: s.fatPlan?.nextDate ?? fresh.nextDate } })
  })
}

/** Выключить режим: программа заканчивается, ручные цели снова действуют. */
export function endProgram(): Promise<void> {
  return serial(async () => { await saveSettings({ targetFatPercent: null, fatPlan: null, program: null }) })
}

/** Старые паузы не хранили точку отсчёта. Берём исключительно записи до
 * паузы. План поддержания не используем как предыдущую цель дефицита. */
async function recoverPause(p: Program): Promise<Program> {
  if (!p.pausedSince || (p.pauseWeightKg && p.pauseFatPercent)) return p
  const last = addIsoDays(p.pausedSince, -1)
  const body = bodyEvidence(last, await weightsBetween(addIsoDays(last, -90), last),
    await measurements(), currentPhase(p).startDate, p.resumedAt)
  return {
    ...p,
    pauseWeightKg: p.pauseWeightKg ?? body.weight ?? p.startWeight,
    pauseFatPercent: p.pauseFatPercent ?? body.trendFat ?? p.calibratedFatPercent ?? currentPhase(p).startFat ?? p.startFat
  }
}

export function setProgramPaused(paused: boolean): Promise<void> {
  return serial(async () => {
    const s = await getSettings()
    if (!s.program || s.program.completedDate || !!s.program.pausedSince === paused) return
    const today = iso(new Date())
    if (paused) {
      const input = await loadPlanInput(s)
      const program = pauseProgram(s.program, today, {
        pauseWeightKg: input?.weight ?? s.program.startWeight,
        pauseFatPercent: input?.body.trendFat ?? input?.fatPercent ?? s.program.startFat,
        pauseCalories: inDeficit(s.program) ? s.fatPlan?.calories : undefined
      })
      const fatPlan = input && computePlan({ ...input, weight: program.pauseWeightKg!, fatPercent: program.pauseFatPercent! })
      await saveSettings({ program: { ...program, notice: null }, fatPlan: fatPlan ?? s.fatPlan })
      return
    }
    const program = resumeProgram(await recoverPause(s.program), today)
    const input = await loadPlanInput({ ...s, program })
    const previous = s.fatPlan && program.pauseCalories && inDeficit(program)
      ? { ...s.fatPlan, calories: program.pauseCalories } : null
    const plan = input ? computePlan({ ...input, prev: previous }) : s.fatPlan
    await saveSettings({
      program,
      fatPlan: plan && { ...plan, date: today, nextDate: nextAfterResume(today, s.checkinWeekday),
        note: 'План восстановлен по данным до паузы. Первые два дня вес может меняться из-за воды.' }
    })
  })
}

/** Сменили цель посреди программы — блоки до неё пересчитываются от текущего блока. */
export function retarget(target: number): Promise<void> {
  return serial(async () => {
    const s = await getSettings()
    const input = await loadPlanInput(s)
    const patch: Partial<Settings> = { targetFatPercent: target }
    if (s.program && input) patch.program = retargetProgram(s.program, target, input.fatPercent, input.weight, input.pace)
    await saveSettings(patch)
  })
}

export function updateProgram(patch: Partial<Program>): Promise<void> {
  return serial(async () => {
    const s = await getSettings()
    if (s.program) await saveSettings({ program: { ...s.program, ...patch } })
  })
}
