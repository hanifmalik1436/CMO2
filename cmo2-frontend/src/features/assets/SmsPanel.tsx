import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem, SmsManyChatPushResult, SmsOptions, SmsPushResult, SmsText } from '../../lib/types'
import { pushSmsToGhl, pushSmsToManyChat, smsOptions } from './assetsApi'

/**
 * An approved SMS campaign: the texts with their billed parts, pushed into the customer's GHL
 * custom values (CMO2 SMS 1…) that one GHL workflow sends, or into the customer's ManyChat bot
 * fields for a broadcast there. CMO² never sends the texts itself.
 */
export default function SmsPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const qc = useQueryClient()
  const options = useQuery<SmsOptions>({ queryKey: ['sms-options', a.id], queryFn: () => smsOptions(a.id) })
  const refresh = () => {
    onDone()
    // Every SMS draft of the customer shares the same slots, so refresh all panels, not just this one.
    qc.invalidateQueries({ queryKey: ['sms-options'] })
  }

  return (
    <div className="mt-4 space-y-3 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Send from the customer's GHL</h4>
      {options.isLoading && <p className="text-xs text-gray-500">Loading the texts and the customer's GHL custom values…</p>}
      {options.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(options.error, 'Could not load the SMS settings')}</p>}
      {options.data && <SmsBody assetId={a.id} companyId={a.companyId} data={options.data} onDone={refresh} />}
    </div>
  )
}

function SmsBody({ assetId, companyId, data, onDone }: { assetId: number; companyId: number; data: SmsOptions; onDone: () => void }) {
  const [result, setResult] = useState<SmsPushResult | null>(null)
  const pushed = result?.deployment ?? data.lastPush
  const inSlots = data.holder?.thisDraft === true
  return (
    <>
      {!data.live && <p className="text-xs text-gray-500">Demo connection: the custom values are simulated.</p>}
      {data.problems.length > 0 && (
        <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-2 text-xs text-amber-200">
          <p>GoHighLevel refused some reads:</p>
          <ul className="mt-1 list-disc pl-4">{data.problems.map((p) => <li key={p} className="break-words">{p}</li>)}</ul>
        </div>
      )}
      {data.live && data.smsNumbers.length === 0 && data.problems.length === 0 && (
        <p className="text-xs text-amber-300">This sub-account has no phone number that can send texts. Add one in GHL (and register it for A2P in the US) before starting the campaign.</p>
      )}
      {data.smsNumbers.length > 0 && <p className="break-words text-xs text-gray-400">Sends from: {data.smsNumbers.join(', ')}</p>}

      <div className="rounded-lg bg-white/[0.03] p-3">
        <p className="break-words text-sm"><span className="text-gray-500">Campaign: </span><span className="text-white">{data.campaign}</span>
          <span className="text-xs text-gray-500"> · {data.language === 'es' ? 'Spanish' : 'English'} · {data.texts.length} texts over {data.dripDays} day{data.dripDays === 1 ? '' : 's'}</span></p>
        <CaptureLine data={data} companyId={companyId} />
        {data.texts.length === 0 && <p className="mt-2 text-xs text-gray-500">No texts found in this draft.</p>}
        <ol className="mt-2 space-y-2">
          {data.texts.map((t, i) => <TextRow key={t.index} n={i + 1} text={t} link={data.captureLink} />)}
        </ol>
      </div>
      {data.warnings.length > 0 && (
        <ul className="list-disc space-y-0.5 pl-4 text-xs text-amber-200">{data.warnings.map((w) => <li key={w} className="break-words">{w}</li>)}</ul>
      )}

      {data.problem ? (
        <p className="text-xs text-amber-300">{data.problem}</p>
      ) : (
        <>
          {data.holder && !data.holder.thisDraft && (
            <p className="break-words text-xs text-gray-400">
              The slots hold “{data.holder.campaign}” ({data.holder.texts} texts), pushed {new Date(data.holder.pushedAt).toLocaleDateString()}.
            </p>
          )}
          <GhlPushForm key={data.holder?.assetId ?? 'none'} assetId={assetId} data={data} onPushed={(r) => { setResult(r); onDone() }} />
          {pushed && <PushResult deployment={pushed} notes={result?.notes ?? savedNotes(pushed)} earlier={!result} />}
          {data.recipe.length > 0 && (
            <details className="text-xs" open={inSlots}>
              <summary className="cursor-pointer text-brand-glow">How to send it from a GHL workflow</summary>
              <Recipe steps={data.recipe} />
            </details>
          )}
          <ManyChatSection assetId={assetId} companyId={companyId} data={data} onDone={onDone} />
        </>
      )}
    </>
  )
}

/** Notes from the push itself (e.g. workflow steps to remove), kept with the deployment. */
const savedNotes = (d: SmsPushResult['deployment']): string[] => {
  const n = (d.settings as Record<string, unknown> | null | undefined)?.notes
  return Array.isArray(n) ? n.filter((x): x is string => typeof x === 'string') : []
}

const CAPTURE_MODE: Record<string, string> = { GHL_FORM: 'GHL form', MANYCHAT: 'ManyChat' }

/** Which lead capture link the texts use, or how to set one. */
function CaptureLine({ data, companyId }: { data: SmsOptions; companyId: number }) {
  if (data.captureLink) {
    return (
      <p className="mt-1 break-all text-xs text-gray-400">
        Lead capture link ({CAPTURE_MODE[data.captureMode] ?? data.captureMode}{data.usesLink ? '' : ', not used in these texts'}):{' '}
        <span className="text-gray-300">{data.captureLink}</span>
      </p>
    )
  }
  return (
    <p className={`mt-1 text-xs ${data.usesLink ? 'text-amber-300' : 'text-gray-500'}`}>
      No lead capture link set{data.usesLink ? ', but these texts use one' : ''}. Set a GHL form or ManyChat link in{' '}
      <Link to={`/integrations?companyId=${companyId}#lead-capture`} className="text-brand-glow underline">Integrations → Lead capture</Link>
      {data.usesLink ? '.' : ', then generate the campaign again to ask people for their email.'}
    </p>
  )
}

function TextRow({ n, text, link }: { n: number; text: SmsText; link: string | null }) {
  return (
    <li className="rounded border border-white/5 p-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs font-medium text-gray-300">SMS {n} · day {text.day ?? '?'}</span>
        <span className="flex items-center gap-2">
          <span className={`text-[11px] ${text.segments > 1 || !text.plain ? 'text-amber-300' : 'text-gray-500'}`}>
            {text.length} characters · {text.segments} part{text.segments === 1 ? '' : 's'}{text.plain ? '' : ' · Unicode'}
          </span>
          <CopyButton text={text.ghlText} />
        </span>
      </div>
      <p className="mt-1 whitespace-pre-wrap break-words text-sm text-gray-200">
        {link ? text.text.replace(/\{\{\s*capture_link\s*}}/gi, link) : text.text}
      </p>
    </li>
  )
}

function CopyButton({ text, label = 'Copy' }: { text: string; label?: string }) {
  const [state, setState] = useState<'idle' | 'done' | 'failed'>('idle')
  return (
    <button
      type="button"
      className="rounded border border-white/10 px-2 py-0.5 text-[11px] text-gray-300 hover:bg-white/5"
      onClick={() => navigator.clipboard.writeText(text).then(() => setState('done'), () => setState('failed'))
        .finally(() => setTimeout(() => setState('idle'), 1500))}
    >
      {state === 'done' ? 'Copied' : state === 'failed' ? 'Copy failed' : label}
    </button>
  )
}

function Recipe({ steps }: { steps: string[] }) {
  const field = /\{\{\s*custom_values\.[^}]+}}/
  return (
    <ol className="mt-2 list-decimal space-y-1 pl-5 text-gray-300">
      {steps.map((s, i) => {
        const m = s.match(field)
        return (
          <li key={i} className="break-words">
            {s}{m && <span className="ml-2 inline-block"><CopyButton text={m[0]} label="Copy field" /></span>}
          </li>
        )
      })}
    </ol>
  )
}

const pushSchema = z.object({ confirmOverwrite: z.boolean() })
type PushValues = z.infer<typeof pushSchema>
const pushResolver: Resolver<PushValues> = async (values) => {
  const parsed = pushSchema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

function GhlPushForm({ assetId, data, onPushed }: { assetId: number; data: SmsOptions; onPushed: (r: SmsPushResult) => void }) {
  const mustConfirm = !!data.holder && !data.holder.thisDraft && data.holder.active
  const { register, handleSubmit, watch } = useForm<PushValues>({ resolver: pushResolver, defaultValues: { confirmOverwrite: false } })
  const push = useMutation({ mutationFn: (v: PushValues) => pushSmsToGhl(assetId, v.confirmOverwrite), onSuccess: onPushed })
  const confirmed = watch('confirmOverwrite')
  return (
    <form className="space-y-2" onSubmit={handleSubmit((v) => push.mutate(v))}>
      <p className="text-xs text-gray-400">
        Writes the texts into the custom values {data.slotPrefix} 1{data.texts.length > 1 ? `–${data.texts.length}` : ''} (and {data.slotPrefix} campaign).
        Nothing is sent until contacts get the tag “{data.startTag}” in GHL.
      </p>
      {mustConfirm && (
        <label className="flex items-start gap-2 rounded-lg border border-amber-500/30 bg-amber-500/10 p-2 text-xs text-amber-200">
          <input type="checkbox" className="mt-0.5" {...register('confirmOverwrite')} />
          <span>“{data.holder!.campaign}” is still within its {data.holder!.dripDays}-day drip. Contacts in it get this campaign's texts
            from their next step on. Replace it anyway.</span>
        </label>
      )}
      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className="btn-primary" disabled={push.isPending || (mustConfirm && !confirmed)}>
          {push.isPending ? 'Pushing…' : data.holder?.thisDraft ? 'Push to GHL again' : 'Push to GHL'}
        </button>
        {push.isError && <span role="alert" className="break-words text-xs text-red-300">{apiErrorMessage(push.error, 'Could not push the texts')}</span>}
      </div>
    </form>
  )
}

/** When the push ran: a failed push has no deployedAt, so fall back to the time it stored. */
const pushedAt = (d: SmsPushResult['deployment']): string | null => {
  const at = (d.settings as Record<string, unknown> | null | undefined)?.pushedAt
  return d.deployedAt ?? (typeof at === 'string' ? at : null)
}

/** The outcome of a push; {@code earlier} marks one saved from before this visit, not the one just made. */
function PushResult({ deployment, notes, earlier }: { deployment: SmsPushResult['deployment']; notes: string[]; earlier: boolean }) {
  const ok = deployment.status === 'ACCEPTED'
  const at = pushedAt(deployment)
  const title = ok ? `${deployment.scheduledCount ?? 0} texts are in GHL`
    : earlier ? 'The last push of this draft didn\'t reach GHL' : 'Not every text reached GHL'
  return (
    <div className={`rounded-lg border p-3 text-xs ${ok ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-200' : 'border-red-500/30 bg-red-500/10 text-red-200'}`}>
      <p className="text-sm text-white">
        {title}
        {at && <span className="text-xs text-gray-400"> · {new Date(at).toLocaleString()}</span>}
      </p>
      {!ok && earlier && <p className="mt-1 text-gray-300">This is an earlier attempt. Push again to retry: slots already in GHL are updated, not created twice.</p>}
      {deployment.errorMessage && <p className="mt-1 break-words text-amber-300">{deployment.errorMessage}</p>}
      {notes.map((n) => <p key={n} className="mt-1 break-words text-amber-200">{n}</p>)}
    </div>
  )
}

function ManyChatSection({ assetId, companyId, data, onDone }: { assetId: number; companyId: number; data: SmsOptions; onDone: () => void }) {
  const [result, setResult] = useState<SmsManyChatPushResult | null>(null)
  const push = useMutation({ mutationFn: () => pushSmsToManyChat(assetId), onSuccess: (r) => { setResult(r); onDone() } })
  const mc = data.manyChat
  const here = mc.lastPushAssetId === assetId
  return (
    <div className="space-y-2 rounded-lg border border-white/10 p-3 text-xs">
      <p className="text-sm font-medium text-white">ManyChat (optional)</p>
      {!mc.connected ? (
        <p className="text-gray-400">
          To broadcast these texts from the customer's ManyChat instead, connect its API key in{' '}
          <Link to={`/integrations?companyId=${companyId}&connect=MANYCHAT`} className="text-brand-glow underline">Integrations</Link>.
        </p>
      ) : (
        <>
          <p className="break-words text-gray-400">
            Connected to {mc.pageName ?? 'ManyChat'} (key ••••{mc.keyLast4}). Writes the texts into the bot fields {mc.fields.join(', ')}.
            {mc.lastPushAt && ` Last push: ${new Date(mc.lastPushAt).toLocaleString()}${here ? ' (this campaign)' : ''}.`}
          </p>
          <div className="flex flex-wrap items-center gap-3">
            <button type="button" className="btn-ghost" disabled={push.isPending} onClick={() => push.mutate()}>
              {push.isPending ? 'Pushing…' : 'Push to ManyChat bot fields'}
            </button>
            {push.isError && <span role="alert" className="break-words text-red-300">{apiErrorMessage(push.error, 'Could not push to ManyChat')}</span>}
          </div>
          {result && (
            <div className="rounded-lg border border-emerald-500/30 bg-emerald-500/10 p-2 text-emerald-200">
              <p>{result.fields.length} bot fields set{result.pageName ? ` in ${result.pageName}` : ''}.</p>
              {result.notes.map((n) => <p key={n} className="mt-1 text-amber-200">{n}</p>)}
            </div>
          )}
          {(result || here) && mc.recipe.length > 0 && (
            <ol className="list-decimal space-y-1 pl-5 text-gray-300">{mc.recipe.map((s, i) => <li key={i} className="break-words">{s}</li>)}</ol>
          )}
        </>
      )}
    </div>
  )
}
