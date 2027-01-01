import { useEffect, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../../app/guards/RequireRole'
import { GlassCard } from '../../../components/ui/GlassCard'
import { apiErrorMessage } from '../../../lib/api'
import { useSession } from '../../../stores/session'
import { Icon } from '../../studio/icons'
import { toast } from '../../../components/ui/Toaster'
import { draftCoreOffer, getAvatarOs, handOff, saveCoreOffer, skipCoreOffer, useOsWork, type Handoff } from './osApi'
import { QuickOfferForm } from './QuickOfferForm'
import { StartPanel, type Picked } from './StartPanel'
import { isOptional, nextAfter, STEP_META, TAB_STEPS, TABS, type LabTab, type OsTab as OsTabKey, type Target } from './steps'
import { WorkView } from './WorkView'
import type { Asset, AvatarOsOverview, AvatarOsSavedAvatar, AvatarOsStepKey, AvatarOsStepOverview, AvatarOsWorkDetail, AvatarOsWorkSummary } from '../../../lib/types'

/** One stage of the journey (2 to 5): its steps in order, each fed by the ones before, with a way on to the next. */
export function OsTab({ companyId, tab, onGo }: { companyId: number; tab: OsTabKey; onGo: (tab: LabTab) => void }) {
  const q = useQuery<AvatarOsOverview>({
    queryKey: ['avatar-os', companyId],
    queryFn: () => getAvatarOs(companyId),
    // Keep the steps current while something is being written.
    refetchInterval: (query) => (query.state.data?.steps.some((s) => s.works.some((w) => w.status === 'RUNNING')) ? 3000 : false),
  })
  const [picked, setPicked] = useState<{ step: AvatarOsStepKey; value: Picked } | null>(null)
  const [params, setParams] = useSearchParams()
  const focus = params.get('step')
  const loaded = !!q.data

  // "Continue" from another stage lands on its card.
  useEffect(() => {
    if (!loaded || !focus) return
    const t = setTimeout(() => document.getElementById(focus)?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 80)
    return () => clearTimeout(t)
  }, [loaded, focus, tab])

  if (q.isLoading) return <GlassCard><p className="text-sm text-gray-400">Loading…</p></GlassCard>
  if (q.isError || !q.data) return <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(q.error, 'Could not load Avatar OS')}</p></GlassCard>
  const overview = q.data
  const byStep = (key: AvatarOsStepKey) => overview.steps.find((s) => s.step === key) as AvatarOsStepOverview
  const steps = TAB_STEPS[tab]
  const stage = TABS.find((t) => t.key === tab)
  // The saved avatar the steps build on: the one chosen in the URL, else the primary one.
  const asked = Number(params.get('avatar'))
  const chosen = overview.savedAvatars.find((a) => a.runId === asked) ?? overview.savedAvatars.find((a) => a.primary) ?? null
  const avatarRunId = chosen && !chosen.primary ? chosen.runId : undefined
  const chooseAvatar = (runId: number) => setParams((p) => {
    const primary = overview.savedAvatars.find((a) => a.primary)
    if (primary?.runId === runId) p.delete('avatar'); else p.set('avatar', String(runId))
    return p
  }, { replace: true })

  const goTo = (target: Target) => {
    if (target.tab === tab) {
      document.getElementById(target.id)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
      return
    }
    setParams((p) => { p.set('tab', target.tab); p.set('step', target.id); p.delete('work'); return p })
  }
  const pick = (target: 'LEAD_MAGNET' | 'STORY_TIME', value: Picked) => {
    setPicked({ step: target, value })
    if (!steps.includes(target)) setParams((p) => { p.set('tab', target === 'LEAD_MAGNET' ? 'leads' : 'stories'); p.delete('step'); return p })
    setTimeout(() => document.getElementById(`os-${target}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' }), 50)
  }

  return (
    <div className="space-y-6">
      {!overview.avatarSaved && (
        <div className="rounded-xl border border-amber-300/30 bg-amber-400/10 px-4 py-3 text-sm text-amber-100">
          This customer has no saved avatar yet. Every step builds on it, so{' '}
          <button type="button" className="underline" onClick={() => onGo('avatar')}>start with 1 Avatar</button> for the best results.
        </div>
      )}
      <div className="flex flex-wrap items-end gap-3">
        <div className="min-w-0 flex-1">
          <h2 className="flex items-center gap-2 text-lg font-semibold text-white">
            {stage?.no} · {stage?.label}
            {stage?.optional && <span className="rounded-full bg-white/10 px-2 py-0.5 text-[11px] font-normal uppercase tracking-wide text-gray-400">Optional</span>}
          </h2>
          <p className="text-xs text-gray-400">
            {stage?.hint}. {stage?.optional
              ? 'Optional: use it when this customer needs it. It builds on the avatar and offer, and nothing else waits for it.'
              : 'Each step reads the results before it; finish one and continue to the next.'}
          </p>
        </div>
        {overview.savedAvatars.length > 1 && chosen && (
          <label className="flex items-center gap-2 text-xs text-gray-400">
            Building on
            <select className="input h-8 w-56 py-0 text-xs" aria-label="Avatar the steps build on" value={chosen.runId}
                    onChange={(e) => chooseAvatar(Number(e.target.value))}>
              {overview.savedAvatars.map((a) => (
                <option key={a.runId} value={a.runId}>{a.primary ? '⭐ ' : ''}{avatarLabel(a)}{a.primary ? ' (primary)' : ''}</option>
              ))}
            </select>
          </label>
        )}
      </div>
      {avatarRunId !== undefined && chosen && (
        <p className="-mt-3 text-xs text-amber-200">
          New runs here build on {avatarLabel(chosen)}, not the primary avatar. The customer profile keeps the primary one.
        </p>
      )}
      <StepStrip overview={overview} tab={tab} onJump={goTo} />
      {tab === 'offer' && <OfferCard companyId={companyId} saved={overview.offerDetails ?? ''} skipped={overview.offerSkipped} website={overview.website} onContinue={() => goTo(nextAfter('os-offer') as Target)} />}
      {steps.map((key) => (
        <StepCard key={key} companyId={companyId} step={byStep(key)} overview={overview} onContinue={goTo} avatar={chosen} avatarRunId={avatarRunId}
                  picked={picked?.step === key ? picked.value : null} onClearPicked={() => setPicked(null)} onPick={pick} />
      ))}
      {tab === 'leads' && <HandoffCard companyId={companyId} leadMagnets={byStep('LEAD_MAGNET')} onContinue={() => goTo(nextAfter('os-handoff') as Target)} />}
    </div>
  )
}

const avatarLabel = (a: AvatarOsSavedAvatar) => (a.name ? `${a.name} · ${a.title}` : a.title)

const finished = (s: AvatarOsStepOverview) => s.works.some((w) => w.inUse || (w.status === 'READY' && w.hasOutput))

/** The stage's steps as numbered cards in order, like an avatar's own steps. */
function StepStrip({ overview, tab, onJump }: { overview: AvatarOsOverview; tab: OsTabKey; onJump: (t: Target) => void }) {
  const items: { id: string; no: string; label: string; done: boolean; running: boolean; state: string }[] = []
  if (tab === 'offer') {
    items.push({ id: 'os-offer', no: '2.1', label: 'Core offer', done: !!overview.offerDetails || overview.offerSkipped, running: false,
      state: overview.offerDetails ? 'Saved' : overview.offerSkipped ? 'Skipped · add later' : 'Not written' })
  }
  for (const key of TAB_STEPS[tab]) {
    const s = overview.steps.find((x) => x.step === key)
    if (!s) continue
    const chosen = s.works.some((w) => w.inUse)
    const running = s.works.some((w) => w.status === 'RUNNING')
    const done = finished(s)
    items.push({ id: `os-${key}`, no: STEP_META[key].no, label: STEP_META[key].label, done, running,
      state: chosen ? 'In use' : running ? 'Writing…' : done ? 'Ready' : s.waitingFor.length > 0 ? `Waits for ${s.waitingFor.map((w) => STEP_META[w].no).join(', ')}` : 'Not started' })
  }
  if (tab === 'leads') items.push({ id: 'os-handoff', no: '3.3', label: 'Landing page & emails', done: false, running: false, state: 'To Approvals' })
  return (
    <nav aria-label="Steps" className={`grid gap-2 ${items.length >= 3 ? 'grid-cols-1 sm:grid-cols-3' : items.length === 2 ? 'grid-cols-1 sm:grid-cols-2' : 'grid-cols-1 sm:max-w-sm'}`}>
      {items.map((s, i) => (
        <button key={s.id} type="button" onClick={() => onJump({ tab, id: s.id, label: s.label })}
                className="flex items-center gap-3 rounded-xl border border-white/10 p-3 text-left transition hover:border-white/25 hover:bg-white/5">
          <span className={`grid h-9 w-9 shrink-0 place-items-center rounded-full text-xs font-semibold ${s.done ? 'bg-emerald-500/20 text-emerald-300' : s.running ? 'lab-pulse bg-brand text-white' : 'bg-white/5 text-gray-400'}`}>
            {s.done ? <Icon name="check" /> : s.no}
          </span>
          <span className="min-w-0">
            <span className="block text-sm font-medium leading-tight text-white">{s.no} {s.label}</span>
            <span className="block text-xs text-gray-400">{s.state}</span>
          </span>
          {i < items.length - 1 && <Icon name="right" className="ml-auto hidden h-4 w-4 text-gray-600 sm:block" />}
        </button>
      ))}
    </nav>
  )
}

/** What a step is fed: the avatar, its competitors and market language, the core offer and the earlier steps. */
function FedBy({ step, overview, avatar }: { step: AvatarOsStepOverview; overview: AvatarOsOverview; avatar: AvatarOsSavedAvatar | null }) {
  const source = avatar ?? overview.avatar
  const chips: { label: string; ok: boolean; title?: string }[] = [
    { label: avatar && !avatar.primary ? `Avatar: ${avatarLabel(avatar)}` : 'Avatar', ok: overview.avatarSaved || !!source, title: source ? source.title : undefined },
  ]
  if (step.step !== 'REFERRAL_PARTNERS') chips.push({ label: 'Market language', ok: !!source?.marketLanguage })
  if (step.step === 'POSITIONING') {
    const names = source?.competitors ?? []
    chips.push({ label: names.length ? `Competitors: ${names.join(', ')}` : 'Competitors', ok: names.length > 0 })
  }
  chips.push({ label: overview.offerSkipped ? 'Core offer (skipped)' : 'Core offer', ok: !!overview.offerDetails })
  for (const r of step.reads) chips.push({ label: `${STEP_META[r].no} ${STEP_META[r].label}`, ok: !step.waitingFor.includes(r) })
  return (
    <div className="mt-2 flex flex-wrap items-center gap-1.5 text-[11px]">
      <span className="text-gray-500">Fed by:</span>
      {chips.map((c) => (
        <span key={c.label} title={c.title ?? (c.ok ? undefined : 'Not ready yet: the step runs without it')}
              className={`inline-flex items-center gap-1 rounded-full border px-2 py-0.5 ${c.ok ? 'border-emerald-400/30 text-emerald-200' : 'border-white/10 text-gray-500'}`}>
          {c.ok ? <Icon name="check" className="h-3 w-3" /> : <span aria-hidden="true">○</span>}
          {c.label}{!c.ok && ' (not yet)'}
        </span>
      ))}
    </div>
  )
}

function StepCard({ companyId, step, overview, picked, onClearPicked, onPick, onContinue, avatar, avatarRunId }: {
  companyId: number
  step: AvatarOsStepOverview
  overview: AvatarOsOverview
  avatar: AvatarOsSavedAvatar | null
  /** A saved avatar other than the primary one, for new runs to build on. */
  avatarRunId: number | undefined
  onContinue: (t: Target) => void
  picked: Picked | null
  onClearPicked: () => void
  onPick: (target: 'LEAD_MAGNET' | 'STORY_TIME', value: Picked) => void
}) {
  const qc = useQueryClient()
  const meta = STEP_META[step.step]
  const [params, setParams] = useSearchParams()
  const fromUrl = Number(params.get('work'))
  const [selected, setSelected] = useState<number | null>(step.works.some((w) => w.id === fromUrl) ? fromUrl : null)
  const [starting, setStarting] = useState(false)
  const card = useRef<HTMLDivElement>(null)
  const openId = selected && step.works.some((w) => w.id === selected) ? selected : step.works[0]?.id ?? null
  const showStart = starting || step.works.length === 0 || picked !== null
  const openWork = step.works.find((w) => w.id === openId)
  const next = nextAfter(`os-${step.step}`)
  const openStatus = openWork?.status
  // When the overview sees a run finish first, refresh the open run too, so its result and the Next bar show together.
  useEffect(() => {
    if (openId && openStatus && openStatus !== 'RUNNING') qc.invalidateQueries({ queryKey: ['avatar-os-work', openId] })
  }, [openId, openStatus, qc])

  useEffect(() => { if (picked) setStarting(true) }, [picked])

  const open = (id: number) => {
    setSelected(id)
    setStarting(false)
    setParams((p) => { p.set('work', String(id)); return p }, { replace: true })
  }
  const started = (d: AvatarOsWorkDetail) => {
    qc.setQueryData(['avatar-os-work', d.work.id], d)
    qc.invalidateQueries({ queryKey: ['avatar-os', companyId] })
    onClearPicked()
    open(d.work.id)
  }

  return (
    <div id={`os-${step.step}`} ref={card} className="scroll-mt-4">
      <GlassCard>
        <div className="mb-3 flex flex-wrap items-start justify-between gap-3">
          <div className="min-w-0">
            <h3 className="font-semibold text-white"><span className="mr-2 text-xs text-brand-glow">{meta.no}</span>{meta.label}</h3>
            <p className="mt-1 max-w-2xl text-xs text-gray-400">{meta.hint}</p>
            <p className="mt-0.5 text-[11px] text-gray-500">{meta.needs}</p>
            <FedBy step={step} overview={overview} avatar={avatar} />
          </div>
          {step.works.length > 0 && !showStart && (
            <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
              <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" onClick={() => setStarting(true)}>
                <Icon name="sparkles" /> New run
              </button>
            </RequireRole>
          )}
        </div>

        {step.works.length > 1 && (
          <div className="mb-3 flex gap-2 overflow-x-auto pb-1" role="tablist" aria-label={`${meta.label} runs`}>
            {step.works.map((w) => (
              <button key={w.id} type="button" role="tab" aria-selected={w.id === openId && !showStart} onClick={() => open(w.id)}
                      className={`shrink-0 rounded-lg border px-3 py-1.5 text-left text-xs ${w.id === openId && !showStart ? 'border-brand-glow/60 bg-brand/10 text-white' : 'border-white/10 text-gray-300 hover:border-white/25'}`}>
                <span className="block max-w-[12rem] truncate">{w.title}</span>
                {w.avatarRunId !== null && (
                  <span className="block max-w-[12rem] truncate text-[10px] text-amber-200">
                    on {(() => { const a = overview.savedAvatars.find((x) => x.runId === w.avatarRunId); return a ? avatarLabel(a) : 'another avatar' })()}
                  </span>
                )}
                <span className="block text-[10px] text-gray-500">
                  {w.inUse ? <span className="text-emerald-300">In use</span> : w.status === 'RUNNING' ? 'Writing…' : w.status === 'FAILED' ? 'Stopped' : new Date(w.createdAt).toLocaleDateString()}
                </span>
              </button>
            ))}
          </div>
        )}

        {showStart ? (
          <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={<p className="text-sm text-gray-400">Not started yet.</p>}>
            <StartPanel companyId={companyId} step={step.step} picked={picked} onStarted={started} avatarRunId={avatarRunId}
                        onClearPicked={() => { onClearPicked(); if (step.works.length > 0) setStarting(false) }} />
            {step.works.length > 0 && !picked && (
              <button type="button" className="btn-ghost mt-2 h-8 px-3 py-0 text-xs" onClick={() => setStarting(false)}>Cancel</button>
            )}
          </RequireRole>
        ) : openId && (
          <WorkView key={openId} workId={openId} companyId={companyId} onPick={onPick}
                    onDeleted={() => { setSelected(null); setParams((p) => { p.delete('work'); return p }, { replace: true }) }} />
        )}
        {!showStart && openWork && openWork.status === 'READY' && openWork.hasOutput && next && (
          <ContinueBar companyId={companyId} work={openWork} next={next} onContinue={onContinue}
                       hint={step.step === 'LEAD_MAGNET_IDEAS' ? 'Pick an idea above to write it, or continue and describe your own.'
                         : step.step === 'STORY_MINER' ? 'Use a story above in Story Time, or continue and paste your own.' : undefined} />
        )}
      </GlassCard>
    </div>
  )
}

/** Under a finished result: carry it on to the next step, choosing it first if it isn't chosen yet. */
function ContinueBar({ companyId, work, next, hint, onContinue }: {
  companyId: number
  work: AvatarOsWorkSummary
  next: Target
  hint?: string
  onContinue: (t: Target) => void
}) {
  const qc = useQueryClient()
  const [error, setError] = useState<string | null>(null)
  // Leaving a required stage for an optional one: say so, rather than make it look like the next required step.
  const stage = (Object.keys(TAB_STEPS) as OsTabKey[]).find((t) => TAB_STEPS[t].includes(work.step))
  const intoOptional = isOptional(next.tab) && next.tab !== stage
  const label = intoOptional ? `Optional: ${next.label}` : `Next: ${next.label}`
  const use = useMutation({
    mutationFn: () => useOsWork(work.id),
    onSuccess: (d) => {
      qc.setQueryData(['avatar-os-work', d.work.id], d)
      qc.invalidateQueries({ queryKey: ['avatar-os', companyId] })
      qc.invalidateQueries({ queryKey: ['customers', companyId] })
      if (!intoOptional) onContinue(next)
    },
    onError: (err) => setError(apiErrorMessage(err, 'Could not use this result')),
  })
  return (
    <div className="mt-5 flex flex-wrap items-center gap-3 rounded-xl border border-brand-glow/30 bg-brand/10 p-3">
      <div className="min-w-0 flex-1">
        <p className="text-sm text-white">{label}</p>
        <p className="text-xs text-gray-400">
          {hint ?? (intoOptional
            ? (work.step !== 'BRAND_STORY' ? 'The next stage is optional: open it when this customer needs it.'
              : work.inUse ? 'This result is chosen. Avatar and offer are done; the next stage is optional.'
              : 'Choose this result so every AI call for the customer gets it. The next stage is optional.')
            : work.inUse ? 'This result is chosen; the next step reads it.' : 'The next step reads the chosen result, or this one (the newest) if none is chosen.')}
        </p>
        {error && <p role="alert" className="text-xs text-red-300">{error}</p>}
      </div>
      {!work.inUse && (
        <RequireRole allow={['OWNER', 'ADMIN']}>
          <button type="button" className="btn-primary h-9" disabled={use.isPending} onClick={() => { setError(null); use.mutate() }}>
            <Icon name="check" /> {use.isPending ? 'Saving…' : intoOptional ? 'Use for this customer' : 'Use & continue'}
          </button>
        </RequireRole>
      )}
      <button type="button" className={work.inUse && !intoOptional ? 'btn-primary h-9' : 'btn-ghost h-9'} onClick={() => onContinue(next)}>
        {intoOptional ? 'Open' : 'Continue'} <Icon name="right" />
      </button>
    </div>
  )
}

/**
 * Step 2.1, the core offer in full: every AI call for the customer gets it. When none is saved, it's drafted from the
 * customer's website for the owner to check and save; nothing is saved without them.
 */
function OfferCard({ companyId, saved, skipped, website, onContinue }: {
  companyId: number; saved: string; skipped: boolean; website: string | null; onContinue: () => void
}) {
  const qc = useQueryClient()
  const roles = useSession((s) => s.user?.roles)
  const canWrite = !!roles?.some((r) => r === 'OWNER' || r === 'ADMIN')
  const [text, setText] = useState(saved)
  const [note, setNote] = useState<string | null>(null)
  const [drafted, setDrafted] = useState<{ source: string; note: string | null } | null>(null)
  const [draftError, setDraftError] = useState<string | null>(null)
  // Another way in when the website can't be read: paste its text, or a quick one-line-each offer.
  const [mode, setMode] = useState<'paste' | 'quick' | null>(null)
  const pasteOpen = mode === 'paste'
  const [pasted, setPasted] = useState('')
  const [shownFor, setShownFor] = useState(saved)
  if (shownFor !== saved) { setShownFor(saved); setText(saved) }
  const save = useMutation({
    mutationFn: (value?: string) => saveCoreOffer(companyId, value ?? text),
    onSuccess: (o) => {
      qc.setQueryData(['avatar-os', companyId], o); setDrafted(null); setDraftError(null); setMode(null)
      setNote('Saved. Every AI call for this customer now gets it.')
    },
    onError: (err) => setNote(apiErrorMessage(err, 'Could not save the offer')),
  })
  const skip = useMutation({
    mutationFn: (value: boolean) => skipCoreOffer(companyId, value),
    onSuccess: (o, value) => {
      qc.setQueryData(['avatar-os', companyId], o); setMode(null); setNote(null)
      if (value) {
        toast('Core offer skipped for now. AI drafts won\'t know the price, guarantee or what\'s included until you add it.', 'info')
        onContinue()
      }
    },
    onError: (err) => setNote(apiErrorMessage(err, 'Could not skip the offer')),
  })
  const draft = useMutation({
    mutationFn: (pageText?: string) => draftCoreOffer(companyId, pageText),
    onSuccess: (d) => {
      setText(d.text); setDrafted({ source: d.source, note: d.note }); setNote(null); setDraftError(null)
      // Leave the quick offer open if the owner started it while the website was being read.
      setMode((m) => (m === 'quick' ? m : null))
    },
    onError: (err, pageText) => {
      setDraftError(apiErrorMessage(err, 'Could not draft the offer from the website')); setDrafted(null)
      if (!pageText) toast(`${host(website)} couldn't be read automatically. Paste the website's text, fill in a quick offer, or skip this step for now.`, 'warn')
    },
  })
  const redraft = (pageText?: string) => {
    if (!text.trim() || text === saved || window.confirm('Replace what is in the box with a new draft?')) draft.mutate(pageText)
  }
  // Draft it once on its own when nothing is saved yet, so the owner only has to check it. Started a tick after
  // mounting: React's development double mount would otherwise detach the card from the request, leaving it
  // "Drafting…" after the answer came back.
  const tried = useRef(false)
  const startDraft = draft.mutate
  useEffect(() => {
    if (tried.current || saved || skipped || !website || !canWrite) return
    const timer = setTimeout(() => { tried.current = true; startDraft(undefined) }, 0)
    return () => clearTimeout(timer)
  }, [saved, skipped, website, canWrite, startDraft])
  // For a business with nothing packaged to sell (an estate agent, say): saved as the offer, so every AI draft is told.
  const noSetOffer = () => {
    setText(NO_SET_OFFER)
    save.mutate(NO_SET_OFFER, {
      onSuccess: () => { toast('Saved as "no set offer or price": AI drafts won\'t quote prices or special offers.', 'ok'); onContinue() },
    })
  }

  return (
    <div id="os-offer" className="scroll-mt-4">
      <GlassCard>
        <h3 className="font-semibold text-white"><span className="mr-2 text-xs text-brand-glow">2.1</span>Core offer</h3>
        <p className="mt-1 max-w-2xl text-xs text-gray-400">
          The offer in full: what it is, who it's for, price, what's included, the guarantee and any proof. It's drafted from the
          customer's website; check it, fill in anything marked (to confirm) and save. Every step and every AI call for this customer reads it.
        </p>
        <RequireRole allow={['OWNER', 'ADMIN']} fallback={<p className="mt-3 whitespace-pre-wrap text-sm text-gray-300">{saved || 'Not written yet.'}</p>}>
          {draft.isPending ? (
            <div className="mt-3 space-y-3 rounded-xl border border-white/10 p-4" aria-label="Drafting the offer from the website">
              <p className="text-xs text-gray-400">
                {draft.variables ? 'Drafting the offer from the text you pasted…' : `Reading ${website} and the pages it links to (services, pricing, terms, privacy…) and drafting the offer…`}
              </p>
              {[70, 92, 55, 80].map((w) => <div key={w} className="lab-shimmer h-3.5 rounded" style={{ width: `${w}%` }} />)}
            </div>
          ) : (
            <textarea className="input mt-3 min-h-[180px]" value={text} maxLength={10_000} aria-label="Core offer"
                      placeholder="e.g. 12-week coaching programme, $900. Three sessions a week, a meal plan and weekly check-ins. Money back in 30 days. 200+ members since 2019."
                      onChange={(e) => { setText(e.target.value); setNote(null) }} />
          )}
          {drafted && !draft.isPending && (
            <p className="mt-2 rounded-lg bg-amber-500/10 px-3 py-2 text-xs text-amber-100">
              Drafted from {drafted.source}{drafted.note && drafted.source !== 'pasted text' ? ` (${drafted.note})` : ''}.
              {' '}Not saved yet: check it, fill in anything marked (to confirm), then save.
            </p>
          )}
          {skipped && !saved && (
            <div className="mt-2 flex flex-wrap items-center gap-3 rounded-lg border border-white/10 bg-white/5 px-3 py-2 text-xs text-gray-300">
              <p className="min-w-0 flex-1">
                Skipped for now. AI drafts for this customer won't know the price, guarantee or what's included until you add the offer.
              </p>
              {mode !== 'quick' && <button type="button" className="underline" onClick={() => setMode('quick')}>Quick offer</button>}
              <button type="button" className="underline" disabled={save.isPending} onClick={noSetOffer}>No set offer or price</button>
              <button type="button" className="underline" disabled={skip.isPending} onClick={() => skip.mutate(false)}>Undo skip</button>
            </div>
          )}
          {draftError && !draft.isPending && (
            <div role="alert" className="mt-2 rounded-lg border border-amber-400/40 bg-amber-500/10 px-3 py-2 text-xs text-amber-100">
              <p>{draftError}</p>
              <div className="mt-1 flex flex-wrap gap-x-4 gap-y-1">
                {mode !== 'paste' && <button type="button" className="underline" onClick={() => setMode('paste')}>Paste the website's text</button>}
                {mode !== 'quick' && <button type="button" className="underline" onClick={() => setMode('quick')}>Fill in a quick offer</button>}
                {!saved && <button type="button" className="underline" disabled={save.isPending} onClick={noSetOffer}>No set offer or price</button>}
                {!saved && !skipped && (
                  <button type="button" className="underline" disabled={skip.isPending} onClick={() => skip.mutate(true)}>Skip for now</button>
                )}
              </div>
            </div>
          )}
          {mode === 'quick' && (
            <QuickOfferForm saving={save.isPending} onCancel={() => setMode(null)}
                            onSave={(value) => { setText(value); save.mutate(value) }} />
          )}
          {pasteOpen && (
            <div className="mt-3 rounded-xl border border-white/10 p-3">
              <label htmlFor="offer-paste" className="text-xs text-gray-300">
                Open the site in your browser, select all on each page that matters (home, services, pricing, terms, privacy), copy and paste here.
              </label>
              <textarea id="offer-paste" className="input mt-2 min-h-[140px]" value={pasted} maxLength={60_000}
                        onChange={(e) => setPasted(e.target.value)} placeholder="Paste the website's text here" />
              <div className="mt-2 flex flex-wrap items-center gap-3">
                <button type="button" className="btn-primary h-9" disabled={draft.isPending || pasted.trim().length < 50} onClick={() => redraft(pasted.trim())}>
                  <Icon name="sparkles" /> Draft from this text
                </button>
                <button type="button" className="btn-ghost h-9" onClick={() => setMode(null)}>Cancel</button>
                <span className="text-xs text-gray-500">{pasted.length.toLocaleString()} / 60,000</span>
              </div>
            </div>
          )}
          <div className="mt-2 flex flex-wrap items-center gap-3">
            <button type="button" className="btn-primary h-9" disabled={save.isPending || draft.isPending || !text.trim() || text === saved} onClick={() => save.mutate(undefined)}>
              {save.isPending ? 'Saving…' : 'Save offer'}
            </button>
            {website ? (
              <button type="button" className="btn-ghost h-9" disabled={draft.isPending || save.isPending}
                      onClick={() => redraft()}>
                <Icon name="sparkles" /> {draft.isPending ? 'Drafting…' : saved || text.trim() ? 'Draft again from website' : 'Draft from website'}
              </button>
            ) : (
              <span className="text-xs text-gray-400">
                No website on file: <Link className="underline" to={`/customers/${companyId}`}>add it on the customer page</Link> to have the offer drafted.
              </span>
            )}
            {!pasteOpen && (
              <button type="button" className="text-xs text-gray-400 underline" onClick={() => setMode('paste')}>
                Paste text instead
              </button>
            )}
            {mode !== 'quick' && (
              <button type="button" className="text-xs text-gray-400 underline" onClick={() => setMode('quick')}>
                Quick offer
              </button>
            )}
            {!saved && (
              <button type="button" className="text-xs text-gray-400 underline" disabled={save.isPending} onClick={noSetOffer}>
                No set offer or price
              </button>
            )}
            {!saved && !skipped && (
              <button type="button" className="text-xs text-gray-400 underline" disabled={skip.isPending} onClick={() => skip.mutate(true)}>
                Skip for now
              </button>
            )}
            <span className="text-xs text-gray-500">{text.length.toLocaleString()} / 10,000</span>
            {note && <span role="status" className="text-xs text-gray-300">{note}</span>}
          </div>
        </RequireRole>
        {(saved || skipped) && (
          <div className="mt-4 flex flex-wrap items-center gap-3 rounded-xl border border-brand-glow/30 bg-brand/10 p-3">
            <p className="min-w-0 flex-1 text-sm text-white">
              {saved ? 'Next: 2.2 Positioning, from the avatar\'s competitors and this offer.' : 'Next: 2.2 Positioning, from the avatar and its competitors (no offer yet).'}
            </p>
            <button type="button" className="btn-primary h-9" onClick={onContinue}>Continue <Icon name="right" /></button>
          </div>
        )}
      </GlassCard>
    </div>
  )
}

/** Saved as the core offer for a business that quotes per client, so AI drafts don't invent prices or deals. */
const NO_SET_OFFER = [
  'No set offer: this business has no packaged offer, published price or special deal; each client gets their own quote.',
  'Price: agreed with each client. Don\'t quote prices, discounts or special offers.',
  'Guarantee: none stated. Don\'t promise one.',
].join('\n')

/** The site's name for messages ("www.example.com"), or the address as given. */
function host(website: string | null): string {
  if (!website) return 'The website'
  try {
    return new URL(/^https?:\/\//i.test(website) ? website : `https://${website}`).hostname
  } catch {
    return website
  }
}

const HANDOFFS: { kind: Handoff; label: string; type: string }[] = [
  { kind: 'to-ebook', label: 'Send to Approvals as eBook', type: 'EBOOK' },
  { kind: 'to-landing-page', label: 'Write landing page', type: 'LANDING_PAGE' },
  { kind: 'to-emails', label: 'Write engagement emails', type: 'EMAIL_SEQUENCE' },
]

/** Step 3.3: a finished lead magnet becomes an eBook, a landing page and an email sequence, each waiting in Approvals. */
function HandoffCard({ companyId, leadMagnets, onContinue }: { companyId: number; leadMagnets: AvatarOsStepOverview; onContinue: () => void }) {
  const ready = leadMagnets.works.filter((w) => w.status === 'READY' && w.hasOutput)
  const [chosen, setChosen] = useState<number | null>(null)
  const [notes, setNotes] = useState('')
  const [done, setDone] = useState<Asset[]>([])
  const [error, setError] = useState<string | null>(null)
  const workId = chosen && ready.some((w) => w.id === chosen) ? chosen : (ready.find((w) => w.inUse) ?? ready[0])?.id
  const go = useMutation({
    mutationFn: (kind: Handoff) => handOff(workId as number, kind, notes.trim() || undefined),
    onSuccess: (a) => { setDone((d) => [a, ...d]); setError(null) },
    onError: (err) => setError(apiErrorMessage(err, 'Could not write the draft')),
  })
  return (
    <div id="os-handoff" className="scroll-mt-4">
      <GlassCard>
        <h3 className="font-semibold text-white"><span className="mr-2 text-xs text-brand-glow">3.3</span>Landing page &amp; engagement emails</h3>
        <p className="mt-1 max-w-2xl text-xs text-gray-400">
          Turn a finished lead magnet into drafts: an eBook (PDF once approved), a landing page where people sign up for it, and seven emails for those who do.
          They use the brand story and positioning, and wait in Approvals like every draft.
        </p>
        {ready.length === 0 ? (
          <p className="mt-3 text-sm text-gray-400">Write a lead magnet in 3.2 first.</p>
        ) : (
          <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={<p className="mt-3 text-sm text-gray-400">Strategists and owners can write these drafts.</p>}>
            <div className="mt-3 grid gap-3 md:grid-cols-2">
              <label className="block">
                <span className="mb-1 block text-xs text-gray-400">Lead magnet</span>
                <select className="input" value={workId ?? ''} onChange={(e) => setChosen(Number(e.target.value))} aria-label="Lead magnet">
                  {ready.map((w) => <option key={w.id} value={w.id}>{w.title}{w.inUse ? ' (in use)' : ''}</option>)}
                </select>
              </label>
              <label className="block">
                <span className="mb-1 block text-xs text-gray-400">Sales page or offer notes for the emails (optional)</span>
                <textarea className="input min-h-[42px]" value={notes} maxLength={10_000} onChange={(e) => setNotes(e.target.value)} />
              </label>
            </div>
            <div className="mt-3 flex flex-wrap gap-2">
              {HANDOFFS.map((h) => (
                <button key={h.kind} type="button" className="btn-ghost h-9" disabled={go.isPending || !workId} onClick={() => go.mutate(h.kind)}>
                  {go.isPending && go.variables === h.kind ? 'Writing…' : h.label}
                </button>
              ))}
            </div>
            {error && <p role="alert" className="mt-2 text-sm text-red-300">{error}</p>}
            {done.length > 0 && (
              <ul className="mt-3 space-y-1 text-sm">
                {done.map((a) => (
                  <li key={a.id} className="text-emerald-300">
                    <Icon name="check" className="mr-1 inline h-3.5 w-3.5" />{a.title} is waiting for approval —{' '}
                    <Link className="underline" to={`/approvals?companyId=${companyId}&type=${a.type}`}>open in Approvals</Link>
                  </li>
                ))}
              </ul>
            )}
          </RequireRole>
        )}
        <div className="mt-4 flex flex-wrap items-center gap-3 rounded-xl border border-white/10 p-3">
          <p className="min-w-0 flex-1 text-sm text-gray-300">Optional: 4 Stories: true stories for posts and emails, in the market's words.</p>
          <button type="button" className="btn-ghost h-9" onClick={onContinue}>Open <Icon name="right" /></button>
        </div>
      </GlassCard>
    </div>
  )
}
