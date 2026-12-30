import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { GlassCard } from '../../components/ui/GlassCard'
import RequireRole from '../../app/guards/RequireRole'
import { apiErrorMessage } from '../../lib/api'
import type { ManyChatStatus } from '../../lib/types'
import { connectManyChat, disconnectManyChat, getManyChat } from './integrationsApi'

// Mirrors ManyChatController.ConnectRequest.
const schema = z.object({ apiKey: z.string().trim().min(1, 'Paste the API key').max(500, 'That is too long for a ManyChat key') })
type Values = z.infer<typeof schema>
const resolver: Resolver<Values> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

const manyChatKey = (companyId: number) => ['customers', companyId, 'manychat']

/** The customer's ManyChat connection (the key is never sent back, only its last 4 characters). */
export function useManyChat(companyId: number | null) {
  return useQuery<ManyChatStatus>({
    queryKey: manyChatKey(companyId ?? 0),
    queryFn: () => getManyChat(companyId!),
    enabled: companyId !== null,
  })
}

/** Everything that shows whether ManyChat is connected: this card, the lead capture card, the SMS panels. */
function useRefreshManyChat(companyId: number) {
  const qc = useQueryClient()
  return (status?: ManyChatStatus) => {
    if (status) qc.setQueryData(manyChatKey(companyId), status)
    else qc.invalidateQueries({ queryKey: manyChatKey(companyId) })
    qc.invalidateQueries({ queryKey: ['customers', companyId, 'lead-capture'] })
    qc.invalidateQueries({ queryKey: ['sms-options'] })
  }
}

/** The API key field; the key is checked with ManyChat before it's stored. */
function KeyForm({ companyId, replacing, onSaved, onCancel }: {
  companyId: number; replacing: boolean; onSaved: () => void; onCancel?: () => void
}) {
  const refresh = useRefreshManyChat(companyId)
  const [error, setError] = useState<string | null>(null)
  const { register, handleSubmit, reset, formState: { errors } } = useForm<Values>({ resolver, defaultValues: { apiKey: '' } })
  const connect = useMutation({
    mutationFn: (v: Values) => connectManyChat(companyId, v.apiKey),
    onSuccess: (s) => { refresh(s); reset({ apiKey: '' }); onSaved() },
    onError: (e) => setError(apiErrorMessage(e, 'Could not connect ManyChat')),
  })
  return (
    <form className="space-y-2" onSubmit={handleSubmit((v) => { setError(null); connect.mutate(v) })}>
      <label className="label" htmlFor={`manychat-key-${companyId}`}>{replacing ? 'New API key' : 'API key *'}</label>
      <input id={`manychat-key-${companyId}`} type="password" autoComplete="off" className="input" placeholder="1234567:abcdef…" {...register('apiKey')} />
      {errors.apiKey && <p className="text-xs text-red-300">{errors.apiKey.message}</p>}
      {error && <p role="alert" className="break-words text-xs text-red-300">{error}</p>}
      <div className="flex flex-wrap items-center gap-2">
        <button type="submit" className="btn-primary" disabled={connect.isPending}>
          {connect.isPending ? 'Checking with ManyChat…' : 'Check and save'}
        </button>
        {onCancel && <button type="button" className="btn-ghost" onClick={onCancel}>Cancel</button>}
      </div>
    </form>
  )
}

/** "+ Connect" → ManyChat: what the key is for, where to find it, and the key field. */
export function ManyChatConnectForm({ companyId, onDone }: { companyId: number; onDone: () => void }) {
  const status = useManyChat(companyId)
  return (
    <div className="space-y-3 text-sm">
      <div className="space-y-1 text-xs text-gray-400">
        <p>Optional. Approved SMS texts can be pushed into the customer's ManyChat bot fields and broadcast from ManyChat, on the
          customer's own Twilio number. GHL stays the default for SMS.</p>
        <p>The key is in the customer's ManyChat → Settings → API (needs a Pro plan). CMO² checks it with ManyChat, stores it
          encrypted and only shows ••••last4.</p>
      </div>
      {status.data?.connected && (
        <p className="text-xs text-amber-300">
          Already connected ({status.data.pageName ?? 'ManyChat account'}, key ••••{status.data.keyLast4}). Saving a new key replaces it.
        </p>
      )}
      <KeyForm companyId={companyId} replacing={!!status.data?.connected} onSaved={onDone} onCancel={onDone} />
    </div>
  )
}

/** The connected ManyChat account in the connections list; nothing when ManyChat isn't connected. */
export function ManyChatConnectionCard({ companyId }: { companyId: number }) {
  const status = useManyChat(companyId)
  const refresh = useRefreshManyChat(companyId)
  const [replacing, setReplacing] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const remove = useMutation({
    mutationFn: () => disconnectManyChat(companyId),
    onSuccess: () => refresh(),
    onError: (e) => setError(apiErrorMessage(e, 'Could not disconnect ManyChat')),
  })

  if (status.isError) {
    return <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(status.error, 'Could not load the ManyChat connection')}</p></GlassCard>
  }
  const s = status.data
  if (!s?.connected) return null
  return (
    <GlassCard>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <div className="flex items-center gap-3">
            <h3 className="font-semibold text-white">ManyChat</h3>
            <span className="inline-flex items-center gap-1.5 text-xs text-gray-300">
              <span className="h-2.5 w-2.5 rounded-full bg-emerald-400" />Connected
            </span>
          </div>
          <p className="mt-1 break-words text-xs text-gray-400">
            {s.pageName ?? 'ManyChat account'} · key ••••{s.keyLast4} · SMS broadcasts
            {s.lastPushAt ? ` · last SMS push ${new Date(s.lastPushAt).toLocaleString()}` : ' · no SMS pushed yet'}
          </p>
        </div>
        <RequireRole allow={['OWNER', 'ADMIN']}>
          <div className="flex items-center gap-2">
            <button className="btn-ghost" onClick={() => { setError(null); setReplacing((v) => !v) }}>
              {replacing ? 'Close' : 'Replace key'}
            </button>
            <button className="text-xs text-gray-400 hover:text-red-300" disabled={remove.isPending}
              onClick={() => { setError(null); remove.mutate() }}>
              {remove.isPending ? 'Disconnecting…' : 'Disconnect'}
            </button>
          </div>
        </RequireRole>
      </div>
      {error && <p role="alert" className="mt-2 break-words text-xs text-red-300">{error}</p>}
      {replacing && (
        <div className="mt-4 max-w-xl">
          <KeyForm companyId={companyId} replacing onSaved={() => setReplacing(false)} onCancel={() => setReplacing(false)} />
        </div>
      )}
    </GlassCard>
  )
}
