import { useQuery } from '@tanstack/react-query'
import { Icon } from '../studio/icons'
import { STEPS } from './avatarLabApi'
import { getAvatarOs } from './os/osApi'
import { TABS, TAB_STEPS, type LabTab } from './os/steps'
import type { AvatarOsOverview, AvatarOsStepKey, AvatarRunSummary } from '../../lib/types'

interface Stage { key: LabTab; no: number; label: string; hint: string; optional: boolean; done: number; parts: number; running: boolean }

/**
 * The whole Avatar Lab as five numbered stages, each built on the one before: the same look as an
 * avatar's own steps. A stage is done when each of its steps has a finished (or chosen) result.
 */
export function Journey({ companyId, tab, runs, onOpen }: {
  companyId: number
  tab: LabTab
  runs: AvatarRunSummary[] | undefined
  onOpen: (tab: LabTab) => void
}) {
  // Shared with the stage pages, which keep it fresh while something is being written.
  const os = useQuery<AvatarOsOverview>({ queryKey: ['avatar-os', companyId], queryFn: () => getAvatarOs(companyId) })

  const finished = (key: AvatarOsStepKey) =>
    !!os.data?.steps.find((s) => s.step === key)?.works.some((w) => w.inUse || (w.status === 'READY' && w.hasOutput))
  const writing = (keys: AvatarOsStepKey[]) =>
    !!os.data?.steps.some((s) => keys.includes(s.step) && s.works.some((w) => w.status === 'RUNNING'))

  const stages: Stage[] = TABS.map((t) => {
    if (t.key === 'avatar') {
      // The 14 steps of the primary avatar, else the newest attempt; the last one counts once it is saved as primary.
      const primary = runs?.find((r) => r.primary)
      const shown = primary ?? runs?.[0]
      const written = shown?.done.length ?? 0
      return { ...t, done: primary ? written : Math.min(written, STEPS.length - 1), parts: STEPS.length,
               running: !!runs?.some((r) => r.status === 'RUNNING') }
    }
    const keys = TAB_STEPS[t.key]
    const extra = t.key === 'offer' ? [!!os.data?.offerDetails || !!os.data?.offerSkipped] : []
    const parts = [...extra, ...keys.map(finished)]
    return { ...t, done: parts.filter(Boolean).length, parts: parts.length, running: writing(keys) }
  })
  // Progress and "Next" follow the stages every AI call relies on; the optional ones are there when needed.
  const required = stages.filter((s) => !s.optional)
  const total = required.reduce((n, s) => n + s.parts, 0)
  const done = required.reduce((n, s) => n + s.done, 0)
  const percent = Math.round((done / total) * 100)
  const next = required.find((s) => s.done < s.parts)
  const optional = stages.filter((s) => s.optional).map((s) => `${s.no} ${s.label}`).join(', ')

  return (
    <nav aria-label="Avatar Lab stages" className="mb-6">
      <div className="mb-2 flex items-baseline justify-between gap-3 text-xs">
        <span className="text-gray-300">
          {os.isError ? 'Could not load the later stages' : next ? `Next: ${next.no} ${next.label}` : `Avatar and offer are ready · optional: ${optional}`}
        </span>
        <span className="tabular-nums text-gray-400">{done} of {total} steps · {percent}%</span>
      </div>
      <div className="h-2 overflow-hidden rounded-full bg-white/10" role="progressbar" aria-label="Avatar Lab progress"
           aria-valuemin={0} aria-valuemax={100} aria-valuenow={percent}>
        <div className="lab-bar h-full rounded-full" style={{ width: `${Math.max(percent, 2)}%` }} />
      </div>
      <ol className="mt-4 grid grid-cols-2 gap-2 sm:grid-cols-3 xl:grid-cols-5">
        {stages.map((s, i) => {
          const complete = s.done === s.parts
          const isNext = s === next
          const before = stages[i - 1]
          const tone = complete ? 'bg-emerald-500/20 text-emerald-300' : s.running ? 'lab-pulse bg-brand text-white'
            : isNext ? 'bg-brand/40 text-white' : s.optional ? 'border border-dashed border-white/15 text-gray-500' : 'bg-white/5 text-gray-400'
          const avatarWritten = s.key === 'avatar' && !complete && !!runs?.[0] && runs[0].done.length === STEPS.length
          const state = s.running ? 'Writing…' : complete ? (s.key === 'avatar' ? '⭐ Primary saved' : 'Done')
            : avatarWritten ? 'Written · save it'
            : s.done > 0 ? `${s.done} of ${s.parts} done` : isNext ? 'Next' : s.optional ? 'Use when needed'
            : before && before.done < before.parts ? `After ${before.no} ${before.label}` : 'Not started'
          return (
            <li key={s.key} className="min-w-0">
              <button type="button" onClick={() => onOpen(s.key)} aria-current={tab === s.key ? 'step' : undefined}
                      className={`flex h-full w-full items-center gap-3 rounded-xl border p-3 text-left transition ${tab === s.key ? 'border-brand-glow/60 bg-brand/10' : s.optional ? 'border-dashed border-white/10 hover:border-white/25 hover:bg-white/5' : 'border-white/10 hover:border-white/25 hover:bg-white/5'}`}>
                <span className={`grid h-9 w-9 shrink-0 place-items-center rounded-full text-sm font-semibold transition-colors ${tone}`}>
                  {complete ? <Icon name="check" /> : s.no}
                </span>
                <span className="min-w-0">
                  <span className="flex items-center gap-1.5 text-sm font-medium leading-tight text-white">
                    <span className="truncate">{s.label}</span>
                    {s.optional && <span className="shrink-0 rounded-full bg-white/10 px-1.5 py-px text-[10px] font-normal uppercase tracking-wide text-gray-400">Optional</span>}
                  </span>
                  <span className="block truncate text-xs text-gray-400" title={s.hint}>{s.hint}</span>
                  <span className={`block text-[11px] ${complete ? 'text-emerald-300' : isNext ? 'text-brand-glow' : 'text-gray-500'}`}>{state}</span>
                </span>
              </button>
            </li>
          )
        })}
      </ol>
    </nav>
  )
}
