import { useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { GlassCard, PageHeader } from '../../components/ui/GlassCard'
import RequireRole from '../../app/guards/RequireRole'
import { apiErrorMessage } from '../../lib/api'
import { listCompanies } from '../companies/companiesApi'
import {
  approveGate,
  getSession,
  listAgents,
  listGates,
  listSessions,
  produceDeliverables,
  sendMessage,
  startSession,
} from './strategistsApi'
import type {
  Company, ReviewGate, SessionDetail, StrategistAgent, StrategistDeliverables, StrategistSession,
} from '../../lib/types'

const PHASES = [
  { n: 1, label: 'Insights & Brand' },
  { n: 2, label: 'Distribution' },
  { n: 3, label: 'Big Media & Content' },
  { n: 4, label: 'Sales & Operations' },
]

const STATUS_STYLE: Record<StrategistSession['status'], string> = {
  ACTIVE: 'bg-sky-500/15 text-sky-300',
  COMPLETED: 'bg-amber-500/15 text-amber-300',
  APPROVED: 'bg-emerald-500/15 text-emerald-300',
  ARCHIVED: 'bg-white/10 text-gray-400',
}
const STATUS_LABEL: Record<StrategistSession['status'], string> = {
  ACTIVE: 'Chatting',
  COMPLETED: 'Waiting for gate',
  APPROVED: 'In the loop',
  ARCHIVED: 'Archived',
}

/** The stored deliverables: structured sections, or older free text as one block. */
function parseDeliverables(raw: string | null): StrategistDeliverables | null {
  if (!raw || !raw.trim()) return null
  try {
    const v = JSON.parse(raw)
    if (v && Array.isArray(v.deliverables)) return { summary: String(v.summary ?? ''), deliverables: v.deliverables }
  } catch {
    // older free text
  }
  return { summary: '', deliverables: [{ title: 'Deliverables', body: raw }] }
}

export default function StrategistsPage() {
  const qc = useQueryClient()
  const { data: companies } = useQuery<Company[]>({ queryKey: ['companies'], queryFn: listCompanies })
  const activeCompanies = useMemo(() => (companies ?? []).filter((c) => c.status === 'ACTIVE'), [companies])

  // The customer and the open session are kept in the link, so a reload or Back reopens them.
  const [params, setParams] = useSearchParams()
  const wanted = Number(params.get('companyId'))
  const companyId = activeCompanies.find((c) => c.id === wanted)?.id ?? activeCompanies[0]?.id ?? null
  const sessionId = params.get('session') ? Number(params.get('session')) : null
  const go = (company: number | null, session: number | null) => {
    const next = new URLSearchParams(params)
    if (company != null) next.set('companyId', String(company))
    if (session != null) next.set('session', String(session))
    else next.delete('session')
    setParams(next, { replace: session == null })
  }

  const [draft, setDraft] = useState('')
  const [error, setError] = useState<string | null>(null)

  const { data: agents } = useQuery<StrategistAgent[]>({ queryKey: ['agents'], queryFn: listAgents })
  const gates = useQuery<ReviewGate[]>({
    queryKey: ['gates', companyId],
    queryFn: () => listGates(companyId!),
    enabled: companyId !== null,
  })
  const sessions = useQuery<StrategistSession[]>({
    queryKey: ['strategist-sessions', companyId],
    queryFn: () => listSessions(companyId!),
    enabled: companyId !== null,
  })
  const detail = useQuery<SessionDetail>({
    queryKey: ['session', sessionId],
    queryFn: () => getSession(sessionId!),
    enabled: sessionId !== null,
  })
  // A session link from another customer (or one that's gone) isn't shown under this customer.
  const open = detail.data && detail.data.session.companyId === companyId ? detail.data : null

  const refresh = () => {
    qc.invalidateQueries({ queryKey: ['session', sessionId] })
    qc.invalidateQueries({ queryKey: ['strategist-sessions', companyId] })
    qc.invalidateQueries({ queryKey: ['gates', companyId] })
  }
  const start = useMutation({
    mutationFn: (code: string) => startSession(companyId!, code),
    onSuccess: (s) => {
      setError(null)
      go(companyId, s.id)
      qc.invalidateQueries({ queryKey: ['strategist-sessions', companyId] })
    },
    onError: (e) => setError(apiErrorMessage(e, 'Could not start session')),
  })
  const chat = useMutation({
    mutationFn: () => sendMessage(sessionId!, draft.trim()),
    onSuccess: () => { setDraft(''); refresh() },
    onError: (e) => setError(apiErrorMessage(e, 'Message failed')),
  })
  const deliver = useMutation({
    mutationFn: () => produceDeliverables(sessionId!),
    onSuccess: refresh,
    onError: (e) => setError(apiErrorMessage(e, 'Could not produce deliverables')),
  })
  const approve = useMutation({
    mutationFn: (code: string) => approveGate(companyId!, code),
    onSuccess: refresh,
    onError: (e) => setError(apiErrorMessage(e, 'Approval failed')),
  })

  const agentsByPhase = (phase: number) => (agents ?? []).filter((a) => a.phase === phase)
  const chatMessages = (open?.messages ?? []).filter((m) => m.role !== 'SYSTEM')
  const deliverables = parseDeliverables(open?.session.deliverablesJson ?? null)
  const openAgent = (agents ?? []).find((a) => a.code === open?.session.agentCode)

  return (
    <div>
      <PageHeader
        title="AI Strategist Council"
        subtitle="19 specialist agents across 4 phases. Chat with one, produce its deliverables, then approve the phase's gate: every approved deliverable feeds the Strange Loop's weekly plan."
        action={
          <select className="input w-48" value={companyId ?? ''} onChange={(e) => { setError(null); go(Number(e.target.value), null) }}>
            {activeCompanies.length === 0 && <option value="">No companies</option>}
            {activeCompanies.map((c) => (
              <option key={c.id} value={c.id}>{c.name}</option>
            ))}
          </select>
        }
      />

      {error && (
        <div className="mb-4 rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-sm text-red-300">{error}</div>
      )}

      {activeCompanies.length === 0 ? (
        <GlassCard><p className="text-sm text-gray-300">Add a company first.</p></GlassCard>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[18rem_1fr]">
          {/* Agents, gates and past sessions */}
          <div className="space-y-4">
            <GlassCard>
              <div className="mb-2 text-xs font-semibold uppercase tracking-wide text-gray-400">Council</div>
              <p className="mb-3 text-[11px] text-gray-500">Click an agent to start a new session with it.</p>
              <div className="space-y-3">
                {PHASES.map((p) => (
                  <div key={p.n}>
                    <div className="mb-1 text-[11px] font-medium text-brand-glow">Phase {p.n} · {p.label}</div>
                    <div className="space-y-1">
                      {agentsByPhase(p.n).map((a) => (
                        <RequireRole key={a.code} allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={
                          <div className="px-2 py-1 text-xs text-gray-500">{a.name}</div>
                        }>
                          <button
                            className="block w-full rounded px-2 py-1 text-left text-xs text-gray-300 hover:bg-white/5"
                            disabled={companyId === null || start.isPending}
                            onClick={() => start.mutate(a.code)}
                          >
                            {a.name}
                          </button>
                        </RequireRole>
                      ))}
                    </div>
                  </div>
                ))}
              </div>
            </GlassCard>

            <GlassCard>
              <div className="mb-2 text-xs font-semibold uppercase tracking-wide text-gray-400">Review gates</div>
              <p className="mb-3 text-[11px] text-gray-500">Approving a gate sends that phase's deliverables to the Strange Loop.</p>
              {gates.isLoading && <p className="text-xs text-gray-500">Loading…</p>}
              {gates.isError && <p className="text-xs text-red-300">{apiErrorMessage(gates.error, 'Could not load the gates')}</p>}
              <div className="space-y-2">
                {(gates.data ?? []).map((g) => (
                  <div key={g.gateCode} className="flex items-center justify-between gap-2 text-sm">
                    <span className="text-gray-300">{g.gateCode} <span className="text-gray-500">· P{g.phase}</span></span>
                    {g.status === 'APPROVED' && g.waiting === 0 ? (
                      <span className="rounded-full bg-emerald-500/15 px-2 py-0.5 text-[10px] uppercase text-emerald-300">approved</span>
                    ) : (
                      <RequireRole allow={['OWNER', 'ADMIN']} fallback={
                        <span className="rounded-full bg-white/10 px-2 py-0.5 text-[10px] uppercase text-gray-400">
                          {g.waiting > 0 ? `${g.waiting} waiting` : 'pending'}
                        </span>
                      }>
                        <button className="btn-ghost px-2 py-1 text-xs" disabled={approve.isPending} onClick={() => approve.mutate(g.gateCode)}>
                          {g.status === 'APPROVED' ? `Approve ${g.waiting} new` : g.waiting > 0 ? `Approve (${g.waiting})` : 'Approve'}
                        </button>
                      </RequireRole>
                    )}
                  </div>
                ))}
              </div>
            </GlassCard>

            <GlassCard>
              <div className="mb-2 text-xs font-semibold uppercase tracking-wide text-gray-400">Sessions</div>
              {sessions.isLoading && <p className="text-xs text-gray-500">Loading…</p>}
              {sessions.isError && <p className="text-xs text-red-300">{apiErrorMessage(sessions.error, 'Could not load the sessions')}</p>}
              {sessions.data && sessions.data.length === 0 && <p className="text-xs text-gray-500">No sessions for this customer yet.</p>}
              <div className="max-h-80 space-y-1 overflow-auto">
                {(sessions.data ?? []).map((s) => (
                  <button
                    key={s.id}
                    onClick={() => { setError(null); go(companyId, s.id) }}
                    className={`block w-full rounded px-2 py-1.5 text-left text-xs hover:bg-white/5 ${s.id === sessionId ? 'bg-white/10' : ''}`}
                  >
                    <span className="flex items-center justify-between gap-2">
                      <span className="truncate text-gray-200">{s.agentName}</span>
                      <span className={`shrink-0 rounded-full px-1.5 py-0.5 text-[10px] ${STATUS_STYLE[s.status]}`}>{STATUS_LABEL[s.status]}</span>
                    </span>
                    <span className="text-[11px] text-gray-500">
                      {new Date(s.createdAt).toLocaleDateString()} · {s.messageCount} message{s.messageCount === 1 ? '' : 's'}
                      {s.deliverableCount > 0 && ` · ${s.deliverableCount} deliverable${s.deliverableCount === 1 ? '' : 's'}`}
                    </span>
                  </button>
                ))}
              </div>
            </GlassCard>
          </div>

          {/* The open session */}
          <div className="min-w-0 space-y-4">
            {sessionId !== null && detail.isLoading && <GlassCard><p className="text-sm text-gray-400">Loading the session…</p></GlassCard>}
            {sessionId !== null && detail.isError && (
              <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(detail.error, 'Could not load this session')}</p></GlassCard>
            )}
            {!open ? (
              !(sessionId !== null && (detail.isLoading || detail.isError)) && (
                <GlassCard>
                  <div className="py-12 text-center text-sm text-gray-400">
                    Pick an agent to start a session, or open an earlier one from Sessions.
                  </div>
                </GlassCard>
              )
            ) : (
              <>
                <GlassCard>
                  <div className="mb-3 flex flex-wrap items-start justify-between gap-3">
                    <div>
                      <h3 className="font-semibold text-white">{open.session.agentName}</h3>
                      <p className="text-xs text-gray-500">
                        <span className={`rounded-full px-1.5 py-0.5 text-[10px] ${STATUS_STYLE[open.session.status]}`}>{STATUS_LABEL[open.session.status]}</span>
                        {' '}· started {new Date(open.session.createdAt).toLocaleString()}
                      </p>
                    </div>
                    <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
                      <button className="btn-primary" disabled={deliver.isPending} onClick={() => { setError(null); deliver.mutate() }}>
                        {deliver.isPending ? 'Working…' : deliverables ? 'Produce deliverables again' : 'Produce deliverables'}
                      </button>
                    </RequireRole>
                  </div>
                  <p className="mb-3 text-[11px] text-gray-500">
                    The strategist remembers this conversation, and its deliverables build on it.
                    {openAgent && openAgent.deliverables.length > 0 && <> Deliverables: {openAgent.deliverables.join(', ')}.</>}
                    {deliverables && ' Producing them again replaces them, and they wait for the phase\'s gate again.'}
                  </p>

                  <div className="max-h-[28rem] space-y-3 overflow-auto">
                    {chatMessages.length === 0 && <p className="text-sm text-gray-500">No messages yet — ask the agent anything.</p>}
                    {chatMessages.map((m) => (
                      <div key={m.id} className={m.role === 'USER' ? 'text-right' : ''}>
                        <div className={`inline-block max-w-[85%] rounded-xl px-3 py-2 text-left text-sm ${
                          m.role === 'USER' ? 'bg-brand/20 text-white' : 'bg-white/5 text-gray-200'
                        }`}>
                          <pre className="whitespace-pre-wrap break-words font-sans">{m.content}</pre>
                        </div>
                      </div>
                    ))}
                    {chat.isPending && <p className="text-xs text-gray-500">The strategist is thinking…</p>}
                  </div>

                  <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
                    <form
                      className="mt-3 flex gap-2"
                      onSubmit={(e) => { e.preventDefault(); if (draft.trim()) { setError(null); chat.mutate() } }}
                    >
                      <input className="input" placeholder="Ask the strategist…" value={draft} maxLength={8000}
                        onChange={(e) => setDraft(e.target.value)} />
                      <button type="submit" className="btn-primary" disabled={chat.isPending || !draft.trim()}>
                        {chat.isPending ? '…' : 'Send'}
                      </button>
                    </form>
                  </RequireRole>
                </GlassCard>

                {deliverables && (
                  <GlassCard>
                    <h2 className="text-sm font-semibold text-white">Deliverables</h2>
                    <p className="mt-1 text-[11px] text-gray-500">
                      {open.session.status === 'APPROVED'
                        ? 'Approved: these go into every Strange Loop cycle plan for this customer.'
                        : 'Not in the loop yet: approve this phase\'s review gate to send them.'}
                    </p>
                    {deliverables.summary && (
                      <div className="mt-3 rounded-lg border border-brand/30 bg-brand/10 p-3 text-sm text-gray-200">
                        <span className="text-xs font-semibold uppercase tracking-wide text-brand-glow">Summary</span>
                        <p className="mt-1 whitespace-pre-wrap break-words">{deliverables.summary}</p>
                      </div>
                    )}
                    <div className="mt-3 space-y-3">
                      {deliverables.deliverables.map((d, i) => (
                        <details key={`${d.title}-${i}`} className="rounded-lg bg-black/30 p-3" open={i === 0}>
                          <summary className="cursor-pointer text-sm font-medium text-white">{d.title}</summary>
                          <pre className="mt-2 max-h-96 overflow-auto whitespace-pre-wrap break-words font-sans text-xs text-gray-200">{d.body}</pre>
                        </details>
                      ))}
                    </div>
                  </GlassCard>
                )}
              </>
            )}
          </div>
        </div>
      )}
    </div>
  )
}
