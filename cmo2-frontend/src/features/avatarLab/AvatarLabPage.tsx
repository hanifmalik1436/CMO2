import { useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../app/guards/RequireRole'
import { GlassCard, PageHeader } from '../../components/ui/GlassCard'
import { apiErrorMessage } from '../../lib/api'
import { listCompanies } from '../companies/companiesApi'
import { CustomerOptions, WorkingOn, useCustomerChoice } from '../customers/CustomerPicker'
import { Icon } from '../studio/icons'
import { combineAvatarRuns, listAvatarRuns, STEPS } from './avatarLabApi'
import { OsTab } from './os/OsTab'
import { tabFromParam, type LabTab, type OsTab as OsTabKey } from './os/steps'
import { Journey } from './Journey'
import { RunView } from './RunView'
import { StartForm } from './StartForm'
import type { AvatarRunDetail, AvatarRunSummary, Company } from '../../lib/types'

const MIN_SOURCES = 2
const MAX_SOURCES = 5

/**
 * Avatar Lab: turn reviews into a customer avatar, try as many versions as you like, and save the
 * best one to the customer's profile. The customer and attempt live in the URL.
 */
export default function AvatarLabPage() {
  const qc = useQueryClient()
  const [params, setParams] = useSearchParams()
  const companies = useQuery<Company[]>({ queryKey: ['companies'], queryFn: listCompanies })
  const active = (companies.data ?? []).filter((c) => c.status === 'ACTIVE')
  const company = useCustomerChoice(active, Number(params.get('companyId')) || null)
  const companyId = company?.id
  const runs = useQuery<AvatarRunSummary[]>({
    queryKey: ['avatar-runs', companyId], queryFn: () => listAvatarRuns(companyId as number), enabled: companyId !== undefined,
  })
  const asked = params.get('run')
  const runId = asked === 'new' ? null : Number(asked) || runs.data?.[0]?.id || null
  const open = (run: number | 'new') => setParams({ companyId: String(companyId), run: String(run) })
  const [combining, setCombining] = useState(false)
  const [moreOpen, setMoreOpen] = useState(false)
  const [picked, setPicked] = useState<number[]>([])
  const [masterName, setMasterName] = useState('')
  const [combineError, setCombineError] = useState<string | null>(null)
  const [shownFor, setShownFor] = useState(companyId)
  const stopCombining = () => { setCombining(false); setPicked([]); setMasterName(''); setCombineError(null) }
  if (shownFor !== companyId) {
    // A selection belongs to one customer.
    setShownFor(companyId)
    stopCombining()
  }
  const combine = useMutation({
    mutationFn: () => combineAvatarRuns(companyId as number, { title: masterName.trim() || undefined, runIds: picked }),
    onSuccess: (d: AvatarRunDetail) => {
      qc.setQueryData(['avatar-run', d.run.id], d)
      qc.invalidateQueries({ queryKey: ['avatar-runs', d.companyId] })
      stopCombining()
      open(d.run.id)
    },
    onError: (err) => setCombineError(apiErrorMessage(err, 'Could not combine these attempts')),
  })
  const toggle = (id: number) => setPicked((p) => (p.includes(id) ? p.filter((x) => x !== id) : p.length < MAX_SOURCES ? [...p, id] : p))
  const finished = (runs.data ?? []).filter((r) => r.status === 'READY').length
  const tab = tabFromParam(params.get('tab'))
  const go = (t: LabTab) => {
    setParams(t === 'avatar' ? { companyId: String(companyId) } : { companyId: String(companyId), tab: t })
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }

  return (
    <div>
      <PageHeader
        title="Avatar Lab"
        subtitle="Five stages, in order: competitors' reviews become a customer avatar, and each stage builds on the one before. Nothing reaches customers until you approve it."
        action={company && (
          <label className="flex items-center gap-2 text-xs text-gray-400">
            <span className="hidden sm:inline">Customer</span>
            <select className="input h-9 w-40 py-0 sm:w-56" aria-label="Customer" value={company.id} onChange={(e) => setParams(tab === 'avatar' ? { companyId: e.target.value } : { companyId: e.target.value, tab })}>
              <CustomerOptions companies={active} />
            </select>
          </label>
        )}
      />
      <WorkingOn company={company} />
      {company && <Journey key={`journey-${company.id}`} companyId={company.id} tab={tab} runs={runs.data} onOpen={go} />}
      {company && tab !== 'avatar' && <OsTab key={`stage-${company.id}`} companyId={company.id} tab={tab as OsTabKey} onGo={go} />}
      {companies.isLoading && <GlassCard><p className="text-sm text-gray-400">Loading customers…</p></GlassCard>}
      {companies.isError && <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(companies.error, 'Could not load customers')}</p></GlassCard>}
      {companies.data && !company && <GlassCard><p className="text-sm text-gray-400">No customers yet. Enable one on the Customers page first.</p></GlassCard>}
      {company && tab === 'avatar' && runs.isLoading && <GlassCard><p className="text-sm text-gray-400">Loading attempts…</p></GlassCard>}
      {company && tab === 'avatar' && runs.isError && <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(runs.error, 'Could not load attempts')}</p></GlassCard>}

      {company && tab === 'avatar' && runs.data && (
        <div className={runs.data.length > 0 ? 'grid gap-6 xl:grid-cols-[15rem_minmax(0,1fr)]' : 'mx-auto max-w-4xl'}>
          {runs.data.length > 0 && (
            <aside className="min-w-0 xl:sticky xl:top-4 xl:max-h-[calc(100vh-2rem)] xl:self-start xl:overflow-y-auto" aria-label="Attempts">
              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
                {combining ? (
                  <div className="lab-in sticky top-0 z-10 mb-3 space-y-2 rounded-xl border border-brand-glow/40 bg-ink/95 p-3 backdrop-blur">
                    <p className="text-xs text-gray-300">
                      Choose {MIN_SOURCES} to {MAX_SOURCES} finished attempts to merge into one master avatar.
                    </p>
                    <input className="input h-8 py-0 text-xs" aria-label="Master avatar name" placeholder="Name (Master avatar)" maxLength={200}
                           value={masterName} onChange={(e) => setMasterName(e.target.value)} />
                    <div className="flex gap-2">
                      <button type="button" className="btn-primary h-8 flex-1 px-2 py-0 text-xs"
                              disabled={picked.length < MIN_SOURCES || combine.isPending} onClick={() => { setCombineError(null); combine.mutate() }}>
                        {combine.isPending ? 'Combining…' : `Combine (${picked.length})`}
                      </button>
                      <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={combine.isPending} onClick={stopCombining}>Cancel</button>
                    </div>
                    {picked.length >= MAX_SOURCES && <p className="text-[11px] text-amber-200">That's the most one master avatar can combine.</p>}
                    {combineError && <p role="alert" className="text-xs text-red-300">{combineError}</p>}
                  </div>
                ) : (
                  <div className="relative mb-3 flex gap-2">
                    <button type="button" className="btn-ghost flex-1 px-2" onClick={() => open('new')}><Icon name="sparkles" /> New avatar</button>
                    <button type="button" className="btn-ghost px-3" aria-haspopup="menu" aria-expanded={moreOpen} onClick={() => setMoreOpen((o) => !o)}>
                      More ▾
                    </button>
                    {moreOpen && (
                      <div role="menu" className="lab-in absolute right-0 top-full z-20 mt-1 w-60 rounded-xl border border-white/10 bg-ink/95 p-1 shadow-glass backdrop-blur"
                           onMouseLeave={() => setMoreOpen(false)}>
                        <button type="button" role="menuitem" className="w-full rounded-lg px-3 py-2 text-left text-sm text-gray-200 hover:bg-white/10 disabled:opacity-50"
                                disabled={finished < MIN_SOURCES} onClick={() => { setMoreOpen(false); setCombining(true) }}>
                          Combine attempts…
                          <span className="block text-xs text-gray-500">
                            {finished < MIN_SOURCES ? `Finish at least ${MIN_SOURCES} attempts first` : 'Merge 2 to 5 into a master avatar'}
                          </span>
                        </button>
                      </div>
                    )}
                  </div>
                )}
              </RequireRole>
              <ul className="flex gap-2 overflow-x-auto pb-2 xl:block xl:space-y-2 xl:overflow-visible">
                {runs.data.map((r) => (
                  <li key={r.id} className="w-56 shrink-0 xl:w-auto">
                    {combining
                      ? <Pickable run={r} checked={picked.includes(r.id)} full={picked.length >= MAX_SOURCES} onToggle={() => toggle(r.id)} />
                      : <Attempt run={r} active={r.id === runId} onOpen={() => open(r.id)} />}
                  </li>
                ))}
              </ul>
            </aside>
          )}
          {runId
            ? <RunView key={runId} runId={runId} others={runs.data.filter((r) => r.id !== runId)} onOpen={open} onDeleted={() => setParams({ companyId: String(company.id) })}
                       onContinue={() => go('offer')} />
            : (
              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={<GlassCard><p className="text-sm text-gray-400">No avatars yet.</p></GlassCard>}>
                <StartForm key={company.id} companyId={company.id} companyName={company.name}
                           onStarted={(d) => {
                             qc.setQueryData(['avatar-run', d.run.id], d)
                             qc.invalidateQueries({ queryKey: ['avatar-runs', company.id] })
                             open(d.run.id)
                           }} />
              </RequireRole>
            )}
        </div>
      )}
    </div>
  )
}

function MasterBadge({ run }: { run: AvatarRunSummary }) {
  if (run.sourceCount === 0) return null
  return (
    <span className="mb-1 inline-flex items-center gap-1 rounded-full bg-brand/20 px-2 py-0.5 text-[10px] font-medium uppercase tracking-wide text-brand-glow">
      <Icon name="users" className="h-3 w-3" /> Master · {run.sourceCount} sources
    </span>
  )
}

/** An attempt in combine mode: only finished ones can be chosen. */
function Pickable({ run, checked, full, onToggle }: { run: AvatarRunSummary; checked: boolean; full: boolean; onToggle: () => void }) {
  const ready = run.status === 'READY'
  const disabled = !ready || (full && !checked)
  return (
    <label className={`flex w-full items-start gap-3 rounded-xl border p-3 transition ${checked ? 'border-brand-glow/70 bg-brand/15' : 'border-white/10'} ${disabled ? 'cursor-not-allowed opacity-50' : 'cursor-pointer hover:border-white/25 hover:bg-white/5'}`}>
      <input type="checkbox" className="mt-0.5 h-4 w-4 shrink-0 accent-indigo-500" checked={checked} disabled={disabled} onChange={onToggle} />
      <span className="min-w-0">
        <MasterBadge run={run} />
        <span className="block truncate text-sm font-medium text-white" title={run.title}>{run.title}</span>
        <span className="block text-xs text-gray-400">{ready ? new Date(run.createdAt).toLocaleString() : 'Not finished, so it can\'t be combined'}</span>
      </span>
    </label>
  )
}

function Attempt({ run, active, onOpen }: { run: AvatarRunSummary; active: boolean; onOpen: () => void }) {
  return (
    <button type="button" onClick={onOpen} aria-current={active ? 'true' : undefined}
            className={`w-full rounded-xl border p-3 text-left transition ${active ? 'border-brand-glow/60 bg-brand/10' : 'border-white/10 hover:border-white/25 hover:bg-white/5'}`}>
      <MasterBadge run={run} />
      <span className="block truncate text-sm font-medium text-white" title={run.title}>{run.primary && '⭐ '}{run.title}</span>
      {run.name && <span className="block truncate text-xs text-gray-300">{run.name}</span>}
      <span className="mt-0.5 block text-xs text-gray-400">
        {run.primary ? <span className={run.live ? 'text-emerald-300' : 'text-amber-200'}>{run.live ? 'Primary · in the profile' : 'Primary · profile needs updating'}</span>
          : run.saved ? <span className="text-emerald-300">Saved</span>
          : run.status === 'RUNNING' ? 'Writing…' : run.status === 'FAILED' ? <span className="text-amber-200">Stopped</span>
            : new Date(run.createdAt).toLocaleString()}
        {run.finalStale && <span className="text-amber-200"> · final avatar is older</span>}
      </span>
      <span className="mt-2 flex gap-1" aria-hidden="true">
        {STEPS.map((s) => (
          <span key={s.key} className={`h-1 flex-1 rounded-full ${run.done.includes(s.key) ? 'bg-emerald-400/80' : run.status === 'RUNNING' && run.currentStep === s.key ? 'lab-shimmer' : 'bg-white/10'}`} />
        ))}
      </span>
    </button>
  )
}
