import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem, AssetDeployment, ChatAgentOptions, ChatAgentSettings } from '../../lib/types'
import { chatAgentOptions, pushChatAgent } from './assetsApi'

/**
 * An approved chatbot script: preview it as GHL will get it, choose the channels, mode and
 * actions, then create or update the agent in the customer's GHL Conversation AI, with its FAQ
 * in a knowledge base. Auto-pilot replies to real contacts on its own, so it needs a confirmation.
 */
export default function ChatAgentPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const qc = useQueryClient()
  const options = useQuery<ChatAgentOptions>({ queryKey: ['chat-options', a.id], queryFn: () => chatAgentOptions(a.id) })
  const refresh = () => {
    onDone()
    qc.invalidateQueries({ queryKey: ['chat-options', a.id] })
  }

  return (
    <div className="mt-4 space-y-3 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Push to the customer's GHL Conversation AI</h4>
      {options.isLoading && <p className="text-xs text-gray-500">Loading the customer's chat agents, calendars and users…</p>}
      {options.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(options.error, 'Could not load the Conversation AI settings')}</p>}
      {options.data && <ChatBody assetId={a.id} data={options.data} onDone={refresh} />}
    </div>
  )
}

const settingsOf = (d: AssetDeployment | null | undefined) => (d?.settings ?? {}) as unknown as ChatAgentSettings

function ChatBody({ assetId, data, onDone }: { assetId: number; data: ChatAgentOptions; onDone: () => void }) {
  return (
    <>
      {!data.live && <p className="text-xs text-gray-500">Demo connection: the agent, knowledge base and calendars are simulated.</p>}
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

function Preview({ data }: { data: ChatAgentOptions }) {
  return (
    <div className="space-y-1 rounded-lg bg-white/[0.03] p-3 text-sm">
      <p className="break-words"><span className="text-gray-500">Agent: </span><span className="text-white">{data.botName ?? '(none)'}</span>
        <span className="text-xs text-gray-500"> · {data.language === 'es' ? 'Spanish' : 'English'}</span></p>
      <p className="break-words text-xs"><span className="text-gray-500">First message: </span>
        <span className="text-gray-300">{data.greeting ?? '(none)'}</span></p>
      {data.handoffWhen && <p className="break-words text-xs"><span className="text-gray-500">Hands over when: </span><span className="text-gray-300">{data.handoffWhen}</span></p>}
      {data.faqs.length > 0 && (
        <details className="text-xs">
          <summary className="cursor-pointer text-brand-glow">FAQ ({data.faqs.length} questions)</summary>
          <dl className="mt-2 space-y-2">
            {data.faqs.map((f) => (
              <div key={f.question}>
                <dt className="break-words font-medium text-gray-200">{f.question}</dt>
                <dd className="break-words text-gray-400">{f.answer}</dd>
              </div>
            ))}
          </dl>
        </details>
      )}
      {data.prompt && (
        <details className="text-xs">
          <summary className="cursor-pointer text-brand-glow">Prompt GHL will get ({data.prompt.length.toLocaleString()} characters)</summary>
          <pre className="mt-2 max-h-72 overflow-auto whitespace-pre-wrap rounded bg-black/30 p-2 text-[11px] text-gray-300">{data.prompt}</pre>
          <p className="mt-1 text-gray-500">The business facts and the rules are added by CMO² from the customer's profile, not written by the AI.
            If the FAQ can't go to a knowledge base, it's added to the prompt instead.</p>
        </details>
      )}
    </div>
  )
}

const MODE_TEXT: Record<string, string> = {
  off: 'Off: saved in GHL, replies to nobody',
  suggestive: 'Suggestive: drafts replies the team sends',
  'auto-pilot': 'Auto-pilot: replies to contacts on its own',
}

function Result({ deployment, data }: { deployment: AssetDeployment; data: ChatAgentOptions }) {
  const s = settingsOf(deployment)
  const actions = [s.actions?.BOOKING && 'appointment booking', s.actions?.HANDOVER && 'human handover',
    s.actions?.STOP && 'stop when done', s.actions?.WORKFLOW && 'workflows'].filter(Boolean).join(', ')
  const name = data.agents.find((x) => x.id === deployment.externalRef)?.name ?? s.agentName
  return (
    <div className="rounded-lg border border-emerald-500/30 bg-emerald-500/10 p-3 text-xs text-emerald-200">
      <p className="break-words text-sm text-white">In GHL as “{name}” <span className="text-xs text-gray-400">({deployment.externalRef})</span></p>
      <p className="mt-1">{MODE_TEXT[s.mode ?? 'off']}{s.channels?.length ? ` · ${s.channels.map(channelLabel).join(', ')}` : ''}.</p>
      <p className="mt-1">
        {s.knowledgeBaseId ? `FAQ: ${s.faqCount ?? 0} questions in a CMO² knowledge base.` : 'FAQ: in the prompt (no knowledge base).'}
        {' '}Actions: {actions || 'none'}.
      </p>
      {deployment.errorMessage && <p className="mt-1 text-amber-300">{deployment.errorMessage}</p>}
      <p className="mt-2 text-gray-300">
        To answer website visitors, open the sub-account in GHL → Settings → Chat Widget, pick this agent for the widget,
        and add the widget's code to the website (for a CMO² website, paste it into a custom-code element on each page).
      </p>
    </div>
  )
}

const CHANNEL_LABELS: Record<string, string> = {
  WebChat: 'Website chat widget',
  Live_Chat: 'Live chat',
  FB: 'Facebook Messenger',
  IG: 'Instagram DMs',
  SMS: 'SMS',
  WhatsApp: 'WhatsApp',
  Email: 'Email',
}
const channelLabel = (c: string) => CHANNEL_LABELS[c] ?? c

const pushSchema = z.object({
  agentId: z.string(),
  agentName: z.string().trim().min(1, 'Name the agent').max(40, 'At most 40 characters'),
  mode: z.enum(['off', 'suggestive', 'auto-pilot']),
  channels: z.array(z.string()).min(1, 'Pick at least one channel').max(7),
  waitSeconds: z.coerce.number().int().min(0, '0 to 300').max(300, '0 to 300'),
  autoPilotMaxMessages: z.coerce.number().int().min(1, '1 to 100').max(100, '1 to 100'),
  confirmLive: z.boolean(),
  pushFaqs: z.boolean(),
  booking: z.boolean(),
  calendarId: z.string(),
  onlySendLink: z.boolean(),
  handover: z.boolean(),
  handoverUserId: z.string(),
  handoverTag: z.string().trim().max(100, 'At most 100 characters'),
  stopBot: z.boolean(),
  workflows: z.boolean(),
  workflowIds: z.array(z.string()).max(10, 'At most 10 workflows'),
  confirmRetry: z.boolean(),
}).superRefine((v, ctx) => {
  if (v.booking && !v.calendarId) ctx.addIssue({ code: 'custom', path: ['calendarId'], message: 'Choose a calendar' })
  if (v.workflows && v.workflowIds.length === 0) ctx.addIssue({ code: 'custom', path: ['workflowIds'], message: 'Choose at least one workflow' })
  if (v.mode === 'auto-pilot' && !v.confirmLive) {
    ctx.addIssue({ code: 'custom', path: ['confirmLive'], message: 'Confirm that the agent will reply to real contacts' })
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

function PushForm({ assetId, data, onDone }: { assetId: number; data: ChatAgentOptions; onDone: () => void }) {
  const latest = data.latest
  const pushed = latest?.status === 'ACCEPTED' ? latest : null
  const s = pushed ? settingsOf(pushed) : ({} as ChatAgentSettings)
  const unconfirmed = latest?.status === 'UNCONFIRMED'
  const { register, handleSubmit, watch, formState: { errors } } = useForm<PushValues>({
    resolver: pushResolver,
    defaultValues: {
      agentId: pushed?.externalRef ?? '',
      agentName: s.agentName ?? data.botName ?? '',
      mode: s.mode ?? 'suggestive',
      channels: s.channels ?? ['WebChat', 'Live_Chat'],
      waitSeconds: s.waitSeconds ?? 5,
      autoPilotMaxMessages: s.autoPilotMaxMessages ?? 25,
      confirmLive: false,
      pushFaqs: s.pushFaqs ?? true,
      booking: pushed ? s.booking != null : data.calendars.length > 0,
      calendarId: s.booking?.calendarId ?? (data.calendars.length === 1 ? data.calendars[0].id : ''),
      onlySendLink: s.booking?.onlySendLink ?? false,
      handover: s.handover ?? true,
      handoverUserId: s.handoverUserId ?? '',
      handoverTag: s.handoverTags?.[0] ?? 'chat-handover',
      stopBot: s.stopBot ?? true,
      workflows: (s.workflowIds?.length ?? 0) > 0,
      workflowIds: s.workflowIds ?? [],
      confirmRetry: false,
    },
  })
  const push = useMutation({
    mutationFn: (v: PushValues) => pushChatAgent(assetId, {
      agentId: v.agentId || null,
      agentName: v.agentName,
      mode: v.mode,
      channels: v.channels,
      waitSeconds: v.waitSeconds,
      autoPilotMaxMessages: v.autoPilotMaxMessages,
      confirmLive: v.mode === 'auto-pilot' && v.confirmLive,
      pushFaqs: v.pushFaqs,
      booking: v.booking ? { calendarId: v.calendarId, onlySendLink: v.onlySendLink } : null,
      handover: v.handover,
      handoverUserId: v.handover && v.handoverUserId ? v.handoverUserId : null,
      handoverTags: v.handover && v.handoverTag ? [v.handoverTag] : [],
      stopBot: v.stopBot,
      workflowIds: v.workflows ? v.workflowIds : [],
      confirmRetry: v.confirmRetry,
    }),
    onSuccess: onDone,
  })
  const w = watch()
  const id = (f: string) => `chat-${f}-${assetId}`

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
      </div>

      <fieldset className="space-y-2 rounded-lg border border-white/10 p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-gray-400">Channels</legend>
        <div className="grid gap-1 sm:grid-cols-2">
          {data.channels.map((c) => (
            <label key={c} className="flex items-center gap-2 text-sm text-gray-200">
              <input type="checkbox" value={c} {...register('channels')} /> {channelLabel(c)}
            </label>
          ))}
        </div>
        {errors.channels && <p className="text-xs text-red-300">{errors.channels.message}</p>}
        <p className="text-[11px] text-gray-500">Facebook, Instagram, SMS and WhatsApp only work once they're connected in the sub-account.</p>
      </fieldset>

      <fieldset className="space-y-2 rounded-lg border border-white/10 p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-gray-400">Mode</legend>
        {(['off', 'suggestive', 'auto-pilot'] as const).map((m) => (
          <label key={m} className="flex items-start gap-2 text-sm text-gray-200">
            <input type="radio" value={m} className="mt-1" {...register('mode')} /> <span>{MODE_TEXT[m]}</span>
          </label>
        ))}
        {w.mode === 'auto-pilot' && (
          <div className="space-y-2 pl-6">
            <div className="max-w-xs">
              <label className="text-[11px] text-gray-400" htmlFor={id('max')}>Hand back to the team after this many messages</label>
              <input id={id('max')} type="number" className="input mt-1 h-9 text-sm" {...register('autoPilotMaxMessages')} />
              {errors.autoPilotMaxMessages && <p className="mt-1 text-xs text-red-300">{errors.autoPilotMaxMessages.message}</p>}
            </div>
            <label className="flex items-start gap-2 rounded-lg border border-amber-500/30 bg-amber-500/10 p-2 text-xs text-amber-200">
              <input type="checkbox" className="mt-0.5" {...register('confirmLive')} />
              <span>This agent will reply to the customer's real contacts on {w.channels.map(channelLabel).join(', ') || 'the ticked channels'} by itself, as soon as it's pushed.</span>
            </label>
            {errors.confirmLive && <p className="text-xs text-red-300">{errors.confirmLive.message}</p>}
          </div>
        )}
        <div className="max-w-xs">
          <label className="text-[11px] text-gray-400" htmlFor={id('wait')}>Wait before replying (seconds)</label>
          <input id={id('wait')} type="number" className="input mt-1 h-9 text-sm" {...register('waitSeconds')} />
          {errors.waitSeconds && <p className="mt-1 text-xs text-red-300">{errors.waitSeconds.message}</p>}
        </div>
      </fieldset>

      <fieldset className="space-y-2 rounded-lg border border-white/10 p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-gray-400">What the agent can do</legend>

        <label className="flex items-start gap-2 text-sm text-gray-200">
          <input type="checkbox" className="mt-1" {...register('pushFaqs')} />
          <span>Answer from the FAQ ({data.faqs.length} questions)
            <span className="block text-[11px] text-gray-500">Kept in a CMO² knowledge base, updated on every push. FAQs added to it by hand in GHL are removed.</span></span>
        </label>

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('booking')} /> Book appointments</label>
        {w.booking && (
          data.calendars.length === 0 ? <p className="pl-6 text-xs text-amber-300">This sub-account has no calendars: add one in GHL, then reload.</p> : (
            <div className="space-y-2 pl-6">
              <select aria-label="Calendar" className="input h-9 py-0 text-sm" {...register('calendarId')}>
                <option value="">Choose a calendar…</option>
                {data.calendars.map((o) => <option key={o.id} value={o.id}>{o.name}</option>)}
              </select>
              {errors.calendarId && <p className="text-xs text-red-300">{errors.calendarId.message}</p>}
              <label className="flex items-center gap-2 text-xs text-gray-300">
                <input type="checkbox" {...register('onlySendLink')} /> Only send the booking link (don't book in the chat)
              </label>
            </div>
          )
        )}

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('handover')} /> Hand over to a person</label>
        {w.handover && (
          <div className="grid gap-2 pl-6 sm:grid-cols-2">
            <select aria-label="Assign to" className="input h-9 py-0 text-sm" {...register('handoverUserId')}>
              <option value="">Don't assign to anyone</option>
              {data.users.map((o) => <option key={o.id} value={o.id}>Assign to {o.name}</option>)}
            </select>
            <div>
              <input aria-label="Tag the contact" className="input h-9 text-sm" placeholder="Tag, e.g. chat-handover" {...register('handoverTag')} />
              {errors.handoverTag && <p className="mt-1 text-xs text-red-300">{errors.handoverTag.message}</p>}
            </div>
            <p className="text-[11px] text-gray-500 sm:col-span-2">When the contact asks for a person, or as the draft's "Handoff when" line says. A task is created.</p>
          </div>
        )}

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('stopBot')} /> Stop replying when the conversation is over</label>

        <label className="flex items-center gap-2 text-sm text-gray-200"><input type="checkbox" {...register('workflows')} /> Start workflows once the contact shares their details</label>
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

      {unconfirmed && (
        <label className="flex items-start gap-2 text-xs text-amber-200">
          <input type="checkbox" className="mt-0.5" {...register('confirmRetry')} />
          <span>I checked the customer's Conversation AI agents; push again (an agent with this name is updated instead of created twice).</span>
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
