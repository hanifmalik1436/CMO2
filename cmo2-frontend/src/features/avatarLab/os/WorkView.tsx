import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../../app/guards/RequireRole'
import { apiErrorMessage } from '../../../lib/api'
import { Icon } from '../../studio/icons'
import { RichText } from '../RichText'
import { deleteOsWork, editOsSection, getOsWork, retryOsWork, sendOsMessage, useOsWork, writeUpStories } from './osApi'
import type { Picked } from './StartPanel'
import type { AvatarOsItem, AvatarOsWorkDetail } from '../../../lib/types'

/** One run of a step: its result, edits, the owner's choice, and for chat steps the conversation. */
export function WorkView({ workId, companyId, onPick, onDeleted }: {
  workId: number
  companyId: number
  onPick: (target: 'LEAD_MAGNET' | 'STORY_TIME', picked: Picked) => void
  onDeleted: () => void
}) {
  const qc = useQueryClient()
  const q = useQuery<AvatarOsWorkDetail>({
    queryKey: ['avatar-os-work', workId],
    queryFn: () => getOsWork(workId),
    refetchInterval: (query) => (query.state.data?.work.status === 'RUNNING' ? 2000 : false),
  })
  const [error, setError] = useState<string | null>(null)
  // When a run finishes, refresh the step list at once, so the steps that build on it can use it.
  const status = q.data?.work.status
  const [seenStatus, setSeenStatus] = useState(status)
  if (status !== seenStatus) {
    setSeenStatus(status)
    if (seenStatus === 'RUNNING') qc.invalidateQueries({ queryKey: ['avatar-os', companyId] })
  }
  const settle =(d: AvatarOsWorkDetail) => {
    qc.setQueryData(['avatar-os-work', workId], d)
    qc.invalidateQueries({ queryKey: ['avatar-os', companyId] })
    setError(null)
  }
  const fail = (fallback: string) => (err: unknown) => setError(apiErrorMessage(err, fallback))
  const retry = useMutation({ mutationFn: () => retryOsWork(workId), onSuccess: settle, onError: fail('Could not try again') })
  const use = useMutation({ mutationFn: () => useOsWork(workId), onSuccess: settle, onError: fail('Could not use this run') })
  const writeUp = useMutation({ mutationFn: () => writeUpStories(workId), onSuccess: settle, onError: fail('Could not write up the stories') })
  const remove = useMutation({
    mutationFn: () => deleteOsWork(workId),
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['avatar-os', companyId] }); onDeleted() },
    onError: fail('Could not delete this run'),
  })

  if (q.isLoading) return <p className="text-sm text-gray-400">Loading…</p>
  if (q.isError || !q.data) return <p className="text-sm text-red-300">{apiErrorMessage(q.error, 'Could not load this run')}</p>
  const { work, output, messages, given } = q.data
  const step = work.step
  const running = work.status === 'RUNNING'
  const hasResult = output.sections.length > 0 || output.items.length > 0
  const identityStep = step === 'BRAND_STORY' || step === 'POSITIONING'

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="min-w-0">
          <h4 className="truncate font-semibold text-white" title={work.title}>{work.title}</h4>
          <p className="text-xs text-gray-400">
            {new Date(work.createdAt).toLocaleString()}
            {given.pages.length > 0 && ` · ${given.pages.length} page${given.pages.length === 1 ? '' : 's'} read`}
            {work.inUse && <span className={work.live || !identityStep ? 'text-emerald-300' : 'text-amber-200'}>
              {' · '}{work.live || !identityStep ? 'In use for this customer' : 'Edited since it was chosen — use it again to update the AI'}
            </span>}
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          {hasResult && !running && (!work.inUse || (identityStep && !work.live)) && (
            <RequireRole allow={['OWNER', 'ADMIN']}>
              <button type="button" className="btn-primary h-8 px-3 py-0 text-xs" disabled={use.isPending} onClick={() => use.mutate()}
                      title={identityStep ? 'Every AI call for this customer will get it, and later steps read it' : 'Later steps read this run'}>
                <Icon name="check" /> {use.isPending ? 'Saving…' : 'Use for this customer'}
              </button>
            </RequireRole>
          )}
          {step === 'STORY_MINER' && !running && (
            <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={writeUp.isPending} onClick={() => writeUp.mutate()}>
              <Icon name="pen" /> {hasResult ? 'Write up again' : 'Write up stories'}
            </button>
          )}
          {!running && (
            <RequireRole allow={['OWNER', 'ADMIN']}>
              <button type="button" className="btn-ghost h-8 px-2 py-0 text-xs text-red-300" aria-label="Delete this run" disabled={remove.isPending}
                      onClick={() => { if (window.confirm(`Delete "${work.title}"?`)) remove.mutate() }}>
                <Icon name="trash" />
              </button>
            </RequireRole>
          )}
        </div>
      </div>

      {error && <p role="alert" className="text-sm text-red-300">{error}</p>}
      {running && (
        <div className="space-y-2" aria-live="polite">
          <div className="lab-shimmer h-1.5 rounded-full" />
          <p className="text-sm text-gray-400">Writing… this usually takes a minute or two. You can leave this page.</p>
        </div>
      )}
      {work.status === 'FAILED' && (
        <div className="flex flex-wrap items-center gap-3 rounded-lg border border-amber-300/30 bg-amber-400/10 px-3 py-2 text-sm text-amber-100">
          <span>{work.note ?? 'This run stopped.'}</span>
          <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={retry.isPending} onClick={() => retry.mutate()}>Try again</button>
        </div>
      )}

      {(step === 'STORY_MINER' || (step === 'REFERRAL_PARTNERS' && hasResult)) && !(step === 'STORY_MINER' && hasResult) && (
        <Chat workId={workId} messages={messages} disabled={running} onSent={settle}
              placeholder={step === 'STORY_MINER' ? 'Your answer…' : 'e.g. I want to focus on physios first. I have about 40 connections on LinkedIn…'}
              title={step === 'STORY_MINER' ? 'Interview' : 'Follow-up questions'} />
      )}

      {output.summary && (
        <div className="rounded-lg border border-brand/30 bg-brand/10 p-3 text-sm text-gray-200">
          <span className="text-xs font-semibold uppercase tracking-wide text-brand-glow">Summary</span>
          <p className="mt-1 whitespace-pre-wrap break-words">{output.summary}</p>
        </div>
      )}
      {output.items.length > 0 && (
        <Items items={output.items} step={step} onPick={(i) => onPick(step === 'LEAD_MAGNET_IDEAS' ? 'LEAD_MAGNET' : 'STORY_TIME',
          { fromWorkId: workId, itemIndex: i, title: String(output.items[i].title) })} />
      )}
      {output.sections.map((s, i) => (
        <Section key={s.title} workId={workId} title={s.title} body={s.body} open={i === 0} disabled={running} onSaved={settle} />
      ))}
      {step === 'STORY_MINER' && hasResult && (
        <details className="rounded-lg bg-black/20 p-3">
          <summary className="cursor-pointer text-sm text-gray-300">The interview ({messages.length} messages) — continue it</summary>
          <div className="mt-3">
            <Chat workId={workId} messages={messages} disabled={running} onSent={settle} placeholder="Your answer…" title="Interview" />
          </div>
        </details>
      )}
    </div>
  )
}

function Items({ items, step, onPick }: { items: AvatarOsItem[]; step: string; onPick: (index: number) => void }) {
  const ideas = step === 'LEAD_MAGNET_IDEAS'
  return (
    <div className="space-y-2">
      <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400">{ideas ? 'Ideas, best first' : 'Story bank'}</h5>
      <ol className="space-y-2">
        {items.map((item, i) => (
          <li key={i} className="rounded-lg border border-white/10 bg-black/20 p-3">
            <div className="flex flex-wrap items-start justify-between gap-2">
              <div className="min-w-0">
                <p className="font-medium text-white">{i + 1}. {item.title}</p>
                <p className="mt-0.5 text-xs text-gray-400">
                  {ideas ? [item.format, item.effort && `${item.effort} effort`, item.score !== undefined && `fit ${item.score}/10`].filter(Boolean).join(' · ')
                    : String(item.type ?? '')}
                </p>
              </div>
              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
                <button type="button" className="btn-ghost h-8 shrink-0 px-3 py-0 text-xs" onClick={() => onPick(i)}>
                  {ideas ? 'Write this lead magnet' : 'Use in Story Time'}
                </button>
              </RequireRole>
            </div>
            <dl className="mt-2 grid gap-1 text-sm text-gray-300">
              {Object.entries(item).filter(([k]) => !['title', 'format', 'effort', 'score', 'type'].includes(k)).map(([k, v]) => (
                <div key={k}><dt className="inline text-xs text-gray-500">{label(k)}: </dt><dd className="inline">{String(v)}</dd></div>
              ))}
            </dl>
          </li>
        ))}
      </ol>
    </div>
  )
}

const label = (k: string) => k.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/^./, (c) => c.toUpperCase())

function Section({ workId, title, body, open, disabled, onSaved }: {
  workId: number; title: string; body: string; open: boolean; disabled: boolean; onSaved: (d: AvatarOsWorkDetail) => void
}) {
  const [editing, setEditing] = useState(false)
  const [text, setText] = useState(body)
  const [error, setError] = useState<string | null>(null)
  const save = useMutation({
    mutationFn: () => editOsSection(workId, title, text),
    onSuccess: (d) => { setEditing(false); onSaved(d) },
    onError: (err) => setError(apiErrorMessage(err, 'Could not save')),
  })
  return (
    <details className="rounded-lg bg-black/20 p-3" open={open}>
      <summary className="cursor-pointer text-sm font-medium text-white">{title}</summary>
      <div className="mt-2">
        {editing ? (
          <div className="space-y-2">
            <textarea className="input min-h-[180px] font-mono text-xs" value={text} maxLength={20_000} onChange={(e) => setText(e.target.value)} aria-label={`Edit ${title}`} />
            {error && <p role="alert" className="text-xs text-red-300">{error}</p>}
            <div className="flex gap-2">
              <button type="button" className="btn-primary h-8 px-3 py-0 text-xs" disabled={save.isPending || !text.trim()} onClick={() => save.mutate()}>Save</button>
              <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" onClick={() => { setEditing(false); setText(body); setError(null) }}>Cancel</button>
            </div>
          </div>
        ) : (
          <>
            <RichText text={body} />
            <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
              <button type="button" className="btn-ghost mt-2 h-7 px-2 py-0 text-xs" disabled={disabled} onClick={() => { setText(body); setEditing(true) }}>
                <Icon name="pen" /> Edit
              </button>
            </RequireRole>
          </>
        )}
      </div>
    </details>
  )
}

function Chat({ workId, messages, disabled, onSent, placeholder, title }: {
  workId: number; messages: AvatarOsWorkDetail['messages']; disabled: boolean; onSent: (d: AvatarOsWorkDetail) => void; placeholder: string; title: string
}) {
  const [draft, setDraft] = useState('')
  const [error, setError] = useState<string | null>(null)
  const send = useMutation({
    mutationFn: () => sendOsMessage(workId, draft.trim()),
    onSuccess: (d) => { setDraft(''); onSent(d) },
    onError: (err) => setError(apiErrorMessage(err, 'Message failed')),
  })
  return (
    <div className="rounded-xl border border-white/10 bg-black/20 p-3">
      <h5 className="mb-2 text-xs font-semibold uppercase tracking-wide text-gray-400">{title}</h5>
      <div className="max-h-[26rem] space-y-3 overflow-auto">
        {messages.length === 0 && <p className="text-sm text-gray-500">No messages yet.</p>}
        {messages.map((m) => (
          <div key={m.id} className={m.role === 'USER' ? 'text-right' : ''}>
            <div className={`inline-block max-w-[85%] rounded-xl px-3 py-2 text-left text-sm ${m.role === 'USER' ? 'bg-brand/20 text-white' : 'bg-white/5 text-gray-200'}`}>
              <p className="whitespace-pre-wrap break-words">{m.content}</p>
            </div>
          </div>
        ))}
        {send.isPending && <p className="text-xs text-gray-500">Thinking…</p>}
      </div>
      <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
        <form className="mt-3 flex gap-2" onSubmit={(e) => { e.preventDefault(); if (draft.trim()) { setError(null); send.mutate() } }}>
          <input className="input" placeholder={placeholder} value={draft} maxLength={8000} disabled={disabled} onChange={(e) => setDraft(e.target.value)} aria-label="Message" />
          <button type="submit" className="btn-primary" disabled={disabled || send.isPending || !draft.trim()}>Send</button>
        </form>
      </RequireRole>
      {error && <p role="alert" className="mt-2 text-xs text-red-300">{error}</p>}
    </div>
  )
}
