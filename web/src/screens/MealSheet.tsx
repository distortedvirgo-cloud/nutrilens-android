// Детали блюда: фото, плашки КБЖУ, оценка состава, продукты, мысли ИИ, действия.
import { useState } from 'react'
import { type Meal, addFavorite, deleteMeal, favorites, getMeal, putMeal } from '../data/db'
import { saveMealEdit } from '../data/actions'
import {
  amount, CHECK_ESTIMATE, EDITED_PORTION, energyConflict, fromRecipe, grams, knownEnergy, macroCalories,
  MANUAL_NUTRITION, manualMeal, MISSING_MACROS, parseAmount, scaleMeal
} from '../data/mealPortion'
import { healthLabel, healthScoreOf } from '../data/insights'
import { Photo, Sheet, useData, useSheetClose, useToast, Md, Segmented } from '../ui/kit'
import { IcEdit, IcSpark, IcStar, IcTrash } from '../ui/icons'

export function MealSheet({ mealId, onClose, onRefine }: { mealId: string; onClose: () => void; onRefine: (m: Meal) => void }) {
  return (
    <Sheet onClose={onClose} label="Блюдо">
      <MealBody mealId={mealId} onRefine={onRefine} />
    </Sheet>
  )
}

function MealBody({ mealId, onRefine }: { mealId: string; onRefine: (m: Meal) => void }) {
  const close = useSheetClose()
  const toast = useToast()
  const meal = useData(() => getMeal(mealId), [mealId], undefined as Meal | undefined)
  const isFav = useData(async () => {
    const m = await getMeal(mealId)
    return !!m && (await favorites()).some((f) => f.name === m.name && Math.abs(f.calories - m.calories) < 0.5)
  }, [mealId], false)
  const [editing, setEditing] = useState<Meal | null>(null)
  const [photo, setPhoto] = useState<string>()
  if (editing) return <EditForm meal={editing} onDone={() => setEditing(null)} />
  if (!meal) return <div style={{ height: 200 }} />

  const selectedPhoto = photo && meal.photoIds.includes(photo) ? photo : meal.photoIds[0]
  const hs = healthScoreOf(meal)
  const hc = hs == null ? undefined : hs >= 75 ? 'var(--primary)' : hs >= 50 ? 'var(--water-deep)' : hs >= 25 ? 'var(--tertiary)' : 'var(--error)'

  const weight = grams(meal)
  const manual = meal.aiThoughts.includes(MANUAL_NUTRITION)
  const macroValue = (n: number) => n === 0 && meal.aiThoughts.includes(MISSING_MACROS) ? null : n
  const warning = meal.aiThoughts.startsWith(CHECK_ESTIMATE) ? meal.aiThoughts.split('\n\n')[0] : ''
  const caption = warning || (energyConflict(meal) ? 'Проверьте оценку. Калории заметно расходятся с БЖУ.'
    : manual ? MANUAL_NUTRITION : meal.aiThoughts.includes(MISSING_MACROS) ? MISSING_MACROS
      : meal.confidenceScore >= 1 && meal.confidenceScore <= 5 ? 'Оценка приблизительная. Уточни вес порции или состав блюда.' : '')
  const notes = meal.aiThoughts.slice(warning.length).trim()

  return (
    <div className="col gap-16">
      {selectedPhoto && (
        <Photo key={selectedPhoto} id={selectedPhoto} kind="full" alt={meal.name}
          style={{ width: '100%', height: 230, borderRadius: 24, animation: 'rise 420ms var(--ease-emph) both' }} />
      )}
      {meal.photoIds.length > 1 && (
        <div className="row gap-8" style={{ overflowX: 'auto' }}>
          {meal.photoIds.map((id, index) => (
            <button key={id} aria-label={'Фото ' + (index + 1)} aria-pressed={id === selectedPhoto} onClick={() => setPhoto(id)}
              style={{ flexShrink: 0, borderRadius: 16, padding: 2, border: '2px solid ' + (id === selectedPhoto ? 'var(--primary)' : 'transparent') }}>
              <Photo id={id} style={{ display: 'block', width: 58, height: 58, borderRadius: 12 }} />
            </button>
          ))}
        </div>
      )}
      <div>
        <div className="overline num">{meal.time}</div>
        <div className="h1">{meal.name}</div>
      </div>
      <div style={{ display: 'grid', gridTemplateColumns: '1.2fr 1fr 1fr 1fr', gap: 8 }}>
        <Tile v={meal.calories} l="ккал" c="var(--primary)" />
        <Tile v={macroValue(meal.protein)} l="белки" c="var(--protein)" />
        <Tile v={macroValue(meal.fat)} l="жиры" c="var(--fat)" />
        <Tile v={macroValue(meal.carbs)} l="углев." c="var(--carbs)" />
      </div>
      {caption && <div className="small" style={{ fontSize: 14 }}>{caption}</div>}
      <button className="btn btn-soft full" onClick={() => setEditing(meal)}><IcEdit size={18} />Порция и КБЖУ</button>
      {hs != null && <div className="row gap-12" style={{ padding: 14, borderRadius: 18, background: `color-mix(in srgb, ${hc} 11%, transparent)` }}>
        <span className="num" style={{ fontSize: 22, fontWeight: 800, color: hc }}>{hs}</span>
        <div className="grow">
          <div className="title">{meal.healthScore == null ? 'Баланс БЖУ' : healthLabel(hs)}</div>
          {meal.healthScore == null
            ? <div className="small">Учтены только пропорции белков, жиров и углеводов.</div>
            : meal.healthNote && <div className="small">{meal.healthNote}</div>}
        </div>
      </div>}
      {meal.items.length > 0 && (
        <div className="col">
          <div className="title" style={{ marginBottom: 6 }}>{fromRecipe(meal) && weight != null ? 'Готовая порция' : 'Состав'}{weight != null && ' · ' + amount(weight) + ' г'}</div>
          {manual && <div className="small">КБЖУ указаны для всего блюда.</div>}
          {meal.items.map((it, i) => (
            <div key={i} className="row gap-12" style={{ padding: '10px 0', borderTop: i ? '1px solid var(--hairline)' : 'none', alignItems: 'flex-start' }}>
              <div className="grow">
                <div style={{ fontWeight: 700 }}>{it.name}</div>
                {!manual && it.breakdown && <div className="small">{it.breakdown}</div>}
              </div>
              <div style={{ textAlign: 'right' }}>
                {!manual && knownEnergy(it) && <div className="num" style={{ fontWeight: 800 }}>{Math.round(it.calories)} ккал</div>}
                {it.weightG > 0 && <div className="label num">{amount(it.weightG)} г</div>}
              </div>
            </div>
          ))}
        </div>
      )}
      {notes && !manual && notes !== caption && !notes.includes(EDITED_PORTION) && (
        <div>
          <div className="title" style={{ marginBottom: 6 }}>О расчёте</div>
          <div className="small" style={{ fontSize: 14 }}><Md text={notes} /></div>
        </div>
      )}
      <div className="row gap-10">
        <button className="btn btn-brand grow" onClick={() => { close(); setTimeout(() => onRefine(meal), 220) }}><IcSpark size={18} />Уточнить</button>
      </div>
      <div className="row gap-10">
        <button className="btn btn-soft grow sm" disabled={isFav} onClick={async () => { await addFavorite(meal); toast('Добавлено в избранное') }}>
          <IcStar size={18} />{isFav ? 'В избранном' : 'В избранное'}
        </button>
        <button className="btn btn-danger grow sm" onClick={async () => {
          const removed = await deleteMeal(meal.id)
          close()
          if (removed) toast('Запись удалена', { label: 'Вернуть', run: () => putMeal(removed) })
        }}><IcTrash size={18} />Удалить</button>
      </div>
    </div>
  )
}

const Tile = ({ v, l, c }: { v: number | null; l: string; c: string }) => (
  <div style={{ padding: '12px 6px', borderRadius: 18, textAlign: 'center', background: `color-mix(in srgb, ${c} 11%, transparent)` }}>
    <div className="num" style={{ fontSize: 20, fontWeight: 800, color: c }}>{v == null ? '—' : Math.round(v)}</div>
    <div className="label">{l}</div>
  </div>
)

type PortionMode = 'percent' | 'weight' | 'manual'

function EditForm({ meal, onDone }: { meal: Meal; onDone: () => void }) {
  const toast = useToast()
  const weight = grams(meal)
  const [mode, setMode] = useState<PortionMode>('percent')
  const [saving, setSaving] = useState(false)
  const [f, setF] = useState({
    name: meal.name, percent: '100', weight: weight != null ? amount(weight) : '',
    calories: amount(meal.calories), protein: amount(meal.protein), fat: amount(meal.fat), carbs: amount(meal.carbs)
  })
  const options: [PortionMode, string][] = [['percent', 'Доля']]
  if (weight != null) options.push(['weight', 'Вес'])
  options.push(['manual', 'Вручную'])
  const value = (text: string, previous: number) => text === amount(previous) ? previous : parseAmount(text)
  function previewMeal(): Meal | null {
    if (mode === 'percent') return scaleMeal(meal, (parseAmount(f.percent) ?? 0) / 100)
    if (mode === 'weight') return weight != null ? scaleMeal(meal, (value(f.weight, weight) ?? 0) / weight) : null
    const calories = value(f.calories, meal.calories), protein = value(f.protein, meal.protein)
    const fat = value(f.fat, meal.fat), carbs = value(f.carbs, meal.carbs)
    return calories != null && protein != null && fat != null && carbs != null
      ? manualMeal(meal, { calories, protein, fat, carbs }) : null
  }
  const preview = previewMeal()
  const newWeight = preview && grams(preview)
  const save = async () => {
    if (!f.name.trim() || !preview || saving) return
    setSaving(true)
    try {
      await saveMealEdit(meal, { ...preview, name: f.name.trim() })
      toast('Сохранено')
      onDone()
    } catch (error) {
      toast((error as Error).message)
    } finally {
      setSaving(false)
    }
  }
  const field = (key: keyof typeof f, label: string) => (
    <div className="grow" style={{ minWidth: 0 }}>
      <label className="field-label" htmlFor={`e-${key}`}>{label}</label>
      <input id={`e-${key}`} className="field num" inputMode={key === 'name' ? 'text' : 'decimal'} value={f[key]}
        onChange={e => setF({ ...f, [key]: e.target.value })} />
    </div>
  )
  return (
    <div className="col gap-14">
      <div className="h1">Порция и КБЖУ</div>
      {field('name', 'Название')}
      <Segmented<PortionMode> options={options} value={mode} onChange={setMode} />
      {mode === 'manual' ? <>
        {field('calories', 'Калории, ккал')}
        <div className="row gap-8">{field('protein', 'Белки, г')}{field('fat', 'Жиры, г')}{field('carbs', 'Углев., г')}</div>
        {!!meal.items.length && <div className="small">При изменении КБЖУ останутся общие значения для блюда, названия и вес продуктов.</div>}
      </> : <>
        {mode === 'percent' ? <>
          <div className="row gap-8">
            {[50, 75, 100].map(n => <button key={n} className={'btn sm grow ' + (parseAmount(f.percent) === n ? 'btn-brand' : 'btn-soft')}
              onClick={() => setF({ ...f, percent: String(n) })}>{n} %</button>)}
          </div>
          {field('percent', 'Доля от текущей порции, %')}
        </> : weight != null && field('weight', fromRecipe(meal) ? `Вес готовой порции, г · сейчас ${amount(weight)} г` : `Съедено, г · сейчас по сумме продуктов ${amount(weight)} г`)}
        <div className="small">Все продукты и КБЖУ изменятся пропорционально.</div>
      </>}
      {preview ? <div className="col gap-6" aria-live="polite">
        <div className="title num">{amount(preview.calories)} ккал{newWeight != null && ' · ' + amount(newWeight) + ' г'}</div>
        {preview.aiThoughts.includes(MISSING_MACROS) ? <div className="small">{MISSING_MACROS}</div>
          : <div className="small num">Б {amount(preview.protein)} г · Ж {amount(preview.fat)} г · У {amount(preview.carbs)} г</div>}
        {energyConflict(preview) && <div className="small" style={{ color: 'var(--error)' }}>
          Проверь КБЖУ. По белкам, жирам и углеводам получается около {Math.round(macroCalories(preview))} ккал.
        </div>}
      </div> : <div className="small" style={{ color: 'var(--error)' }}>
        {mode === 'manual' ? 'Проверь значения КБЖУ' : 'Введи число больше нуля'}
      </div>}
      <div className="row gap-10">
        <button className="btn btn-soft grow" disabled={saving} onClick={onDone}>Отмена</button>
        <button className="btn btn-brand grow" disabled={!preview || !f.name.trim() || saving} onClick={save}>Сохранить</button>
      </div>
    </div>
  )
}
