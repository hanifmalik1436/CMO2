import { useEffect, useState } from 'react'
import { Icon } from '../studio/icons'
import { STEPS } from './avatarLabApi'
import type { AvatarRunDetail, AvatarStep } from '../../lib/types'

/** Four steps and a bar that only moves when a section is really finished. Finished steps open their section. */
export function RunProgress({ detail, selected, onSelect }: { detail: AvatarRunDetail; selected: AvatarStep; onSelect: (s: AvatarStep) => void }) {
  const { run } = detail
  const running = run.status === 'RUNNING'
  const percent = Math.round((run.done.length / STEPS.length) * 100)
  const current = STEPS.find((s) => s.key === run.currentStep)
  const status = running ? `Writing ${(current ?? STEPS[0]).label.toLowerCase()}…`
    : run.status === 'FAILED' ? `Stopped at ${(current ?? STEPS[0]).label.toLowerCase()}` : 'All four sections are ready'

  return (
    <div>
      <div className="mb-2 flex items-baseline justify-between gap-3 text-xs">
        <span role="status" className={run.status === 'FAILED' ? 'text-amber-200' : 'text-gray-300'}>{status}</span>
        <span className="tabular-nums text-gray-400">{running && <><Elapsed since={detail.startedAt} /> · </>}{percent}%</span>
      </div>
      <div className="h-2 overflow-hidden rounded-full bg-white/10" role="progressbar" aria-label="Avatar progress"
           aria-valuemin={0} aria-valuemax={100} aria-valuenow={percent}>
        <div className={`lab-bar h-full rounded-full ${running ? 'running' : ''}`} style={{ width: `${running ? Math.max(percent, 4) : percent}%` }} />
      </div>
      <div className="mt-4 grid grid-cols-2 gap-2 lg:grid-cols-4">
        {STEPS.map((s) => {
          const done = run.done.includes(s.key)
          const active = !done && run.currentStep === s.key
          const tone = done ? 'bg-emerald-500/20 text-emerald-300' : active && running ? 'lab-pulse bg-brand text-white'
            : active ? 'bg-amber-500/20 text-amber-200' : 'bg-white/5 text-gray-500'
          return (
            <button key={s.key} type="button" onClick={() => onSelect(s.key)} aria-pressed={selected === s.key}
                    className={`flex items-center gap-3 rounded-xl border p-3 text-left transition ${selected === s.key ? 'border-brand-glow/60 bg-brand/10' : 'border-white/10 hover:border-white/25 hover:bg-white/5'}`}>
              <span className={`grid h-9 w-9 shrink-0 place-items-center rounded-full transition-colors ${tone}`}>
                <Icon name={done ? 'check' : s.icon} />
              </span>
              <span className="min-w-0">
                <span className="block text-sm font-medium leading-tight text-white">{s.label}</span>
                <span className="block text-xs text-gray-400">{s.hint}</span>
              </span>
            </button>
          )
        })}
      </div>
    </div>
  )
}

function Elapsed({ since }: { since: string }) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(t)
  }, [])
  const s = Math.max(0, Math.floor((now - new Date(since).getTime()) / 1000))
  return <>{Math.floor(s / 60)}:{String(s % 60).padStart(2, '0')}</>
}
