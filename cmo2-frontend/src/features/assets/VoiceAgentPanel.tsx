import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem, AssetDeployment, VoiceAgentOptions, VoiceChoice } from '../../lib/types'
import { pushVoiceAgent, voiceAgentOptions } from './assetsApi'

/**
 * An approved Voice AI agent: preview it as GHL will get it, choose the call actions, then create
 * or update the agent in the customer's GHL Voice AI. Without a phone number it answers nobody;
 * adding one needs an explicit confirmation.
 */
export default function VoiceAgentPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const qc = useQueryClient()
  const options = useQuery<VoiceAgentOptions>({ queryKey: ['voice-options', a.id], queryFn: () => voiceAgentOptions(a.id) })
  const refresh = () => {
    onDone()
    qc.invalidateQueries({ queryKey: ['voice-options', a.id] })
  }

  return (
    <div className="mt-4 space-y-3 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Push to the customer's GHL Voice AI</h4>
      {options.isLoading && <p className="text-xs text-gray-500">Loading the customer's agents, numbers and calendars…</p>}
      {options.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(options.error, 'Could not load the Voice AI settings')}</p>}
      {options.data && <VoiceBody assetId={a.id} data={options.data} onDone={refresh} />}
    </div>
  )
}

function VoiceBody({ assetId, data, onDone }: { assetId: number; data: VoiceAgentOptions; onDone: () => void }) {
  return (
    <>
      {!data.live && <p className="text-xs text-gray-500">Demo connection: the agent, numbers and calendars are simulated.</p>}
      {data.listProblems.length > 0 && (
        <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-2 text-xs text-amber-200">
          <p>GoHighLevel refused some lists, so those choices are empty:</p>
          <ul className="mt-1 list-disc pl-4">{data.listProblems.map((p) => <li key={p} className="break-words">{p}</li>)}</ul>
        </div>
      )}
      <Preview data={data} />
      {data.latest?.status === 'ACCEPTED' && <Result deployment={data.latest} data={data} />}
      {data.problem ? (
        <p className="text-xs text-amber-300">{data.problem}. Edit the draft, approve it again, then push it.</p>
      ) : (
        <PushForm key={data.latest?.id ?? 'new'} assetId={assetId} data={data} onDone={onDone} />
      )}
    </>
  )
}

function Preview({ data }: { data: VoiceAgentOptions }) {
  return (
    <div className="space-y-1 rounded-lg bg-white/[0.03] p-3 text-sm">
      <p className="break-words"><span className="text-gray-500">Agent: </span><span className="text-white">{data.agentName ?? '(none)'}</span>
        <span className="text-xs text-gray-500"> · {data.language === 'es' ? 'Spanish' : 'English'}{data.timezone ? ` · ${data.timezone}` : ''}</span></p>
      <p className="break-words text-xs"><span className="text-gray-500">Greeting ({data.welcome?.length ?? 0}/190): </span>
        <span className="text-gray-300">{data.welcome ?? '(none)'}</span></p>
      <p className="break-words text-xs"><span className="text-gray-500">Follow-up SMS: </span>
        <span className="text-gray-300">{data.sms ?? '(none)'}</span></p>
      {data.prompt && (
        <details className="text-xs">
          <summary className="cursor-pointer text-brand-glow">Instructions GHL will get ({data.prompt.length.toLocaleString()} characters)</summary>
          <pre className="mt-2 max-h-72 overflow-auto whitespace-pre-wrap rounded bg-black/30 p-2 text-[11px] text-gray-300">{data.prompt}</pre>
          <p className="mt-1 text-gray-500">The business facts and the rules are added by CMO² from the customer's profile, not written by the AI.</p>
        </details>
      )}
    </div>
  )
}

function Result({ deployment, data }: { deployment: AssetDeployment; data: VoiceAgentOptions }) {
  const s = deployment.settings ?? {}
  const actions = [s.actions?.BOOKING && 'appointment booking', s.actions?.TRANSFER && 'call transfer', s.actions?.SMS && 'follow-up SMS']
    .filter(Boolean).join(', ')
  const name = data.agents.find((x) => x.id === deployment.externalRef)?.name ?? s.agentName
  return (
    <div className="rounded-lg border border-emerald-500/30 bg-emerald-500/10 p-3 text-xs text-emerald-200">
      <p className="text-sm text-white">In GHL as “{name}” <span className="text-xs text-gray-400">({deployment.externalRef})</span></p>
      <p className="mt-1">
        {s.inboundNumber ? <>Answering real calls on <span className="font-semibold">{s.inboundNumber}</span>.</>
          : <>Not answering calls yet: make a test call in GHL (AI Agents → Voice AI), then attach a number there or below.</>}
      </p>
      <p className="mt-1">Call actions: {actions || 'none'}{s.workflowIds?.length ? ` · ${s.workflowIds.length} workflow(s) after each call` : ''}.</p>
      {deployment.errorMessage && <p className="mt-1 text-amber-300">{deployment.errorMessage}</p>}
    </div>
  )
}

const E164 = /^\+[1-9][0-9]{9,14}$/

const pushSchema = z.object({
  agentId: z.string(),
  agentName: z.string().trim().min(1, 'Name the agent').max(40, 'At most 40 characters'),
  patienceLevel: z.enum(['low', 'medium', 'high']),
  maxCallMinutes: z.coerce.number().int().min(3).max(15),
  notifyAdmins: z.boolean(),
  booking: z.boolean(),
  calendarId: z.string(),
  daysOffered: z.coerce.number().int().min(1, '1 to 30').max(30, '1 to 30'),
  slotsPerDay: z.coerce.number().int().min(1, '1 to 10').max(10, '1 to 10'),
  hoursBetweenSlots: z.coerce.number().int().min(1, '1 to 24').max(24, '1 to 24'),
  transfer: z.boolean(),
  transferNumber: z.string().trim(),
  followUpSms: z.boolean(),
  workflows: z.boolean(),
  workflowIds: z.array(z.string()).max(10, 'At most 10 workflows'),
  numberMode: z.enum(['NONE', 'SET']),
  inboundNumber: z.string(),
  confirmLive: z.boolean(),
  confirmRetry: z.boolean(),
  voiceId: z.string(),
}).superRefine((v, ctx) => {
  if (v.booking && !v.calendarId) ctx.addIssue({ code: 'custom', path: ['calendarId'], message: 'Choose a calendar' })
  if (v.transfer && !E164.test(v.transferNumber)) {
    ctx.addIssue({ code: 'custom', path: ['transferNumber'], message: 'International form, e.g. +15551234567' })
  }
  if (v.workflows && v.workflowIds.length === 0) ctx.addIssue({ code: 'custom', path: ['workflowIds'], message: 'Choose at least one workflow' })
  if (v.numberMode === 'SET' && !v.inboundNumber) ctx.addIssue({ code: 'custom', path: ['inboundNumber'], message: 'Choose a number' })
  if (v.numberMode === 'SET' && !v.confirmLive) {
    ctx.addIssue({ code: 'custom', path: ['confirmLive'], message: 'Confirm that the agent will answer real calls' })
  }
})
type PushValues = z.infer<typeof pushSchema>

const pushResolver: Resolver<PushValues> = async (values) => {
  const parsed = pushSchema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

function PushForm({ assetId, data, onDone }: { assetId: number; data: VoiceAgentOptions; onDone: () => void }) {
  const latest = data.latest
  const pushed = latest?.status === 'ACCEPTED' ? latest : null
  const s = pushed?.settings ?? {}
  const unconfirmed = latest?.status === 'UNCONFIRMED'
  const { register, handleSubmit, watch, formState: { errors } } = useForm<PushValues>({
    resolver: pushResolver,
    defaultValues: {
      agentId: pushed?.externalRef ?? '',
      agentName: s.agentName ?? data.agentName ?? '',
      patienceLevel: s.patienceLevel ?? 'medium',
      maxCallMinutes: s.maxCallMinutes ?? 5,
      notifyAdmins: s.notifyAdmins ?? true,
      booking: pushed ? s.booking != null : data.calendars.length > 0,
      calendarId: s.booking?.calendarId ?? (data.calendars.length === 1 ? data.calendars[0].id : ''),
      daysOffered: s.booking?.daysOffered ?? 7,
      slotsPerDay: s.booking?.slotsPerDay ?? 3,
      hoursBetweenSlots: s.booking?.hoursBetweenSlots ?? 1,
      transfer: pushed ? s.transferNumber != null : data.defaultTransferNumber != null,
      transferNumber: s.transferNumber ?? data.defaultTransferNumber ?? '',
      followUpSms: s.followUpSms ?? false,
      workflows: (s.workflowIds?.length ?? 0) > 0,
      workflowIds: s.workflowIds ?? [],
      numberMode: 'NONE',
      inboundNumber: '',
      confirmLive: false,
      confirmRetry: false,
      voiceId: s.voiceId ?? '',
    },
  })
  const push = useMutation({
    mutationFn: (v: PushValues) => pushVoiceAgent(assetId, {
      agentId: v.agentId || null,
      agentName: v.agentName,
      patienceLevel: v.patienceLevel,
      maxCallMinutes: v.maxCallMinutes,
      notifyAdmins: v.notifyAdmins,
      inboundNumber: v.numberMode === 'SET' ? v.inboundNumber : null,
      confirmLive: v.numberMode === 'SET' && v.confirmLive,
      booking: v.booking ? { calendarId: v.calendarId, daysOffered: v.daysOffered, slotsPerDay: v.slotsPerDay, hoursBetweenSlots: v.hoursBetweenSlots } : null,
      transferNumber: v.transfer ? v.transferNumber : null,
      followUpSms: v.followUpSms,
      workflowIds: v.workflows ? v.workflowIds : [],
      confirmRetry: v.confirmRetry,
      voiceId: v.voiceId || null,
    }),
    onSuccess: onDone,
  })
  const w = watch()
  const id = (f: string) => `voice-${f}-${assetId}`

  return (
    <form className="space-y-3" onSubmit={handleSubmit((v) => push.mutate(v))}>
      {latest && latest.status !== 'ACCEPTED' && latest.errorMessage && (
        <p className="text-xs text-amber-300">Last attempt: {latest.errorMessage}</p>
      )}

      <div className="grid gap-3 sm:grid-cols-2">
        <div>
          <label className="label" htmlFor={id('agent')}>Agent in GHL</label>
          <select id={id('agent')} className="input h-9 py-0 text-sm" {...register('agentId')}>
            <option value="">Create a new agent</option>
            {/* The agent pushed from here stays selectable even when GHL's list doesn't include it. */}
            {pushed?.externalRef && !data.agents.some((o) => o.id === pushed.externalRef) && (
              <option value={pushed.externalRef}>Update “{s.agentName ?? pushed.externalRef}” (pushed from CMO²)</option>
            )}
            {data.agents.map((o) => <option key={o.id} value={o.id}>Update “{o.name}”</option>)}
          </select>
        </div>
        <div>
          <label className="label" htmlFor={id('name')}>Agent name</label>
          <input id={id('name')} className="input h-9 text-sm" maxLength={40} {...register('agentName')} />
          {errors.agentName && <p className="mt-1 text-xs text-red-300">{errors.agentName.message}</p>}
        </div>
        <div>
          <label className="label" htmlFor={id('patience')}>Patience with pauses</label>
          <select id={id('patience')} className="input h-9 py-0 text-sm" {...register('patienceLevel')}>
            <option value="low">Low: replies quickly</option>
            <option value="medium">Medium</option>
            <option value="high">High: waits longer</option>
          </select>
        </div>
        <div>
          <label className="label" htmlFor={id('minutes')}>Longest call</label>
          <select id={id('minutes')} className="input h-9 py-0 text-sm" {...register('maxCallMinutes')}>
            {[3, 5, 7, 10, 15].map((m) => <option key={m} value={m}>{m} minutes</option>)}
          </select>
        </div>
      </div>
      <VoicePicker
        id={id('voice')}
        voices={data.voices}
        keptId={s.voiceId}
        chosen={w.voiceId}
        field={register('voiceId')}
      />
      <label className="flex items-center gap-2 text-xs text-gray-300">
        <input type="checkbox" {...register('notifyAdmins')} /> Email the sub-account admins a summary after each call
      </label>

      <fieldset className="space-y-2 rounded-lg border border-white/10 p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-gray-400">What the agent can do</legend>

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('booking')} /> Book appointments</label>
        {w.booking && (
          data.calendars.length === 0 ? <p className="pl-6 text-xs text-amber-300">This sub-account has no calendars: add one in GHL, then reload.</p> : (
            <div className="grid gap-2 pl-6 sm:grid-cols-4">
              <div className="sm:col-span-4">
                <select aria-label="Calendar" className="input h-9 py-0 text-sm" {...register('calendarId')}>
                  <option value="">Choose a calendar…</option>
                  {data.calendars.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
                </select>
                {errors.calendarId && <p className="mt-1 text-xs text-red-300">{errors.calendarId.message}</p>}
              </div>
              <NumberField label="Days offered" field={register('daysOffered')} error={errors.daysOffered?.message} />
              <NumberField label="Slots a day" field={register('slotsPerDay')} error={errors.slotsPerDay?.message} />
              <NumberField label="Hours between" field={register('hoursBetweenSlots')} error={errors.hoursBetweenSlots?.message} />
            </div>
          )
        )}

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('transfer')} /> Transfer to a person</label>
        {w.transfer && (
          <div className="pl-6">
            <input aria-label="Transfer number" className="input h-9 text-sm" placeholder="+15551234567" {...register('transferNumber')} />
            {errors.transferNumber && <p className="mt-1 text-xs text-red-300">{errors.transferNumber.message}</p>}
            <p className="mt-1 text-[11px] text-gray-500">When the caller asks for a person, or as the draft's "Transfer when" line says.</p>
          </div>
        )}

        <label className="flex items-center gap-2 text-sm text-gray-200">
          <input type="checkbox" disabled={data.smsProblem != null} {...register('followUpSms')} /> Text a follow-up SMS
        </label>
        {data.smsProblem ? <p className="pl-6 text-xs text-gray-500">{data.smsProblem}.</p>
          : w.followUpSms && <p className="pl-6 text-[11px] text-gray-500">Sends the approved SMS text. The sub-account needs an SMS-capable number.</p>}

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('workflows')} /> Run workflows after the call</label>
        {w.workflows && (
          data.workflows.length === 0 ? <p className="pl-6 text-xs text-amber-300">No workflows found in this sub-account.</p> : (
            <div className="max-h-40 space-y-1 overflow-auto pl-6">
              {data.workflows.map((o) => (
                <label key={o.id} className="flex items-center gap-2 text-xs text-gray-300">
                  <input type="checkbox" value={o.id} {...register('workflowIds')} /> {o.name}
                </label>
              ))}
              {errors.workflowIds && <p className="text-xs text-red-300">{errors.workflowIds.message}</p>}
            </div>
          )
        )}
      </fieldset>

      <fieldset className="space-y-2 rounded-lg border border-white/10 p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-gray-400">Phone number</legend>
        <label className="flex items-start gap-2 text-sm text-gray-200">
          <input type="radio" value="NONE" className="mt-1" {...register('numberMode')} />
          <span>{pushed?.settings?.inboundNumber ? `Keep ${pushed.settings.inboundNumber}` : "None yet: I'll attach it in GHL after a test call"}</span>
        </label>
        <label className="flex items-start gap-2 text-sm text-gray-200">
          <input type="radio" value="SET" className="mt-1" disabled={data.numbers.length === 0} {...register('numberMode')} />
          <span>Answer calls on a number now{data.numbers.length === 0 && <span className="text-xs text-gray-500"> (no voice numbers in this sub-account)</span>}</span>
        </label>
        {w.numberMode === 'SET' && (
          <div className="space-y-2 pl-6">
            <select aria-label="Phone number" className="input h-9 py-0 text-sm" {...register('inboundNumber')}>
              <option value="">Choose a number…</option>
              {data.numbers.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
            </select>
            {errors.inboundNumber && <p className="text-xs text-red-300">{errors.inboundNumber.message}</p>}
            <label className="flex items-start gap-2 rounded-lg border border-amber-500/30 bg-amber-500/10 p-2 text-xs text-amber-200">
              <input type="checkbox" className="mt-0.5" {...register('confirmLive')} />
              <span>This agent will answer real calls on {w.inboundNumber || 'this number'} as soon as it's pushed.</span>
            </label>
            {errors.confirmLive && <p className="text-xs text-red-300">{errors.confirmLive.message}</p>}
          </div>
        )}
      </fieldset>

      {unconfirmed && (
        <label className="flex items-start gap-2 text-xs text-amber-200">
          <input type="checkbox" className="mt-0.5" {...register('confirmRetry')} />
          <span>I checked the customer's Voice AI agents; push again (an agent with this name is updated instead of created twice).</span>
        </label>
      )}

      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className="btn-primary" disabled={push.isPending}>
          {push.isPending ? 'Pushing…' : w.agentId ? 'Update the agent in GHL' : 'Create the agent in GHL'}
        </button>
        {push.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(push.error, 'Could not push the agent')}</p>}
      </div>
    </form>
  )
}

/** The agent's voice: GHL's default or one of its voices, with GHL's sample to listen to. */
function VoicePicker({ id, voices, keptId, chosen, field }: {
  id: string
  voices: VoiceChoice[]
  keptId?: string
  chosen: string
  field: ReturnType<ReturnType<typeof useForm<PushValues>>['register']>
}) {
  const label = (v: VoiceChoice) => [v.name, v.gender, v.accent].filter(Boolean).join(' · ') + (v.recommended ? ' (recommended)' : '')
  const current = voices.find((v) => v.id === chosen)
  return (
    <div>
      <label className="label" htmlFor={id}>Voice</label>
      <div className="flex flex-wrap items-center gap-2">
        <select id={id} className="input h-9 min-w-0 flex-1 py-0 text-sm" {...field}>
          <option value="">GHL's default voice</option>
          {/* A voice chosen earlier stays selectable even when GHL no longer lists it. */}
          {keptId && !voices.some((v) => v.id === keptId) && <option value={keptId}>The voice chosen last time</option>}
          {voices.map((v) => <option key={v.id} value={v.id}>{label(v)}</option>)}
        </select>
        {current?.previewUrl && /^https:\/\//.test(current.previewUrl) && (
          <audio key={current.id} controls preload="none" src={current.previewUrl} className="h-9 max-w-full" aria-label={`Sample of ${current.name}`} />
        )}
      </div>
      {voices.length === 0 && <p className="mt-1 text-[11px] text-gray-500">No voices listed for this language; the agent uses GHL's default.</p>}
    </div>
  )
}

function NumberField({ label, field, error }: { label: string; field: ReturnType<ReturnType<typeof useForm<PushValues>>['register']>; error?: string }) {
  return (
    <div>
      <label className="text-[11px] text-gray-400">{label}
        <input type="number" className="input mt-1 h-9 text-sm" {...field} />
      </label>
      {error && <p className="mt-1 text-xs text-red-300">{error}</p>}
    </div>
  )
}
