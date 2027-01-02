import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../app/guards/RequireRole'
import { apiErrorMessage } from '../../lib/api'
import { listDocTargets, provisionDocTargets, retryDocSharing } from '../settings/docsApi'
import { listLoopSchedules } from './customersApi'
import { describeSchedule } from './CustomerLoopPanels'
import type { DocTargets, LoopSchedule } from '../../lib/types'

/** Each customer's workspace pages and loop schedule, for the rows of both customer tables. */
export function useCustomerExtras() {
  const targets = useQuery<DocTargets[]>({ queryKey: ['docs', 'targets'], queryFn: listDocTargets })
  const schedules = useQuery<LoopSchedule[]>({ queryKey: ['loop', 'schedules'], queryFn: listLoopSchedules })
  return {
    targetsByCompany: new Map((targets.data ?? []).map((t) => [t.companyId, t])),
    scheduleByCompany: new Map((schedules.data ?? []).map((s) => [s.companyId, s])),
  }
}

export function LoopCell({ schedule }: { schedule?: LoopSchedule }) {
  if (!schedule) return <>—</>
  return (
    <>
      <div>{describeSchedule(schedule)}</div>
      {schedule.nextRunAt && <div className="text-gray-500">next {new Date(schedule.nextRunAt).toLocaleString()}</div>}
    </>
  )
}

export function WorkspaceCell({ companyId, targets }: { companyId: number; targets?: DocTargets }) {
  const qc = useQueryClient()
  const [error, setError] = useState<string | null>(null)
  const provision = useMutation({
    mutationFn: () => provisionDocTargets(companyId),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['docs', 'targets'] }),
    onError: (err) => setError(apiErrorMessage(err, 'Could not set up workspace pages')),
  })
  const retryShare = useMutation({
    mutationFn: () => retryDocSharing(companyId),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['docs', 'targets'] }),
    onError: (err) => setError(apiErrorMessage(err, 'Could not retry sharing')),
  })
  const links = [
    { label: 'Notion', url: targets?.notionUrl, id: targets?.notionPageId },
    { label: 'Confluence', url: targets?.confluenceUrl, id: targets?.confluencePageId },
    { label: 'Linear', url: targets?.linearUrl, id: targets?.linearProjectId },
  ].filter((l) => l.id)

  return (
    <div className="space-y-1">
      {links.map((l) =>
        l.url ? (
          <a key={l.label} className="block text-gray-300 underline" href={l.url} target="_blank" rel="noreferrer">
            {l.label}
          </a>
        ) : (
          <span key={l.label} className="block text-gray-400">{l.label}</span>
        ),
      )}
      {targets?.lastError && <div className="max-w-xs text-red-300">{targets.lastError}</div>}
      {renderShareState('Notion', targets?.notionShare)}
      {renderShareState('Confluence', targets?.confluenceShare)}
      {renderShareState('Linear', targets?.linearShare)}
      {renderShareState('Slack', targets?.slackShare)}
      <button
        className="block text-gray-400 underline hover:text-gray-200"
        onClick={() => { setError(null); provision.mutate() }}
        disabled={provision.isPending}
      >
        {provision.isPending ? 'Setting up…' : links.length ? 'Set up missing pages' : 'Set up pages'}
      </button>
      <RequireRole allow={['OWNER']}>
        <button
          className="block text-gray-400 underline hover:text-gray-200"
          onClick={() => { setError(null); retryShare.mutate() }}
          disabled={retryShare.isPending}
        >
          {retryShare.isPending ? 'Retrying…' : 'Retry sharing'}
        </button>
      </RequireRole>
      {error && <div className="max-w-xs text-red-300">{error}</div>}
    </div>
  )
}

function renderShareState(
  label: string,
  state?: { status: string | null; message: string | null; sharedEmail: string | null } | null,
) {
  if (!state || !state.status) return null
  const tone =
    state.status === 'SHARED'
      ? 'text-emerald-300'
      : state.status === 'FAILED'
        ? 'text-red-300'
        : state.status === 'WARNING'
          ? 'text-amber-300'
          : 'text-gray-400'
  const text = state.sharedEmail ? `${state.status.toLowerCase()} (${state.sharedEmail})` : state.status.toLowerCase()
  return (
    <div key={label} className={`max-w-xs ${tone}`}>
      {label}: {text}
      {state.message ? ` — ${state.message}` : ''}
    </div>
  )
}
