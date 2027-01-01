import { useEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../app/guards/RequireRole'
import { GlassCard } from '../../components/ui/GlassCard'
import { apiErrorMessage } from '../../lib/api'
import { getCustomerProfile } from '../customers/customersApi'
import { Icon } from '../studio/icons'
import {
  continueAvatarRun, deleteAvatarRun, editAvatarSection, getAvatarRun, makeAvatarPrimary, rerunAvatar, rewriteFinalAvatar, saveAvatar,
  sendAvatarToNotion, STEPS, unsaveAvatar, writeSamplePost,
} from './avatarLabApi'
import { AvatarSummary } from './AvatarSummary'
import { headings, RichText } from './RichText'
import { RunProgress } from './RunProgress'
import { watchRun } from './RunWatcher'
import type { AvatarRunDetail, AvatarRunSummary, AvatarStep, CustomerProfile } from '../../lib/types'

const EDITORS = ['OWNER', 'ADMIN', 'STRATEGIST'] as const
const MAX_PROFILE = 25_000

/** One attempt: its progress, each section as it arrives, and what can be done with it. */
export function RunView({ runId, others, onOpen, onDeleted, onContinue }: {
  runId: number
  others: AvatarRunSummary[]
  onOpen: (id: number) => void
  onDeleted: () => void
  /** Opens the next stage (2, Offer & position). */
  onContinue: () => void
}) {
  const qc = useQueryClient()
  const key = ['avatar-run', runId]
  const query = useQuery<AvatarRunDetail>({
    queryKey: key,
    queryFn: () => getAvatarRun(runId),
    refetchInterval: (q) => (q.state.data?.run.status === 'RUNNING' ? 2000 : false),
  })
  const [picked, setPicked] = useState<AvatarStep | null>(null)
  const [draft, setDraft] = useState<string | null>(null)
  const [compareId, setCompareId] = useState<number | null>(null)
  /** A save that puts this avatar in the profile, waiting for the owner to confirm it. */
  const [confirming, setConfirming] = useState<null | 'save' | 'primary'>(null)
  const [continueAfter, setContinueAfter] = useState(false)
  const [copied, setCopied] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const compare = useQuery<AvatarRunDetail>({
    queryKey: ['avatar-run', compareId], queryFn: () => getAvatarRun(compareId as number), enabled: compareId !== null,
  })

  const data = query.data
  const status = data?.run.status
  const finished = data?.run.done.length
  useEffect(() => {
    if (data) qc.invalidateQueries({ queryKey: ['avatar-runs', data.companyId] })
    // The attempts list follows each finished section.
  }, [status, finished, data?.companyId, qc])

  const update = (d: AvatarRunDetail) => {
    qc.setQueryData(['avatar-run', d.run.id], d)
    qc.invalidateQueries({ queryKey: ['avatar-runs', d.companyId] })
  }
  const fail = (fallback: string) => (err: unknown) => setError(apiErrorMessage(err, fallback))
  const edit = useMutation({
    mutationFn: (v: { step: AvatarStep; text: string }) => editAvatarSection(runId, v.step, v.text),
    onSuccess: (d) => { update(d); setDraft(null) }, onError: fail('Could not save the section'),
  })
  const started = (d: AvatarRunDetail) => { update(d); watchRun(d.run, d.companyId) }
  const rerun = useMutation({
    mutationFn: (from: AvatarStep) => rerunAvatar(runId, from),
    onSuccess: (d) => { started(d); onOpen(d.run.id) }, onError: fail('Could not run it again'),
  })
  const resume = useMutation({ mutationFn: () => continueAvatarRun(runId), onSuccess: started, onError: fail('Could not continue') })
  const rewrite = useMutation({
    mutationFn: () => rewriteFinalAvatar(runId),
    onSuccess: (d) => { started(d); setPicked('FINAL') }, onError: fail('Could not rewrite the final avatar'),
  })
  const sample = useMutation({ mutationFn: () => writeSamplePost(runId), onSuccess: update, onError: fail('Could not write a sample') })
  const saved = (d: AvatarRunDetail) => {
    update(d)
    qc.invalidateQueries({ queryKey: ['customers', d.companyId] })
    qc.invalidateQueries({ queryKey: ['avatar-os', d.companyId] })
    setConfirming(null)
    if (continueAfter) onContinue()
    setContinueAfter(false)
  }
  const saveFailed = (fallback: string) => (err: unknown) => { setConfirming(null); setContinueAfter(false); fail(fallback)(err) }
  const save = useMutation({ mutationFn: () => saveAvatar(runId), onSuccess: saved, onError: saveFailed('Could not save this avatar') })
  const primary = useMutation({ mutationFn: () => makeAvatarPrimary(runId), onSuccess: saved, onError: saveFailed('Could not make it primary') })
  const unsave = useMutation({
    mutationFn: () => unsaveAvatar(runId),
    onSuccess: (d) => { update(d); qc.invalidateQueries({ queryKey: ['avatar-os', d.companyId] }) },
    onError: fail('Could not take it off the saved avatars'),
  })
  const notion = useMutation({ mutationFn: () => sendAvatarToNotion(runId), onSuccess: update, onError: fail('Could not send it to Notion') })
  const remove = useMutation({
    mutationFn: () => deleteAvatarRun(runId),
    onSuccess: () => { if (data) qc.invalidateQueries({ queryKey: ['avatar-runs', data.companyId] }); onDeleted() },
    onError: fail('Could not delete'),
  })

  if (query.isLoading) return <GlassCard><p className="text-sm text-gray-400">Loading attempt…</p></GlassCard>
  if (!data) return <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(query.error, 'Could not load this attempt')}</p></GlassCard>

  const { run } = data
  const running = run.status === 'RUNNING'
  // Until the owner picks one, show the newest finished section.
  // Until the owner picks one: the newest finished step while writing, then the final avatar.
  const selected = picked ?? (running ? run.done[run.done.length - 1] ?? 'AVATAR' : data.sections.FINAL ? 'FINAL' : 'AVATAR')
  const firstMissing = STEPS.find((s) => !data.sections[s.key])?.key
  const step = STEPS.find((s) => s.key === selected) ?? STEPS[0]
  const text = data.sections[selected]
  const busy = edit.isPending || rerun.isPending || resume.isPending || save.isPending || primary.isPending || unsave.isPending
    || rewrite.isPending || remove.isPending
  // Saving writes the profile only when it becomes the primary avatar: when there is none yet.
  const becomesPrimary = !others.some((o) => o.primary)
  const saveAndMaybeContinue = (thenContinue: boolean) => act(() => {
    setContinueAfter(thenContinue)
    if (becomesPrimary) setConfirming('save')
    else save.mutate()
  })
  const toc = selected === 'FINAL' && text ? headings(text) : []
  const act = (fn: () => void) => { setError(null); fn() }
  const select = (s: AvatarStep) => {
    if (draft !== null && draft !== text && !window.confirm('Discard your changes to this section?')) return
    setPicked(s)
    setDraft(null)
  }

  return (
    <div className="lab-in min-w-0 space-y-5">
      <GlassCard>
        <div className="mb-5 flex flex-wrap items-center gap-3">
          <div className="min-w-[14rem] flex-1">
            <h2 className="break-words text-lg font-semibold text-white">
              {run.title}{run.name && <span className="font-normal text-gray-400"> · {run.name}</span>}
            </h2>
            <p className="text-xs text-gray-400">
              {new Date(run.createdAt).toLocaleString()}
              {run.primary ? <span className="ml-2 text-amber-200">⭐ Primary avatar</span> : run.saved ? <span className="ml-2 text-emerald-300">Saved</span> : null}
            </p>
            {data.competitors.length > 0 && (
              <div className="mt-2 flex flex-wrap items-center gap-1.5 text-xs">
                <span className="text-gray-400">Competitors:</span>
                {data.competitors.map((c) => (
                  <span key={c.name} title={c.note ?? c.reviewsNote ?? (c.pageRead ? 'Site read' : undefined)}
                        className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 ${c.note || c.reviewsNote ? 'border-amber-400/40 text-amber-200' : 'border-white/15 text-gray-300'}`}>
                    {c.link ? <a href={c.link} target="_blank" rel="noreferrer noopener" className="hover:text-white">{c.name}</a> : c.name}
                    {c.reviewChars > 0 && <span className="text-gray-500">· reviews</span>}
                    {c.linkedReviewChars > 0 && <span className="text-gray-500">· reviews page</span>}
                    {c.pageRead && <span className="text-gray-500">· site</span>}
                    {c.note && <span>· site not read</span>}
                    {c.reviewsNote && <span title={c.reviewsNote}>· reviews page not read</span>}
                  </span>
                ))}
              </div>
            )}
            {data.sources.length > 0 && (
              <div className="mt-2 flex flex-wrap items-center gap-1.5 text-xs">
                <span className="text-gray-400">Built from:</span>
                {data.sources.map((s) => (others.some((o) => o.id === s.id)
                  ? <button key={s.id} type="button" onClick={() => onOpen(s.id)}
                            className="rounded-full border border-brand-glow/40 bg-brand/10 px-2.5 py-0.5 text-brand-glow hover:border-brand-glow hover:text-white">{s.title}</button>
                  : <span key={s.id} title="This attempt was deleted; the master avatar keeps its own copy"
                          className="rounded-full border border-white/10 px-2.5 py-0.5 text-gray-500">{s.title}</span>))}
              </div>
            )}
          </div>
          {run.status === 'READY' && (
            <div className="flex flex-wrap items-center gap-2">
              <RequireRole allow={['OWNER', 'ADMIN']} fallback={!run.saved ? <span className="text-xs text-gray-400">The owner or an admin saves avatars.</span> : null}>
                {!run.saved && (
                  <>
                    <button type="button" className="btn-primary" disabled={busy || draft !== null} title={draft !== null ? 'Finish editing first' : undefined}
                            onClick={() => saveAndMaybeContinue(true)}>
                      {save.isPending ? 'Saving…' : <>Save &amp; continue <Icon name="right" /></>}
                    </button>
                    <button type="button" className="btn-ghost" disabled={busy || draft !== null} onClick={() => saveAndMaybeContinue(false)}
                            title={becomesPrimary ? 'Saves it as the primary avatar, the one in the profile' : 'Keeps it among the saved avatars; the primary one stays'}>
                      Save only
                    </button>
                  </>
                )}
                {run.saved && !run.primary && (
                  <>
                    <button type="button" className="btn-ghost" disabled={busy || draft !== null} onClick={() => act(() => setConfirming('primary'))}>⭐ Make primary</button>
                    <button type="button" className="btn-ghost text-xs" disabled={busy} onClick={() => act(() => unsave.mutate())}>Remove from saved</button>
                  </>
                )}
                {run.primary && !run.live && (
                  <button type="button" className="btn-ghost" disabled={busy || draft !== null} onClick={() => act(() => setConfirming('primary'))}
                          title="The profile holds an older version of this avatar">
                    Update profile
                  </button>
                )}
              </RequireRole>
              {run.saved && (
                <button type="button" className={run.primary && run.live ? 'btn-primary' : 'btn-ghost'} onClick={onContinue}>
                  Continue to 2 <Icon name="right" />
                </button>
              )}
              <RequireRole allow={['OWNER', 'ADMIN']}>
                {data.notionUrl ? (
                  <span className="inline-flex items-center gap-2 text-xs">
                    <a href={data.notionUrl} target="_blank" rel="noreferrer noopener" className="text-brand-glow hover:text-white">Open in Notion ↗</a>
                    <button type="button" className="text-gray-400 hover:text-white" disabled={notion.isPending} onClick={() => act(() => notion.mutate())}>
                      {notion.isPending ? 'Sending…' : 'Send again'}
                    </button>
                  </span>
                ) : (
                  <button type="button" className="btn-ghost h-9 px-3 py-0 text-xs" disabled={notion.isPending || busy} onClick={() => act(() => notion.mutate())}
                          title="Creates a page under the customer's Notion page, with one sub-page per step">
                    {notion.isPending ? 'Sending…' : 'Send to Notion'}
                  </button>
                )}
              </RequireRole>
            </div>
          )}
          {!running && (
            <RequireRole allow={['OWNER', 'ADMIN']}>
              <button type="button" aria-label="Delete this attempt" className="grid h-9 w-9 place-items-center rounded-lg text-gray-500 hover:bg-white/10 hover:text-red-300" disabled={busy}
                      onClick={() => { if (window.confirm(`Delete "${run.title}"? The avatar in the profile stays until another is made primary.`)) act(() => remove.mutate()) }}>
                <Icon name="trash" />
              </button>
            </RequireRole>
          )}
        </div>
        <RunProgress detail={data} selected={selected} onSelect={select} />
        {run.status === 'FAILED' && (
          <div className="mt-4 flex flex-wrap items-center gap-3 rounded-xl bg-amber-500/10 p-3 text-sm text-amber-100">
            <span className="min-w-0 flex-1 break-words">{data.note}</span>
            <RequireRole allow={[...EDITORS]}>
              <button type="button" className="btn-primary" disabled={busy || draft !== null} onClick={() => act(() => resume.mutate())}>Continue</button>
            </RequireRole>
          </div>
        )}
        {run.finalStale && run.status === 'READY' && (
          <div className="mt-4 flex flex-wrap items-center gap-3 rounded-xl bg-amber-500/10 p-3 text-sm text-amber-100">
            <span className="min-w-0 flex-1">The final avatar is older than your edits to its steps.</span>
            <RequireRole allow={[...EDITORS]}>
              <button type="button" className="btn-primary" disabled={busy || draft !== null} onClick={() => act(() => rewrite.mutate())}>
                {rewrite.isPending ? 'Starting…' : 'Rewrite the final avatar'}
              </button>
            </RequireRole>
          </div>
        )}
        {error && <p role="alert" className="mt-4 text-sm text-red-300">{error}</p>}
      </GlassCard>

      <GlassCard>
        <div className="mb-4 flex flex-wrap items-center gap-2 border-b border-white/10 pb-3">
          <h3 className="mr-auto font-semibold text-white">{step.label}</h3>
          {text && draft === null && (
            <>
              {others.length > 0 && (
                <select className="input h-8 w-44 py-0 text-xs" aria-label="Compare with another attempt" value={compareId ?? ''}
                        onChange={(e) => setCompareId(e.target.value ? Number(e.target.value) : null)}>
                  <option value="">Compare with…</option>
                  {others.map((o) => <option key={o.id} value={o.id}>{o.title} · {new Date(o.createdAt).toLocaleString()}</option>)}
                </select>
              )}
              <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs"
                      onClick={() => {
                        navigator.clipboard.writeText(text).then(() => { setCopied(true); setTimeout(() => setCopied(false), 1500) },
                          () => setError('Your browser blocked copying'))
                      }}>
                {copied ? 'Copied' : 'Copy'}
              </button>
              {!running && selected === 'FINAL' && run.status === 'READY' && (
                <RequireRole allow={[...EDITORS]}>
                  <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={sample.isPending || busy} onClick={() => act(() => sample.mutate())}
                          title="See how this avatar changes the writing. Samples are never published.">
                    <Icon name="sparkles" className="h-3.5 w-3.5" /> {sample.isPending ? 'Writing…' : data.samplePost ? 'Another sample post' : 'Try on a post'}
                  </button>
                </RequireRole>
              )}
              {!running && (
                <RequireRole allow={[...EDITORS]}>
                  <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" onClick={() => { setPicked(selected); setDraft(text) }}>Edit</button>
                  <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={busy} onClick={() => act(() => rerun.mutate(selected))}
                          title="Starts a new attempt that rewrites this section and the ones after it">
                    Run again from here
                  </button>
                </RequireRole>
              )}
            </>
          )}
        </div>
        {draft !== null ? (
          <div className="space-y-3">
            <textarea className="input min-h-[360px] font-mono text-xs" aria-label={`Edit ${step.label}`} maxLength={MAX_PROFILE} value={draft} onChange={(e) => setDraft(e.target.value)} />
            <div className="flex gap-3">
              <button type="button" className="btn-primary" disabled={busy || !draft.trim()} onClick={() => act(() => edit.mutate({ step: selected, text: draft }))}>
                {edit.isPending ? 'Saving…' : 'Save section'}
              </button>
              <button type="button" className="btn-ghost" disabled={busy} onClick={() => setDraft(null)}>Cancel</button>
            </div>
          </div>
        ) : text ? (
          <div className={compareId !== null ? 'grid gap-6 lg:grid-cols-2' : 'max-w-3xl'}>
            <div key={selected} className="lab-in min-w-0">
              {selected === 'FINAL' && data.fields && compareId === null && <AvatarSummary fields={data.fields} />}
              {toc.length > 2 && compareId === null && (
                <nav aria-label="Final avatar contents" className="mb-4 flex flex-wrap gap-1.5">
                  {toc.map((h, i) => (
                    <button key={i} type="button" className="rounded-full border border-white/10 px-2.5 py-0.5 text-xs text-gray-300 hover:border-white/30 hover:text-white"
                            onClick={() => {
                              const el = document.getElementById(`final-h${i + 1}`) as HTMLDetailsElement | null
                              if (el) { el.open = true; el.scrollIntoView({ behavior: 'smooth', block: 'start' }) }
                            }}>
                      {h.replace(/\*\*/g, '')}
                    </button>
                  ))}
                </nav>
              )}
              <RichText text={text} collapsible={selected === 'FINAL'} idPrefix="final-h" />
            </div>
            {compareId !== null && (
              <div className="min-w-0 border-t border-white/10 pt-4 lg:border-l lg:border-t-0 lg:pl-6 lg:pt-0">
                <p className="mb-3 text-xs text-brand-glow">{compare.data?.run.title ?? 'Loading…'}</p>
                {compare.isError && <p className="text-sm text-red-300">{apiErrorMessage(compare.error, 'Could not load that attempt')}</p>}
                {compare.data && (compare.data.sections[selected]
                  ? <RichText text={compare.data.sections[selected] ?? ''} />
                  : <p className="text-sm text-gray-400">That attempt has no {step.label.toLowerCase()} section.</p>)}
              </div>
            )}
          </div>
        ) : running ? (
          <div className="max-w-3xl space-y-3" aria-label={`${step.label} is being written`}>
            {[40, 92, 78, 88, 55, 83].map((w, i) => <div key={i} className="lab-shimmer h-3.5 rounded" style={{ width: `${w}%` }} />)}
          </div>
        ) : run.status === 'READY' && firstMissing ? (
          <div className="space-y-3">
            <p className="text-sm text-gray-400">This attempt was made before all 13 research steps and the final avatar were added.</p>
            <RequireRole allow={[...EDITORS]}>
              <button type="button" className="btn-primary" disabled={busy} onClick={() => act(() => rerun.mutate(firstMissing))}
                      title="Starts a new attempt that keeps the steps already written and writes the rest">
                <Icon name="sparkles" /> {rerun.isPending ? 'Starting…' : 'Write the missing steps'}
              </button>
            </RequireRole>
          </div>
        ) : <p className="text-sm text-gray-400">This section hasn't been written yet.</p>}
        {text && selected === 'FINAL' && (
          <p className="mt-4 text-xs text-gray-500">Written from all 13 steps. As the primary avatar it goes in the customer profile, and every AI call for the customer uses it.</p>
        )}
        {text && selected !== 'FINAL' && (
          <p className="mt-4 text-xs text-gray-500">Feeds the steps after it and the final avatar. If you edit it, rewrite the final avatar to include your change.</p>
        )}
        {selected === 'FINAL' && draft === null && (sample.isPending
          ? <div className="mt-5 space-y-3">{[90, 75, 50].map((w) => <div key={w} className="lab-shimmer h-3.5 rounded" style={{ width: `${w}%` }} />)}</div>
          : data.samplePost && (
            <div className="mt-5 max-w-2xl">
              <p className="mb-2 text-xs font-semibold uppercase tracking-wide text-gray-400">Sample post · never published</p>
              <div className="rounded-xl border border-white/10 bg-black/20 p-4"><RichText text={data.samplePost} /></div>
            </div>
          ))}
      </GlassCard>

      {confirming && (
        <SaveDialog detail={data} saving={save.isPending || primary.isPending}
                    onCancel={() => { setConfirming(null); setContinueAfter(false) }}
                    onSave={() => (confirming === 'save' ? save.mutate() : primary.mutate())} />
      )}
    </div>
  )
}

function SaveDialog({ detail, saving, onCancel, onSave }: { detail: AvatarRunDetail; saving: boolean; onCancel: () => void; onSave: () => void }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => { if (!ref.current?.open) ref.current?.showModal() }, [])
  const profile = useQuery<CustomerProfile>({
    queryKey: ['customers', detail.companyId, 'profile'], queryFn: () => getCustomerProfile(detail.companyId), staleTime: 0,
  })
  const length = detail.profileText.length
  const tooLong = length > MAX_PROFILE
  return (
    <dialog ref={ref} aria-labelledby="save-avatar-title" onCancel={(e) => { e.preventDefault(); if (!saving) onCancel() }}
            className="w-[min(42rem,calc(100vw-2rem))] rounded-2xl border border-white/10 bg-ink p-6 text-gray-200 shadow-glass backdrop:bg-black/70">
      <h3 id="save-avatar-title" className="text-lg font-semibold text-white">Save as the primary avatar</h3>
      <p className="mt-1 text-sm text-gray-400">The primary avatar goes in the customer profile: from now on, posts, plans and strategist answers for this customer use it. Other saved avatars stay available to stages 2–5.</p>
      {profile.data?.avatar && (
        <p className="mt-3 rounded-lg bg-amber-500/10 p-3 text-sm text-amber-100">This replaces the avatar saved now, including any changes made by hand.</p>
      )}
      <div className="mt-4 max-h-[45vh] overflow-y-auto rounded-xl border border-white/10 bg-black/20 p-4" tabIndex={0}><RichText text={detail.profileText} /></div>
      <p className={`mt-2 text-right text-xs tabular-nums ${tooLong ? 'text-red-300' : 'text-gray-500'}`}>
        {length.toLocaleString()} / {MAX_PROFILE.toLocaleString()}{tooLong && ': shorten a section first'}
      </p>
      <div className="mt-4 flex justify-end gap-3">
        <button type="button" className="btn-ghost" disabled={saving} onClick={onCancel}>Cancel</button>
        <button type="button" className="btn-primary" disabled={saving || tooLong || profile.isLoading} onClick={onSave}>
          {saving ? 'Saving…' : profile.data?.avatar ? 'Make primary and replace' : 'Save as primary'}
        </button>
      </div>
    </dialog>
  )
}
