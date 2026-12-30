import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { GlassCard } from '../../components/ui/GlassCard'
import RequireRole from '../../app/guards/RequireRole'
import { apiErrorMessage } from '../../lib/api'
import type { LeadCapture } from '../../lib/types'
import { getLeadCapture, saveLeadCapture } from './integrationsApi'

const https = (v: string) => v === '' || /^https:\/\/[A-Za-z0-9.-]+(:\d+)?(\/\S*)?$/.test(v)

// Mirrors LeadCaptureService.save's checks; the backend checks again.
const schema = z.object({
  mode: z.enum(['NONE', 'GHL_FORM', 'MANYCHAT']),
  formId: z.string().max(64),
  formUrl: z.string().trim().max(512).refine(https, 'Use an https:// link'),
  manyChatUrl: z.string().trim().max(512).refine(https, 'Use an https:// link'),
}).superRefine((v, ctx) => {
  if (v.mode === 'GHL_FORM' && !v.formId && !v.formUrl) ctx.addIssue({ code: 'custom', path: ['formId'], message: 'Choose a form or paste its link' })
  if (v.mode === 'GHL_FORM' && v.formId && v.formUrl) ctx.addIssue({ code: 'custom', path: ['formUrl'], message: 'Choose a form or paste a link, not both' })
  if (v.mode === 'MANYCHAT' && !v.manyChatUrl) ctx.addIssue({ code: 'custom', path: ['manyChatUrl'], message: 'Paste the ManyChat link' })
})
type Values = z.infer<typeof schema>
const resolver: Resolver<Values> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

const toForm = (d: LeadCapture): Values => ({
  mode: d.mode, formId: d.formId ?? '', formUrl: d.formUrl ?? '', manyChatUrl: d.manyChatUrl ?? '',
})

/**
 * Where SMS campaigns send people to leave their email and phone: a hosted form in the customer's
 * GHL sub-account (the default), or a ManyChat link for customers who use ManyChat.
 */
export function LeadCaptureCard({ companyId, onConnectManyChat }: { companyId: number; onConnectManyChat: () => void }) {
  return (
    <GlassCard>
      <h3 className="font-semibold text-white">Lead capture link</h3>
      <p className="mt-1 text-xs text-gray-400">
        Where SMS campaigns send people to leave their email and phone. Either way the details end up on the customer's GHL contact.
      </p>
      <RequireRole allow={['OWNER', 'ADMIN']} fallback={<p className="mt-3 text-sm text-gray-400">Only the owner or an admin can manage this.</p>}>
        <CaptureBody companyId={companyId} onConnectManyChat={onConnectManyChat} />
      </RequireRole>
    </GlassCard>
  )
}

function CaptureBody({ companyId, onConnectManyChat }: { companyId: number; onConnectManyChat: () => void }) {
  const qc = useQueryClient()
  const key = ['customers', companyId, 'lead-capture']
  const q = useQuery<LeadCapture>({ queryKey: key, queryFn: () => getLeadCapture(companyId) })
  if (q.isLoading) return <p className="mt-3 text-sm text-gray-400">Loading…</p>
  if (q.isError) return <p className="mt-3 text-sm text-red-300">{apiErrorMessage(q.error, 'Could not load the lead capture link')}</p>
  if (!q.data) return null
  return <CaptureForm companyId={companyId} data={q.data} onSaved={(d) => qc.setQueryData(key, d)} onConnectManyChat={onConnectManyChat} />
}

function CaptureForm({ companyId, data, onSaved, onConnectManyChat }: {
  companyId: number; data: LeadCapture; onSaved: (d: LeadCapture) => void; onConnectManyChat: () => void
}) {
  const [saved, setSaved] = useState(false)
  const [copied, setCopied] = useState(false)
  const { register, handleSubmit, reset, watch, formState: { errors, isDirty } } = useForm<Values>({ resolver, defaultValues: toForm(data) })
  useEffect(() => reset(toForm(data)), [data, reset])
  const save = useMutation({
    mutationFn: (v: Values) => saveLeadCapture(companyId, {
      mode: v.mode,
      formId: v.formId || null,
      formUrl: v.formUrl.trim() || null,
      manyChatUrl: v.manyChatUrl.trim() || null,
    }),
    onSuccess: (d) => { onSaved(d); setSaved(true) },
  })
  const mode = watch('mode')
  const recipe = mode === 'MANYCHAT' ? data.manyChatRecipe : mode === 'GHL_FORM' ? data.ghlRecipe : []

  return (
    <form className="mt-3 space-y-3 text-sm" onSubmit={handleSubmit((v) => { setSaved(false); save.mutate(v) })}>
      <fieldset className="space-y-1">
        <legend className="sr-only">Lead capture mode</legend>
        {([['NONE', 'Off: texts don\'t ask people to tap a link'], ['GHL_FORM', 'GHL form (default)'], ['MANYCHAT', 'ManyChat link']] as const).map(([value, label]) => (
          <label key={value} className="flex items-center gap-2 text-gray-200">
            <input type="radio" value={value} {...register('mode')} /> {label}
          </label>
        ))}
      </fieldset>

      {mode === 'GHL_FORM' && (
        <div className="space-y-2">
          {!data.live && !data.formsProblem && <p className="text-xs text-gray-500">Demo connection: the forms are simulated.</p>}
          {data.formsProblem && <p className="break-words text-xs text-amber-300">{data.formsProblem}. You can still paste the form's link.</p>}
          <label className="label" htmlFor={`capture-form-${companyId}`}>Form</label>
          <select id={`capture-form-${companyId}`} className="input" {...register('formId')}>
            <option value="">{data.forms.length ? '— Choose a form —' : 'No forms found'}</option>
            {data.forms.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}
          </select>
          {errors.formId && <p className="text-xs text-red-300">{errors.formId.message}</p>}
          <label className="label" htmlFor={`capture-url-${companyId}`}>…or paste the form's link</label>
          <input id={`capture-url-${companyId}`} className="input" placeholder="https://forms.yourdomain.com/…" {...register('formUrl')} />
          {errors.formUrl && <p className="text-xs text-red-300">{errors.formUrl.message}</p>}
        </div>
      )}

      {mode === 'MANYCHAT' && (
        <div className="space-y-2">
          <p className="text-xs text-gray-500">
            {data.manyChatConnected
              ? 'ManyChat is connected for this customer (see the connections above).'
              : <>ManyChat isn't connected for this customer. The link works without the API key; the key is only needed to push texts
                into ManyChat bot fields.{' '}
                <button type="button" className="text-brand-glow underline" onClick={onConnectManyChat}>Connect ManyChat</button></>}
          </p>
          <label className="label" htmlFor={`capture-mc-${companyId}`}>ManyChat ref link</label>
          <input id={`capture-mc-${companyId}`} className="input" placeholder="https://m.me/yourpage?ref=…" {...register('manyChatUrl')} />
          {errors.manyChatUrl && <p className="text-xs text-red-300">{errors.manyChatUrl.message}</p>}
        </div>
      )}

      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className="btn-primary" disabled={save.isPending || !isDirty}>{save.isPending ? 'Saving…' : 'Save'}</button>
        {saved && !isDirty && <span className="text-xs text-emerald-300">Saved</span>}
        {save.isError && <span role="alert" className="break-words text-xs text-red-300">{apiErrorMessage(save.error, 'Could not save')}</span>}
      </div>

      {data.exampleLink && !isDirty && (
        <div className="space-y-1 rounded-lg bg-white/[0.03] p-2 text-xs">
          <p className="text-gray-500">Link for a campaign called “Example campaign”:</p>
          <p className="break-all text-gray-200">{data.exampleLink}</p>
          <button type="button" className="rounded border border-white/10 px-2 py-0.5 text-[11px] text-gray-300 hover:bg-white/5"
            onClick={() => navigator.clipboard.writeText(data.exampleLink!).then(() => { setCopied(true); setTimeout(() => setCopied(false), 1500) }, () => {})}>
            {copied ? 'Copied' : 'Copy'}
          </button>
        </div>
      )}

      {recipe.length > 0 && (
        <details className="text-xs">
          <summary className="cursor-pointer text-brand-glow">{mode === 'MANYCHAT' ? 'How to set up the ManyChat flow' : 'How to set up the GHL form'}</summary>
          <ol className="mt-2 list-decimal space-y-1 pl-5 text-gray-300">{recipe.map((s, i) => <li key={i} className="break-words">{s}</li>)}</ol>
        </details>
      )}
    </form>
  )
}
