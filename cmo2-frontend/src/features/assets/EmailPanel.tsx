import { createContext, useContext, useRef, useState } from 'react'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem, Asset, EmailAudience, EmailInfo, EmailSend, EmailSends, GhlTags } from '../../lib/types'
import {
  attachEbook, attachEmailFile, cancelScheduledEmails, downloadEbookPdf, emailAudience, emailSends, listAssets,
  listGhlTags, removeEmailAttachment, saveEmailTemplate, scheduleEmail, sendTestEmail,
} from './assetsApi'

const MAX_FILE = 10 * 1024 * 1024

/** An email's subject and preview line, shown above its body in the queue. */
export function EmailHeader({ email }: { email: EmailInfo }) {
  return (
    <div className="mt-3 space-y-1 rounded-lg border border-white/10 bg-white/[0.03] p-3 text-sm">
      <p className="break-words"><span className="text-gray-500">Subject: </span><span className="text-white">{email.subject ?? '(none)'}</span></p>
      {email.preview && <p className="break-words text-xs"><span className="text-gray-500">Preview: </span><span className="text-gray-300">{email.preview}</span></p>}
      {email.problem && <p className="text-xs text-amber-300">{email.problem}</p>}
    </div>
  )
}

/** An approved eBook: download its PDF, or copy its text. */
export function EbookPanel({ item, copyText }: { item: ApprovalItem; copyText: string }) {
  const [copied, setCopied] = useState(false)
  const download = useMutation({ mutationFn: () => downloadEbookPdf(item.asset.id) })
  return (
    <div className="mt-4 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Use it</h4>
      <p className="mt-2 text-xs text-gray-400">
        Download it as a branded PDF, or attach it to an approved email of this customer from the email's panel.
      </p>
      <div className="mt-3 flex flex-wrap items-center gap-2">
        <button className="btn-primary" disabled={download.isPending} onClick={() => download.mutate()}>
          {download.isPending ? 'Preparing PDF…' : 'Download PDF'}
        </button>
        <button
          className="btn-ghost"
          onClick={async () => {
            try {
              await navigator.clipboard.writeText(copyText)
              setCopied(true)
            } catch {
              setCopied(false)
            }
          }}
        >
          {copied ? 'Copied' : 'Copy text'}
        </button>
        {download.isError && <span className="text-sm text-red-300">{apiErrorMessage(download.error, 'Could not make the PDF')}</span>}
      </div>
    </div>
  )
}

/** Step numbers continue from the steps shown above the email panel (a landing page has two of its own). */
const StepOffset = createContext(0)

/**
 * An approved email: attach an eBook, save it as a GHL template, send a test, then schedule it to
 * every contact with one tag. After it went out, shows how the send went and lets it be cancelled.
 */
export default function EmailPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const email = item.email
  const sent = a.status === 'DEPLOYED'
  const qc = useQueryClient()
  const sends = useQuery<EmailSends>({
    queryKey: ['email-sends', a.id],
    queryFn: () => emailSends(a.id),
    refetchInterval: (q) => (q.state.data?.deployment?.status === 'PENDING' ? 2000 : false),
  })
  const refresh = () => {
    onDone()
    qc.invalidateQueries({ queryKey: ['email-sends', a.id] })
  }
  if (!email) return null
  const blocked = email.problem != null
  const landing = a.type === 'LANDING_PAGE'

  return (
    <StepOffset.Provider value={landing ? 2 : 0}>
    <div className="mt-4 space-y-4 rounded-lg border border-white/10 p-3">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h4 className="text-sm font-semibold text-white">Send through GoHighLevel</h4>
        {sends.data && !sends.isLoading && <span className="text-[11px] text-gray-500">{sends.data.latest.length} emails so far</span>}
      </div>
      {blocked && <p className="text-xs text-amber-300">{email.problem}. Reject it and generate a new one, or ask for a corrected draft.</p>}
      {landing && (
        <p className="text-xs text-gray-400">
          The email shows the page with the customer's logo. Its button links to the page link above
          {email.pageUrl ? '' : ' (none yet, so it goes to the customer\'s website)'}.
        </p>
      )}

      {!sent && !landing && <Attachment item={item} email={email} onDone={onDone} />}
      <Template assetId={a.id} email={email} disabled={blocked} onDone={onDone} />
      <TestSend assetId={a.id} disabled={blocked} onDone={refresh} />
      {!sent && <ScheduleForm item={item} disabled={blocked} onDone={refresh} />}
      <SendStatus assetId={a.id} sends={sends} onDone={refresh} />
    </div>
    </StepOffset.Provider>
  )
}

function Step({ n, title, children }: { n: number; title: string; children: React.ReactNode }) {
  const offset = useContext(StepOffset)
  // A landing page has no attachment step (1), so its email steps follow its own two page steps.
  n = offset ? n - 1 + offset : n
  return (
    <section className="border-t border-white/5 pt-3 first:border-t-0 first:pt-0">
      <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400"><span className="text-brand-glow">{n}.</span> {title}</h5>
      <div className="mt-2">{children}</div>
    </section>
  )
}

function Attachment({ item, email, onDone }: { item: ApprovalItem; email: EmailInfo; onDone: () => void }) {
  const a = item.asset
  const file = useRef<HTMLInputElement>(null)
  const [choice, setChoice] = useState('')
  const [error, setError] = useState<string | null>(null)
  const ebooks = useQuery<Asset[]>({ queryKey: ['assets', a.companyId], queryFn: () => listAssets(a.companyId) })
  const usable = (ebooks.data ?? []).filter((x) => x.type === 'EBOOK' && (x.status === 'APPROVED' || x.status === 'DEPLOYED'))
  const done = () => { setError(null); setChoice(''); if (file.current) file.current.value = ''; onDone() }
  const fail = (err: unknown) => setError(apiErrorMessage(err, 'Could not attach the file'))
  const fromEbook = useMutation({ mutationFn: () => attachEbook(a.id, Number(choice)), onSuccess: done, onError: fail })
  const upload = useMutation({ mutationFn: (f: File) => attachEmailFile(a.id, f), onSuccess: done, onError: fail })
  const remove = useMutation({ mutationFn: () => removeEmailAttachment(a.id), onSuccess: done, onError: fail })
  const busy = fromEbook.isPending || upload.isPending || remove.isPending

  return (
    <Step n={1} title="eBook (optional)">
      {email.attachmentUrl ? (
        <div className="flex flex-wrap items-center gap-2 text-xs">
          <span className="text-gray-400">Attached:</span>
          <a href={email.attachmentUrl} target="_blank" rel="noreferrer" className="break-all text-brand-glow hover:underline">
            {email.attachmentName ?? 'file'}
          </a>
          <button className="btn-ghost h-7 px-2 py-0 text-xs" disabled={busy} onClick={() => remove.mutate()}>Remove</button>
        </div>
      ) : (
        <p className="text-xs text-gray-500">The email gets a download button and the file as an attachment.</p>
      )}
      <div className="mt-2 flex flex-wrap items-center gap-2">
        {ebooks.isLoading ? (
          <span className="text-xs text-gray-500">Loading this customer's eBooks…</span>
        ) : ebooks.isError ? (
          <span className="text-xs text-red-300">{apiErrorMessage(ebooks.error, "Could not load this customer's eBooks")}</span>
        ) : usable.length === 0 ? (
          <span className="text-xs text-gray-500">No approved eBook for this customer yet.</span>
        ) : (
          <>
            <select className="input h-8 w-auto min-w-[200px] py-0 text-xs" aria-label="Approved eBook" value={choice} onChange={(e) => setChoice(e.target.value)}>
              <option value="">Choose an approved eBook…</option>
              {usable.map((x) => <option key={x.id} value={x.id}>{x.title ?? `eBook #${x.id}`} ({x.language})</option>)}
            </select>
            <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={!choice || busy} onClick={() => fromEbook.mutate()}>
              {fromEbook.isPending ? 'Making the PDF…' : 'Attach as PDF'}
            </button>
          </>
        )}
        <span className="text-xs text-gray-600">or</span>
        <label className="btn-ghost h-8 cursor-pointer px-3 py-0 text-xs leading-8">
          {upload.isPending ? 'Uploading…' : 'Upload PDF or image'}
          <input
            ref={file}
            type="file"
            className="sr-only"
            accept="application/pdf,image/png,image/jpeg"
            disabled={busy}
            onChange={(e) => {
              const f = e.target.files?.[0]
              if (!f) return
              if (f.size > MAX_FILE) { setError('The file is larger than 10 MB'); return }
              upload.mutate(f)
            }}
          />
        </label>
      </div>
      {error && <p role="alert" className="mt-2 text-xs text-red-300">{error}</p>}
    </Step>
  )
}

function Template({ assetId, email, disabled, onDone }: { assetId: number; email: EmailInfo; disabled: boolean; onDone: () => void }) {
  const save = useMutation({ mutationFn: () => saveEmailTemplate(assetId), onSuccess: onDone })
  return (
    <Step n={2} title="GoHighLevel template">
      <p className="text-xs text-gray-500">
        {email.ghlTemplateId
          ? 'Saved in the customer\'s Email Templates. Save again after changing the attachment or page link to update it.'
          : 'Puts this email in the customer\'s GHL Email Templates, ready for a campaign or a workflow for new leads (e.g. "tag added → send email"). Nobody receives it.'}
      </p>
      <div className="mt-2 flex flex-wrap items-center gap-2">
        <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={disabled || save.isPending} onClick={() => save.mutate()}>
          {save.isPending ? 'Saving…' : email.ghlTemplateId ? 'Update GHL template' : 'Save as GHL template'}
        </button>
        {email.ghlTemplateId && <span className="font-mono text-[11px] text-gray-500">{email.ghlTemplateId}</span>}
        {save.isError && <span role="alert" className="text-xs text-red-300">{apiErrorMessage(save.error, 'Could not save the template')}</span>}
      </div>
    </Step>
  )
}

function TestSend({ assetId, disabled, onDone }: { assetId: number; disabled: boolean; onDone: () => void }) {
  const [to, setTo] = useState('')
  const [result, setResult] = useState<EmailSend | null>(null)
  const send = useMutation({
    mutationFn: () => sendTestEmail(assetId, to.trim()),
    onSuccess: (r) => { setResult(r); onDone() },
  })
  const valid = /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(to.trim())
  return (
    <Step n={3} title="Send a test">
      <form className="flex flex-wrap items-center gap-2" onSubmit={(e) => { e.preventDefault(); setResult(null); send.mutate() }}>
        <input className="input h-8 w-auto min-w-[220px] flex-1 py-0 text-xs" type="email" aria-label="Test address"
               placeholder="A contact's email in this customer's GHL" maxLength={320} value={to} onChange={(e) => setTo(e.target.value)} />
        <button type="submit" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={disabled || !valid || send.isPending}>
          {send.isPending ? 'Sending…' : 'Send test now'}
        </button>
      </form>
      {result && (
        <p className={`mt-2 text-xs ${result.status === 'SENT' ? 'text-emerald-300' : result.status === 'UNCONFIRMED' ? 'text-amber-300' : 'text-red-300'}`}>
          {result.status === 'SENT' ? `Sent to ${result.email}. Its subject starts with [Test].` : result.error}
        </p>
      )}
      {send.isError && <p role="alert" className="mt-2 text-xs text-red-300">{apiErrorMessage(send.error, 'Could not send the test')}</p>}
    </Step>
  )
}

const scheduleSchema = z.object({
  tag: z.string().trim().min(1, 'Choose a tag').max(100),
  when: z.string().min(1, 'Choose a time').refine((v) => {
    const t = new Date(v).getTime()
    return t > Date.now() + 60_000 && t < Date.now() + 30 * 86_400_000
  }, 'Pick a time between a minute and 30 days from now'),
  consent: z.literal(true, { errorMap: () => ({ message: 'Confirm that these contacts agreed to hear from this business' }) }),
})
type ScheduleValues = z.infer<typeof scheduleSchema>

const scheduleResolver: Resolver<ScheduleValues> = async (values) => {
  const parsed = scheduleSchema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) {
    const key = String(issue.path[0])
    errors[key] ??= { type: issue.code, message: issue.message }
  }
  return { values: {}, errors }
}

function ScheduleForm({ item, disabled, onDone }: { item: ApprovalItem; disabled: boolean; onDone: () => void }) {
  const a = item.asset
  const tags = useQuery<GhlTags>({ queryKey: ['ghl-tags', a.companyId], queryFn: () => listGhlTags(a.companyId) })
  const [audience, setAudience] = useState<EmailAudience | null>(null)
  const { register, handleSubmit, watch, formState: { errors } } = useForm<ScheduleValues>({
    resolver: scheduleResolver,
    defaultValues: { tag: '', when: localInput(new Date(Date.now() + 60 * 60_000)), consent: false as unknown as true },
  })
  const tag = watch('tag')
  const check = useMutation({ mutationFn: () => emailAudience(a.id, tag), onSuccess: setAudience })
  const schedule = useMutation({
    mutationFn: (v: ScheduleValues) => scheduleEmail(a.id, { tag: v.tag, scheduleAt: new Date(v.when).toISOString(), consent: v.consent }),
    onSuccess: onDone,
  })
  const checked = audience?.tag === tag ? audience : null
  const tooMany = checked != null && checked.recipients > checked.maxRecipients

  return (
    <Step n={4} title="Send to a tag">
      {tags.isLoading && <p className="text-xs text-gray-500">Loading the customer's GHL tags…</p>}
      {tags.isError && <p className="text-xs text-red-300">{apiErrorMessage(tags.error, 'Could not load the tags')}</p>}
      {tags.data && tags.data.tags.length === 0 && <p className="text-xs text-gray-500">No tags in this customer's GoHighLevel yet.</p>}
      {tags.data && tags.data.tags.length > 0 && (
        <form className="space-y-3" onSubmit={handleSubmit((v) => schedule.mutate(v))}>
          {!tags.data.live && <p className="text-xs text-gray-500">Demo connection: these contacts and sends are simulated.</p>}
          <div className="grid gap-3 sm:grid-cols-2">
            <div>
              <label className="label" htmlFor={`tag-${a.id}`}>Tag</label>
              <div className="flex gap-2">
                <select id={`tag-${a.id}`} className="input h-9 min-w-0 flex-1 py-0 text-sm" {...register('tag')}>
                  <option value="">Choose a tag…</option>
                  {tags.data.tags.map((t) => <option key={t} value={t}>{t}</option>)}
                </select>
                <button type="button" className="btn-ghost h-9 shrink-0 px-3 py-0 text-xs" disabled={!tag || check.isPending}
                        onClick={() => check.mutate()}>
                  {check.isPending ? 'Checking…' : 'Check audience'}
                </button>
              </div>
              {errors.tag && <p className="mt-1 text-xs text-red-300">{errors.tag.message}</p>}
            </div>
            <div>
              <label className="label" htmlFor={`when-${a.id}`}>Goes out at (your time)</label>
              <input id={`when-${a.id}`} className="input h-9 text-sm" type="datetime-local" {...register('when')} />
              {errors.when && <p className="mt-1 text-xs text-red-300">{errors.when.message}</p>}
            </div>
          </div>
          {check.isError && <p className="text-xs text-red-300">{apiErrorMessage(check.error, 'Could not check the audience')}</p>}
          {checked && (
            <p className={`text-xs ${tooMany || checked.recipients === 0 ? 'text-amber-300' : 'text-gray-300'}`}>
              <strong className="text-white">{checked.recipients}</strong> will get it
              {checked.doNotEmail + checked.noEmail > 0 && <> · {checked.doNotEmail + checked.noEmail} skipped ({checked.doNotEmail} do not email, {checked.noEmail} no address)</>}
              {checked.truncated && <> · only the first {checked.scanned.toLocaleString()} contacts were checked</>}
              {tooMany && <> · that's more than {checked.maxRecipients}: send it as a GHL campaign from the template instead</>}
            </p>
          )}
          <label className="flex items-start gap-2 text-xs text-gray-300">
            <input type="checkbox" className="mt-0.5" {...register('consent')} />
            These contacts agreed to hear from this business by email.
          </label>
          {errors.consent && <p className="text-xs text-red-300">{errors.consent.message}</p>}
          <div className="flex flex-wrap items-center gap-3">
            <button type="submit" className="btn-primary" disabled={disabled || schedule.isPending || !checked || checked.recipients === 0 || tooMany}>
              {schedule.isPending ? 'Scheduling…' : checked ? `Schedule for ${checked.recipients} contacts` : 'Check the audience first'}
            </button>
            {schedule.isError && <span role="alert" className="text-sm text-red-300">{apiErrorMessage(schedule.error, 'Could not schedule')}</span>}
          </div>
        </form>
      )}
    </Step>
  )
}

function SendStatus({ assetId, sends, onDone }: {
  assetId: number
  sends: ReturnType<typeof useQuery<EmailSends>>
  onDone: () => void
}) {
  const cancel = useMutation({ mutationFn: () => cancelScheduledEmails(assetId), onSuccess: onDone })
  if (sends.isLoading) return <p className="text-xs text-gray-500">Loading sends…</p>
  if (sends.isError) return <p className="text-xs text-red-300">{apiErrorMessage(sends.error, 'Could not load the sends')}</p>
  const d = sends.data?.deployment
  const rows = sends.data?.latest ?? []
  if (!d && rows.length === 0) return null
  const sending = d?.status === 'PENDING'
  const done = (d?.scheduledCount ?? 0) + (d?.failedCount ?? 0) + (d?.unconfirmedCount ?? 0)
  const pct = d?.recipients ? Math.round((100 * (sending ? rows.filter((r) => !r.test && r.status !== 'PENDING').length : done)) / d.recipients) : 0
  const canCancel = rows.some((r) => !r.test && r.status === 'SCHEDULED' && r.scheduledFor && new Date(r.scheduledFor).getTime() > Date.now() + 30_000)

  return (
    <section className="border-t border-white/5 pt-3">
      {d && (
        <div className="text-xs">
          <p className="text-gray-300">
            {sending ? 'Scheduling' : d.status === 'ACCEPTED' ? 'Scheduled' : d.status === 'FAILED' ? 'Not sent' : 'Not confirmed'} to
            {' '}<strong className="text-white">{d.recipients}</strong> contacts tagged <strong className="text-white">{d.audienceTag}</strong>
            {d.scheduledFor && <> for {new Date(d.scheduledFor).toLocaleString()}</>}
          </p>
          {sending && (
            <div className="mt-2 h-1.5 overflow-hidden rounded-full bg-white/10" role="progressbar" aria-valuenow={pct} aria-valuemin={0} aria-valuemax={100}>
              <div className="h-full rounded-full bg-brand-glow transition-all" style={{ width: `${pct}%` }} />
            </div>
          )}
          {!sending && (
            <p className="mt-1 text-gray-400">
              {d.scheduledCount ?? 0} scheduled · {d.failedCount ?? 0} failed · {d.unconfirmedCount ?? 0} unconfirmed
            </p>
          )}
          {(d.unconfirmedCount ?? 0) > 0 && (
            <p className="mt-1 text-amber-300">GoHighLevel didn't confirm some emails; they may still go out. CMO² never sends them again by itself.</p>
          )}
        </div>
      )}
      {rows.length > 0 && (
        <details className="mt-2 text-xs">
          <summary className="cursor-pointer text-gray-400 hover:text-white">Latest emails</summary>
          <ul className="mt-2 max-h-48 space-y-1 overflow-auto">
            {rows.map((r) => (
              <li key={r.id} className="flex flex-wrap gap-x-2">
                <span className={r.status === 'SCHEDULED' || r.status === 'SENT' ? 'text-emerald-300' : r.status === 'CANCELLED' ? 'text-gray-500'
                  : r.status === 'FAILED' ? 'text-red-300' : 'text-amber-300'}>{r.status.toLowerCase()}</span>
                <span className="break-all text-gray-300">{r.email ?? 'contact'}</span>
                {r.test && <span className="text-gray-500">(test)</span>}
                {r.error && <span className="w-full text-gray-500">{r.error}</span>}
              </li>
            ))}
          </ul>
        </details>
      )}
      {canCancel && (
        <div className="mt-3 flex flex-wrap items-center gap-2">
          <button className="btn-ghost h-8 px-3 py-0 text-xs hover:text-red-300" disabled={cancel.isPending}
                  onClick={() => { if (window.confirm('Cancel every scheduled email that has not gone out yet?')) cancel.mutate() }}>
            {cancel.isPending ? 'Cancelling…' : 'Cancel scheduled emails'}
          </button>
          {cancel.isError && <span role="alert" className="text-xs text-red-300">{apiErrorMessage(cancel.error, 'Could not cancel')}</span>}
        </div>
      )}
    </section>
  )
}

/** A Date as the value a datetime-local input expects, in the viewer's own timezone. */
function localInput(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
