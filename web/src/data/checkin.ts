// Тренд веса и недельный чек-ин режима «Сжигание жира». Чистый модуль, как
// fatplan.ts: без IndexedDB, React и «сейчас» — всё приходит во входе, поэтому
// правила легко проверить скриптом. Пороги — в CHECKIN, чтобы тюнить в одном месте.
import { type FatPlan, type PlanInput, PLAN, addIsoDays, caloriesOnPlan, hasEnoughFood, computePlan, daysBetween, macrosFor, phaseRate, planFloor, plural } from './fatplan'
import { type DayActivity, SCORE, averageScore, gradeDay } from './dayscore'

export const CHECKIN = {
  /** Сглаживание тренда за один день: 0,25 — тренд «помнит» примерно неделю. */
  alpha: 0.25,
  /** Не чаще одного чек-ина за 5 дней — иначе неделя не успевает набраться. */
  minGapDays: 5,
  /** Период чек-ина, дней: обычно неделя; пропустил — до трёх. */
  minPeriod: 7,
  maxPeriod: 21,
  /** Темп по тренду считаем, только если тренд растянут хотя бы на 4 дня. */
  minRateDays: 4,
  /** «Дневник полный»: 5 записанных дней из 7. */
  diaryDays: 5,
  /**
   * «Хороший день» с 3.23 — оценка дня от 70 (dayscore.ts). Для дней без записи
   * активности остаётся правило 3.22: калории от −10% до +5% плана и белок от 90% цели.
   */
  goodLo: 0.9,
  goodHi: 1.05,
  proteinShare: 0.9,
  /** Белок от 90% нормы — хотя бы 5 дней из 7. */
  proteinDays: 5,
  /** Темп, % веса в неделю: < 0,2 — вес стоит, 0,4–1,0 — норма, > 1 — слишком быстро. */
  flat: 0.2,
  okLo: 0.4,
  fast: 1.0,
  fastKcal: 100,
  muscleKcal: 100,
  hungerKcal: 100,
  /** Вес стоит две недели: −100, если совсем не уходит (или растёт), иначе −50. */
  flatCut: 100,
  flatCutSmall: 50,
  /** Сколько недель «стоит», чтобы перестать резать и предложить перерыв. */
  flatBreakWeeks: 3,
  /** 3.28: прибавки не выше «расход − 10%»; красный сигнал 3 недели — без прибавок. */
  minDeficitShare: 0.1,
  redStopWeeks: 3,
  /** Средний темп за 2 чек-ина ниже 75% цели — −50 (−100, если ниже 30%); снижать — не чаще раза в 2 чек-ина. */
  slowShare: 0.75,
  cutGap: 2,
  /** С 3.28 по умолчанию 2 силовые: этого хватает, чтобы держать мышцы на дефиците. */
  workoutGoalDefault: 2,
  workoutGoalMin: 2,
  workoutGoalMax: 5,
  /** День чек-ина по ISO: 1 — понедельник … 7 — воскресенье (как java.time.DayOfWeek). */
  weekdayDefault: 7
} as const

// ---------- Тренд ----------

export interface TrendPoint { date: string; raw: number; value: number }

/**
 * Экспоненциально сглаженный тренд с учётом пропусков: между точками через
 * g дней вес нового значения — 1 − (1 − α)^g. Взвесился через неделю — новая
 * цифра почти целиком входит в тренд; каждый день — тренд гасит скачки воды.
 */
export function trendSeries(points: { date: string; value: number }[], alpha: number = CHECKIN.alpha): TrendPoint[] {
  const sorted = points.filter((p) => Number.isFinite(p.value) && p.value > 0).sort((a, b) => a.date.localeCompare(b.date))
  const out: TrendPoint[] = []
  for (const p of sorted) {
    const prev = out.at(-1)
    if (!prev) { out.push({ date: p.date, raw: p.value, value: p.value }); continue }
    const gap = Math.max(1, daysBetween(prev.date, p.date))
    const a = 1 - Math.pow(1 - alpha, gap)
    out.push({ date: p.date, raw: p.value, value: prev.value + a * (p.value - prev.value) })
  }
  return out
}

/**
 * Тренд для редких замеров (лента, весы с % жира) — по числу замеров, а не по дням (3.28):
 * при замерах раз в неделю «по дням» новый замер весил ~87%, и одна неточная лента
 * могла закрыть блок. Здесь каждый новый замер — половина тренда.
 */
export function trendByCount(points: { date: string; value: number }[], alpha = 0.5): TrendPoint[] {
  const sorted = points.filter((p) => Number.isFinite(p.value) && p.value > 0).sort((a, b) => a.date.localeCompare(b.date))
  const out: TrendPoint[] = []
  for (const p of sorted) {
    const prev = out.at(-1)
    if (prev && prev.date === p.date) { out[out.length - 1] = { date: p.date, raw: p.value, value: (out.at(-2)?.value ?? p.value) + (out.length > 1 ? alpha : 1) * (p.value - (out.at(-2)?.value ?? p.value)) }; continue }
    out.push({ date: p.date, raw: p.value, value: prev ? prev.value + alpha * (p.value - prev.value) : p.value })
  }
  return out
}

/** Отдельно проверяем вес и процент жира. Привес сам по себе ничего не
 * говорит о том, сколько изменилось жировой массы. Первый день — день возврата. */
export function bodyEvidence(
  today: string,
  weights: PlanInput['weights'],
  measurements: { date: string; fatPercent: number }[],
  phaseStart?: string | null,
  resumedAt?: string
) {
  const afterWater = resumedAt ? addIsoDays(resumedAt, 2) : null
  const clean = (date: string) => date <= today && (!afterWater || date >= afterWater)
  const weightStart = addIsoDays(today, -90)
  const validWeights = [...new Map(weights.filter(w => clean(w.date) && w.date >= weightStart && w.weight >= 30 && w.weight <= 300)
    .map(w => [w.date, w])).values()].sort((a, b) => a.date.localeCompare(b.date))
  const weightReady = !resumedAt || (validWeights.length >= 3 &&
    daysBetween(validWeights[0].date, validWeights.at(-1)!.date) >= 4 &&
    daysBetween(validWeights.at(-1)!.date, today) <= 7)
  const trend = trendSeries(validWeights.map(w => ({ date: w.date, value: w.weight })))
  const windowStart = addIsoDays(today, -20)
  const points = trendByCount(measurements
    .filter(m => clean(m.date) && m.date >= windowStart && (!phaseStart || m.date >= phaseStart) &&
      m.fatPercent >= 3 && m.fatPercent <= 60)
    .map(m => ({ date: m.date, value: m.fatPercent })))
  const last = points.at(-1)
  const earlier = last && trendAt(points, addIsoDays(last.date, -3))
  const fresh = last && daysBetween(last.date, today) <= 7
  const confirmed = fresh && earlier && Math.abs(last.raw - earlier.raw) <= 2
  return {
    weights: validWeights, weightReady, points, last, earlier,
    weight: weightReady ? trend.at(-1)?.value ?? null : null,
    trendFat: confirmed && weightReady ? last.value : null,
    confirmFat: confirmed ? Math.max(last.raw, earlier.raw) : null
  }
}

/** Последняя точка тренда не позже даты. */
export function trendAt(series: TrendPoint[], date: string): TrendPoint | null {
  let r: TrendPoint | null = null
  for (const p of series) if (p.date <= date) r = p
  return r
}

export interface TrendChange {
  /** Изменение тренда, кг (минус — вес уходит). */
  kg: number
  days: number
  /** Темп, % веса в неделю; плюс — вес уходит (как в плане). */
  pctPerWeek: number
  start: number
  end: number
}

/** Изменение тренда между датами; null — точек мало или они слишком близко. */
export function trendChange(series: TrendPoint[], from: string, to: string): TrendChange | null {
  const end = trendAt(series, to)
  if (!end) return null
  // Нет точки до начала периода — берём первую внутри (первая неделя режима).
  const start = trendAt(series, from) ?? series.find((p) => p.date > from && p.date <= to) ?? null
  if (!start) return null
  const days = daysBetween(start.date, end.date)
  if (days < CHECKIN.minRateDays) return null
  const kg = end.value - start.value
  return { kg, days, pctPerWeek: ((-kg / start.value) * 100 * 7) / days, start: start.value, end: end.value }
}

// ---------- Когда чек-ин ----------

/** ISO-день недели даты YYYY-MM-DD: 1 — понедельник … 7 — воскресенье. */
export function isoWeekday(date: string): number {
  const [y, m, d] = date.split('-').map(Number)
  return new Date(Date.UTC(y, m - 1, d)).getUTCDay() || 7
}

/**
 * Дата следующего чек-ина: первый «день чек-ина» не раньше, чем через 5 дней
 * после прошлого чек-ина (или старта плана). Пропустил воскресенье — чек-ин
 * висит до выполнения; сделал во вторник — следующий снова в воскресенье.
 */
export function nextCheckinDate(anchor: string, weekday: number): string {
  let d = addIsoDays(anchor, CHECKIN.minGapDays)
  while (isoWeekday(d) !== weekday) d = addIsoDays(d, 1)
  return d
}

export const checkinDue = (anchor: string, weekday: number, today: string): boolean => today >= nextCheckinDate(anchor, weekday)

export const WEEKDAYS_SHORT = ['Пн', 'Вт', 'Ср', 'Чт', 'Пт', 'Сб', 'Вс']
const WEEKDAYS_ACC = ['в понедельник', 'во вторник', 'в среду', 'в четверг', 'в пятницу', 'в субботу', 'в воскресенье']
export const weekdayAcc = (wd: number): string => WEEKDAYS_ACC[(wd - 1 + 7) % 7]

/** «сегодня» / «завтра» / «в воскресенье, через 3 дня». */
export function checkinWhen(next: string, today: string): string {
  const left = daysBetween(today, next)
  if (left <= 0) return 'сегодня'
  if (left === 1) return 'завтра'
  return `${weekdayAcc(isoWeekday(next))}, через ${left} ${plural(left, 'день', 'дня', 'дней')}`
}

// ---------- Итог недели ----------

export type Signal = 'green' | 'yellow' | 'red'
export interface Ratings { hunger: number | null; energy: number | null; sleep: number | null }
export interface PlanMacros { calories: number; protein: number; fat: number; carbs: number }

export interface CheckIn extends Ratings {
  date: string
  /** Первый день периода (включительно); период — до вчера, сегодняшняя еда ещё не съедена. */
  periodStart: string
  periodDays: number
  weight: number
  trendWeight: number
  trendChangeKg: number | null
  /** % веса в неделю по тренду, плюс — вес уходит. */
  ratePerWeek: number | null
  fatPercent: number | null
  fatChange: number | null
  diaryDays: number
  goodDays: number
  /** Средняя оценка дня за период (3.23); null — старый чек-ин или дней с данными нет. */
  avgScore: number | null
  proteinDays: number
  workouts: number
  workoutGoal: number
  signal: Signal
  signalText: string
  /** Сколько чек-инов подряд вес стоит (при полном дневнике). */
  flatWeeks: number
  /** 3.28: подряд красный сигнал мышц; темп, по которому решал чек-ин (внутри этапа); чек-инов с прошлого снижения. */
  redWeeks?: number
  decisionRate?: number | null
  sinceCut?: number
  planBefore: PlanMacros | null
  planAfter: PlanMacros
  /** Почему план такой. */
  note: string
  /** Одно конкретное действие на неделю. */
  action: string
  /**
   * Смена этапа программы на этом чек-ине (3.24): «Блок 1 завершён → 2 недели
   * перерыва» и почему. null/нет — этап не менялся (и у старых чек-инов).
   */
  phaseTitle?: string | null
  phaseText?: string | null
}

export interface CheckinInput {
  today: string
  /** Вход планировщика (вес, взвешивания, дневник за окно, замер…); prev — план до чек-ина. */
  plan: PlanInput & { prev: FatPlan }
  /** Еда по дням: калории и белок (хватает дней периода). */
  days: { date: string; kcal: number; protein: number; goal?: number | null }[]
  /** Даты отмеченных силовых. */
  workouts: string[]
  /** Шаги и сон по дням (3.23); нет записи за день — день оценивается по правилу 3.22. */
  activity?: DayActivity[]
  stepGoal?: number
  /** Взвешивания с запасом до начала периода — чтобы тренд успел «разогреться». */
  weights: { date: string; weight: number }[]
  body?: ReturnType<typeof bodyEvidence>
  workoutGoal: number
  /** Прошлый чек-ин; null — первый. */
  prev: CheckIn | null
  ratings: Ratings
  /** Начало текущего этапа и идёт ли блок дефицита (3.28): темп — только внутри этапа. */
  phaseStart?: string | null
  inBlock?: boolean
  rawWeight?: number
}

export interface CheckinResult { checkin: CheckIn; plan: FatPlan; breakNote: boolean }

const macros = (p: PlanMacros): PlanMacros => ({ calories: p.calories, protein: p.protein, fat: p.fat, carbs: p.carbs })
const f1 = (v: number) => v.toFixed(1).replace('.', ',')
const dn = (n: number) => `${n} ${plural(n, 'день', 'дня', 'дней')}`

/** Период чек-ина: с прошлого чек-ина (или старта плана), но от 7 до 21 дня. */
export function checkinPeriod(anchor: string | null, today: string): { start: string; days: number } {
  const since = anchor ? daysBetween(anchor, today) : CHECKIN.minPeriod
  const days = Math.min(CHECKIN.maxPeriod, Math.max(CHECKIN.minPeriod, since))
  return { start: addIsoDays(today, -days), days }
}

export function buildCheckin(input: CheckinInput): CheckinResult {
  const { today, prev, ratings } = input
  const prevPlan = input.plan.prev
  const { start, days: n } = checkinPeriod(prev?.date ?? prevPlan.date, today)
  // Пороги «из 7» растягиваем на длинный период (пропустил чек-ин — 10 дней и т.п.).
  const scale = n / 7
  const diaryNeed = Math.ceil(CHECKIN.diaryDays * scale)
  const proteinNeed = Math.ceil(CHECKIN.proteinDays * scale)
  const workoutNeed = Math.max(1, Math.ceil(input.workoutGoal * scale))
  const inPeriod = (d: string) => d >= start && d < today

  // 1. Дневник: записанные дни, «хорошие» дни, дни с белком.
  const period = input.days.filter((d) => inPeriod(d.date))
  const logged = period.filter(d => hasEnoughFood(d.kcal, d.goal || prevPlan.calories))
  const diaryDays = logged.length
  const tested = caloriesOnPlan(logged.filter(d => !input.phaseStart || d.date >= input.phaseStart), prevPlan.calories, diaryNeed)
  const proteinOk = (d: { protein: number }) => d.protein >= prevPlan.protein * CHECKIN.proteinShare
  const proteinDays = logged.filter(proteinOk).length
  // Хорошие дни — по оценке дня; день без записи шагов/сна — по старому правилу (внутри gradeDay).
  const workoutSet = new Set(input.workouts.filter(inPeriod))
  const actBy = new Map((input.activity ?? []).filter((a) => inPeriod(a.date)).map((a) => [a.date, a]))
  const foodBy = new Map(logged.map((d) => [d.date, d]))
  const targets = { calories: prevPlan.calories, protein: prevPlan.protein, stepGoal: input.stepGoal ?? SCORE.stepGoalDefault }
  const grades = Array.from({ length: n }, (_, i) => {
    const date = addIsoDays(start, i)
    const f = foodBy.get(date)
    return gradeDay({ kcal: f?.kcal ?? 0, protein: f?.protein ?? 0, workout: workoutSet.has(date) }, actBy.get(date) ?? null, { ...targets, calories: f?.goal || targets.calories })
  })
  const goodDays = grades.filter((g) => g.good).length
  // Средний балл — только если в периоде есть дни с записью активности: у недели
  // целиком «до 3.23» сна в оценке нет, и цифра была бы заниженной.
  const avgScore = actBy.size ? averageScore(grades) : null
  const workouts = workoutSet.size
  const diaryComplete = diaryDays >= diaryNeed

  // 2. Вес по тренду — темп недели не прыгает от воды и соли.
  const series = trendSeries(input.weights.map((w) => ({ date: w.date, value: w.weight })))
  const trendNow = trendAt(series, today)
  const ch = trendChange(series, start, today)
  const phaseDays = input.phaseStart ? daysBetween(input.phaseStart, today) : null
  const early = phaseDays != null && phaseDays < PLAN.earlyPhaseDays
  const rate = early ? null : ch?.pctPerWeek ?? null
  const fast = rate != null && rate > CHECKIN.fast

  // 3. Одна и та же пара не должна давать повторную дельту на следующей неделе.
  const body = input.body
  const lastM = body?.last && body.last.date >= start ? body.last : null
  const fatChange = lastM && body?.earlier && body.confirmFat != null && (!prev || lastM.date > prev.date)
    ? lastM.raw - body.earlier.raw : null

  // 4. Сигнал «мышцы целы»: данных о весах на штанге нет, поэтому по косвенным —
  // силовые, белок и не слишком быстрый темп. Каждый провал — шаг к красному.
  const fails: string[] = []
  if (workouts < workoutNeed) fails.push(`силовых ${workouts} из ${workoutNeed} — мышцам нужен повод оставаться`)
  if (proteinDays < proteinNeed) fails.push(`белка хватало ${dn(proteinDays)} из ${n} — добирай до ${prevPlan.protein} г`)
  if (fast) fails.push('вес снижается быстрее 1% в неделю, стоит проверить питание и восстановление')
  const signal: Signal = !diaryComplete ? 'yellow' : fails.length === 0 ? 'green' : fails.length === 1 ? 'yellow' : 'red'
  const signalText = !diaryComplete
    ? 'По неполному дневнику нельзя оценить питание и нагрузку. Отмечай приёмы пищи и силовые тренировки.'
    : signal === 'green'
    ? 'По записям белка и силовых достаточно для текущего плана.'
    : `${fails.join('; ')}.`.replace(/^./, (c) => c.toUpperCase())

  // 5. Новый план. Расход и БЖУ — тем же планировщиком; калории — по правилам чек-ина (3.28).
  const base = computePlan({ ...input.plan, prev: prevPlan })
  const floor = planFloor(input.plan.female, base.bmr)
  const hungry2 = ratings.hunger === 5 && prev?.hunger === 5
  // Вес стоит — значит, план уже около расхода; ниже плана «поддержку» не называем.
  const maintenance = Math.round(Math.max(base.tdee, prevPlan.calories) / 10) * 10
  // Темп для решений — только внутри этапа (без первых дней воды); первые 15 дней блока не оцениваем.
  const decisionRate = early ? null : phaseRate({ ...input.plan, phaseStart: input.phaseStart ?? null }) ?? rate
  const canReduce = tested && base.actualRate != null
  const flat = canReduce && decisionRate != null && decisionRate < CHECKIN.flat
  const flatWeeks = flat ? (prev?.flatWeeks ?? 0) + 1 : 0
  const samePhase = !!prev && !prev.phaseTitle
  const prevRate = samePhase ? prev?.decisionRate ?? null : null
  const avgRate = decisionRate == null ? null : prevRate != null ? (decisionRate + prevRate) / 2 : decisionRate
  const slow = avgRate != null && avgRate < base.targetRate * CHECKIN.slowShare
  const redWeeks = signal === 'red' ? (prev?.redWeeks ?? 0) + 1 : 0
  const sinceCut = samePhase ? (prev?.sinceCut ?? 99) : 99
  const ceiling = Math.round(base.tdee * (1 - CHECKIN.minDeficitShare) / 10) * 10
  let delta = 0
  let note = ''
  let breakNote = false
  let keep = false as boolean
  const boost = (kcal: number, text: (n: number) => string) => {
    const room = ceiling - prevPlan.calories
    if (room < 10) {
      keep = true
      note = 'Калории уже почти на уровне расхода — дальше не добавляю. Если легче не становится, лучше 2 недели перерыва, чем дефицит без дефицита.'
    } else {
      delta = Math.min(kcal, room)
      note = text(delta)
    }
  }
  if (!diaryComplete) {
    keep = true
    note = `Дневник заполнен ${diaryDays} из ${n} дней — по таким данным легко ошибиться, поэтому калории не меняю.`
  } else if (signal === 'red' && redWeeks >= CHECKIN.redStopWeeks) {
    keep = true
    note = `Сигнал мышц красный ${redWeeks}-ю неделю — прибавки калорий тут не помогут. Добери белок и силовые; если сейчас не до этого — поставь программу на паузу.`
  } else if (signal === 'red') {
    boost(CHECKIN.muscleKcal, (d) => `+${d} ккал: сейчас главное — сберечь мышцы, поэтому дефицит чуть мягче.`)
  } else if (hungry2) {
    boost(CHECKIN.hungerKcal, (d) => `+${d} ккал: ты вторую неделю очень голоден — так долго не продержаться, сделаем дефицит мягче.`)
  } else if (early) {
    note = 'В начале этапа вес меняется из-за воды и гликогена — темп оценю с третьей недели, калории без изменений.'
  } else if (decisionRate == null) {
    note = 'Взвешиваний пока мало, чтобы увидеть тренд, — калории без изменений. Взвешивайся 3–4 раза в неделю, утром.'
  } else if (decisionRate > CHECKIN.fast) {
    boost(CHECKIN.fastKcal, (d) => `Вес уходит быстро (${f1(decisionRate)}% в неделю) — +${d} ккал, чтобы уходил жир, а не мышцы.`)
  } else if (slow && !tested) {
    keep = true
    note = 'Питание за период отличается от плана. Калории не снижаю.'
  } else if (slow && base.actualRate == null) {
    keep = true
    note = 'Для снижения калорий нужно хотя бы 4 взвешивания за 10 дней или дольше.'
  } else if (flat && flatWeeks >= CHECKIN.flatBreakWeeks) {
    breakNote = true
    note = `Вес стоит ${flatWeeks}-ю неделю. Дальше не урезаю: попробуй 1–2 недели поесть на уровне расхода (≈ ${maintenance} ккал) — это даст отдых голове и телу, потом продолжим.`
  } else if (slow && prevRate != null && sinceCut < CHECKIN.cutGap) {
    note = 'Темп ниже цели, но план недавно уже снижал — жду неделю, пока правка сработает.'
  } else if (slow && prevRate != null) {
    delta = -(avgRate! < base.targetRate * 0.3 ? CHECKIN.flatCut : CHECKIN.flatCutSmall)
    note = `Темп ${f1(avgRate!)}% в неделю за две недели при цели ${f1(base.targetRate)}% — −${-delta} ккал.`
  } else if (slow) {
    note = `Темп ${f1(avgRate!)}% в неделю при цели ${f1(base.targetRate)}% — если так же через неделю, чуть снижу калории.`
  } else {
    note = `Темп ${f1(decisionRate)}% в неделю при цели ${f1(base.targetRate)}% — калории без изменений.`
  }

  let plan: FatPlan
  const nextDate = addIsoDays(today, 7)
  if (keep && !(body?.weightReady && fatChange != null) && prevPlan.calories >= floor) {
    plan = { ...base, ...macros(prevPlan), note, date: today, nextDate }
  } else {
    // Шаг — не больше ±150 за раз; пол важнее шага.
    let calories = Math.max(prevPlan.calories - PLAN.maxStep, Math.min(prevPlan.calories + PLAN.maxStep, prevPlan.calories + delta))
    if (calories < floor) {
      note = `Нижняя граница по текущим замерам — ${floor} ккал. Ниже неё калории не снижаю.`
      calories = floor
    }
    const m = macrosFor(calories, input.plan.weight, input.plan.fatPercent ?? (input.plan.female ? 32 : 25))
    plan = { ...base, calories, ...m, note, date: today, nextDate }
  }

  const action = !diaryComplete
    ? 'Записывай еду каждый день — даже примерно и даже перекусы. Так я пойму, что работает.'
    : proteinDays < proteinNeed
      ? `Белок — в каждый приём пищи: творог, яйца, курица, рыба. Цель — ${plan.protein} г в день.`
      : workouts < workoutNeed
        ? `Силовые: ${input.workoutGoal} в неделю. Выбери дни прямо сейчас и отмечай каждую.`
        : fast
          ? 'Ешь весь план и не урезай сверх него — так уходит жир, а не мышцы.'
          : !tested
            ? 'Сначала проверь текущую цель по калориям и полноту записей за неделю.'
            : breakNote
            ? `Неделя-другая на ${maintenance} ккал — без вины, это часть плана.`
            : 'Продолжай так же — всё работает.'

  const checkin: CheckIn = {
    date: today,
    periodStart: start,
    periodDays: n,
    weight: input.rawWeight ?? input.plan.weight,
    trendWeight: Math.round((trendNow?.value ?? input.plan.weight) * 10) / 10,
    trendChangeKg: ch ? Math.round(ch.kg * 100) / 100 : null,
    ratePerWeek: rate == null ? null : Math.round(rate * 100) / 100,
    fatPercent: lastM?.raw ?? null,
    fatChange: fatChange == null ? null : Math.round(fatChange * 10) / 10,
    ...ratings,
    diaryDays, goodDays, avgScore, proteinDays, workouts, workoutGoal: workoutNeed,
    signal, signalText, flatWeeks,
    redWeeks,
    decisionRate: !canReduce || decisionRate == null ? null : Math.round(decisionRate * 100) / 100,
    sinceCut: plan.calories < prevPlan.calories ? 1 : Math.min(99, sinceCut + 1),
    planBefore: macros(prevPlan),
    planAfter: macros(plan),
    note, action
  }
  return { checkin, plan, breakNote }
}

/** Бэкап: проверяем форму записи, мусор отбрасываем. */
export function parseCheckin(v: unknown): CheckIn | null {
  if (!v || typeof v !== 'object') return null
  const o = v as Record<string, unknown>
  const date = o.date
  if (typeof date !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(date)) return null
  const n = (k: string, d = 0) => (Number.isFinite(Number(o[k])) && o[k] != null ? Number(o[k]) : d)
  const opt = (k: string) => (o[k] == null || !Number.isFinite(Number(o[k])) ? null : Number(o[k]))
  const rating = (k: string) => { const r = opt(k); return r != null && r >= 1 && r <= 5 ? Math.round(r) : null }
  const pm = (x: unknown): PlanMacros | null => {
    if (!x || typeof x !== 'object') return null
    const q = x as Record<string, unknown>
    const c = Number(q.calories)
    return Number.isFinite(c) && c > 0 ? { calories: c, protein: Number(q.protein) || 0, fat: Number(q.fat) || 0, carbs: Number(q.carbs) || 0 } : null
  }
  // В Android план сохранён плоскими полями caloriesAfter, proteinAfter и т. д.
  const flat = (suffix: 'Before' | 'After') => pm({
    calories: o['calories' + suffix], protein: o['protein' + suffix],
    fat: o['fat' + suffix], carbs: o['carbs' + suffix]
  })
  const after = pm(o.planAfter) ?? flat('After')
  const signal = o.signal ?? o.muscleSignal
  const signalText = o.signalText ?? o.signalNote
  const action = o.action ?? o.nextAction
  const phaseTitle = o.phaseTitle ?? o.phaseChange
  if (!after) return null
  return {
    date,
    periodStart: typeof o.periodStart === 'string' ? o.periodStart : addIsoDays(date, -n('periodDays', 7)),
    periodDays: n('periodDays', 7),
    weight: n('weight'), trendWeight: n('trendWeight', n('weight')),
    trendChangeKg: opt('trendChangeKg'), ratePerWeek: opt('ratePerWeek') ?? opt('weeklyRatePercent'),
    fatPercent: opt('fatPercent'), fatChange: opt('fatChange'),
    hunger: rating('hunger'), energy: rating('energy'), sleep: rating('sleep'),
    diaryDays: n('diaryDays'), goodDays: n('goodDays'), avgScore: opt('avgScore'), proteinDays: n('proteinDays'),
    workouts: n('workouts'), workoutGoal: n('workoutGoal', CHECKIN.workoutGoalDefault),
    signal: signal === 'green' || signal === 'red' ? signal : 'yellow',
    signalText: typeof signalText === 'string' ? signalText : '',
    flatWeeks: n('flatWeeks'),
    redWeeks: n('redWeeks'), decisionRate: opt('decisionRate'), sinceCut: n('sinceCut', 99),
    planBefore: pm(o.planBefore) ?? flat('Before'), planAfter: after,
    note: typeof o.note === 'string' ? o.note : '',
    action: typeof action === 'string' ? action : '',
    phaseTitle: typeof phaseTitle === 'string' ? phaseTitle : null,
    phaseText: typeof o.phaseText === 'string' ? o.phaseText : null
  }
}

/** Строка для ИИ-помощника. */
export function checkinContext(c: CheckIn): string {
  const parts = [`последний чек-ин ${c.date}: тренд веса ${f1(c.trendWeight)} кг`]
  if (c.ratePerWeek != null) parts.push(`темп ${c.ratePerWeek > 0 ? '−' : '+'}${f1(Math.abs(c.ratePerWeek))}% веса в неделю`)
  if (c.fatPercent != null) parts.push(`жир ${f1(c.fatPercent)}%${c.fatChange != null ? ` (${c.fatChange > 0 ? '+' : ''}${f1(c.fatChange)})` : ''}`)
  parts.push(`дневник ${c.diaryDays}/${c.periodDays} дней, хороших дней ${c.goodDays}${c.avgScore != null ? `, средняя оценка дня ${c.avgScore}/100` : ''}, силовых ${c.workouts}/${c.workoutGoal}`)
  parts.push(`сигнал мышц: ${c.signal === 'green' ? 'зелёный' : c.signal === 'yellow' ? 'жёлтый' : 'красный'}`)
  if (c.hunger != null) parts.push(`голод ${c.hunger}/5, энергия ${c.energy ?? '—'}/5, сон ${c.sleep ?? '—'}/5`)
  parts.push(`план ${c.planBefore ? `${c.planBefore.calories} → ` : ''}${c.planAfter.calories} ккал (${c.note})`)
  parts.push(`задача недели: ${c.action}`)
  if (c.phaseTitle) parts.push(`смена этапа: ${c.phaseTitle}`)
  return parts.join('; ') + '.'
}
