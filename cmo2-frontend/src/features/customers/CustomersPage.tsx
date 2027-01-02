import { useState, type ReactNode } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient, type UseQueryResult } from '@tanstack/react-query'
import { GlassCard, PageHeader } from '../../components/ui/GlassCard'
import { TrafficLight } from '../../components/ui/TrafficLight'
import RequireRole from '../../app/guards/RequireRole'
import { api, apiErrorMessage } from '../../lib/api'
import { disconnectAgency, enableSubAccount, getAgencyStatus, getGhlMode, listCustomers, listSubAccounts } from './customersApi'
import { listApprovals } from '../assets/assetsApi'
import { AddIndividualForm, CreateLinks, CustomerTable } from './IndividualCustomers'
import { LoopCell, WorkspaceCell, useCustomerExtras } from './CustomerCells'
import type { ApprovalItem, CustomerType, DocTargets, GhlAgencyStatus, GhlCustomer, GhlModeInfo, GhlSubAccount, LoopSchedule, TenantInfo } from '../../lib/types'

type Filter = 'all' | 'agency' | 'individual'
const FILTERS: { key: Filter; label: string }[] = [
  { key: 'all', label: 'All' },
  { key: 'agency', label: 'Agency' },
  { key: 'individual', label: 'Individual' },
]

/** One list for both kinds of customer: the agency's sub-accounts, and those with their own GHL account. */
export default function CustomersPage() {
  return (
    <RequireRole
      allow={['OWNER', 'ADMIN']}
      fallback={
        <div>
          <PageHeader title="Customers" />
          <GlassCard><p className="text-sm text-gray-400">Only the owner or an admin can manage customers.</p></GlassCard>
        </div>
      }
    >
      <CustomerDashboard />
    </RequireRole>
  )
}

function CustomerDashboard() {
  const [params, setParams] = useSearchParams()
  const filter = FILTERS.find((f) => f.key === params.get('type'))?.key ?? 'all'
  const [adding, setAdding] = useState(false)
  const customers = useQuery<GhlCustomer[]>({ queryKey: ['ghl', 'customers'], queryFn: listCustomers })
  const waiting = useQuery<ApprovalItem[]>({ queryKey: ['approvals', 'all', 'PENDING_APPROVAL'], queryFn: () => listApprovals() })
  const waitingByCompany = new Map<number, number>()
  for (const item of waiting.data ?? []) {
    waitingByCompany.set(item.asset.companyId, (waitingByCompany.get(item.asset.companyId) ?? 0) + 1)
  }
  const ofType = (type: CustomerType) => (customers.data ?? []).filter((c) => c.customerType === type)
  const counts: Record<Filter, number> = {
    all: customers.data?.length ?? 0, agency: ofType('AGENCY').length, individual: ofType('INDIVIDUAL').length,
  }

  return (
    <div>
      <PageHeader
        title="Customers"
        subtitle="Your agency's sub-accounts, and customers with their own GoHighLevel account. Pick one to work on its content."
        action={!adding && (
          <button className="btn-primary whitespace-nowrap" onClick={() => setAdding(true)}>+ Individual customer</button>
        )}
      />
      {adding && <AddIndividualForm onDone={() => setAdding(false)} />}

      <div className="mb-6 inline-flex rounded-lg border border-white/10 p-0.5 text-xs" role="group" aria-label="Customer type">
        {FILTERS.map((f) => (
          <button
            key={f.key}
            aria-pressed={filter === f.key}
            onClick={() => setParams(f.key === 'all' ? {} : { type: f.key }, { replace: true })}
            className={`rounded px-3 py-1 ${filter === f.key ? 'bg-brand text-white' : 'text-gray-400'}`}
          >
            {f.label}{customers.data && ` (${counts[f.key]})`}
          </button>
        ))}
      </div>

      {filter !== 'individual' && (
        <section className="mb-8" aria-label="Agency customers">
          <AgencySection known={ofType('AGENCY')} waiting={waitingByCompany} />
        </section>
      )}

      {filter !== 'agency' && (
        <section aria-label="Individual customers">
          <h2 className="mb-3 text-sm font-semibold text-white">Individual customers</h2>
          {customers.isLoading && <GlassCard><p className="text-sm text-gray-400">Loading customers…</p></GlassCard>}
          {customers.isError && (
            <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(customers.error, 'Could not load customers')}</p></GlassCard>
          )}
          {customers.data && counts.individual === 0 && (
            <GlassCard>
              <p className="text-sm text-gray-300">No individual customers yet.</p>
              <p className="mt-1 text-xs text-gray-500">Add someone who has their own GoHighLevel account with “+ Individual customer”.</p>
            </GlassCard>
          )}
          {counts.individual > 0 && <CustomerTable customers={ofType('INDIVIDUAL')} waiting={waitingByCompany} />}
        </section>
      )}
    </div>
  )
}

/** The agency connection and its sub-accounts. Enabled customers stay reachable when GHL can't list them. */
function AgencySection({ known, waiting }: { known: GhlCustomer[]; waiting: Map<number, number> }) {
  const mode = useQuery<GhlModeInfo>({ queryKey: ['ghl', 'mode'], queryFn: getGhlMode })
  const agency = useQuery<GhlAgencyStatus>({
    queryKey: ['ghl', 'agency'],
    queryFn: getAgencyStatus,
    enabled: mode.data?.agencyEnabled === true,
  })
  const knownTable = known.length > 0 && <CustomerTable customers={known} waiting={waiting} />

  if (mode.isLoading) {
    return <GlassCard><p className="text-sm text-gray-400">Checking your GoHighLevel agency…</p></GlassCard>
  }
  if (!mode.data) {
    return (
      <>
        <GlassCard className="mb-4"><p className="text-sm text-red-300">{apiErrorMessage(mode.error, 'Could not check the agency connection')}</p></GlassCard>
        {knownTable}
      </>
    )
  }
  if (!mode.data.agencyEnabled) {
    return (
      <>
        <GlassCard className="mb-4">
          <h3 className="font-semibold text-white">GoHighLevel agency</h3>
          <p className="mt-1 text-xs text-gray-400">
            Turned off on this server. To list your agency's sub-accounts, set <code>CMO2_GHL_MODE=agency</code> and restart
            the backend. Individual customers work either way.
          </p>
        </GlassCard>
        {knownTable}
      </>
    )
  }
  return (
    <>
      <AgencyCard query={agency} />
      {agency.data?.connected ? <SubAccountList waiting={waiting} fallback={knownTable} /> : knownTable}
    </>
  )
}

function AgencyCard({ query }: { query: UseQueryResult<GhlAgencyStatus> }) {
  const qc = useQueryClient()
  // The agency app can't read the agency's GHL name (an agency-only scope), so show the CMO² account's.
  const tenant = useQuery<TenantInfo>({
    queryKey: ['tenant', 'current'],
    queryFn: async () => (await api.get<TenantInfo>('/api/tenant/current')).data,
  })
  const [error, setError] = useState<string | null>(null)
  const disconnect = useMutation({
    mutationFn: disconnectAgency,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['ghl'] }),
    onError: (err) => setError(apiErrorMessage(err, 'Could not disconnect')),
  })

  if (query.isLoading) {
    return <GlassCard className="mb-6"><p className="text-sm text-gray-400">Checking your GoHighLevel agency…</p></GlassCard>
  }
  if (query.isError || !query.data) {
    return (
      <GlassCard className="mb-6">
        <p className="text-sm text-red-300">{apiErrorMessage(query.error, 'Could not load the agency connection')}</p>
      </GlassCard>
    )
  }

  const a = query.data
  return (
    <GlassCard className="mb-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h3 className="font-semibold text-white">{tenant.data?.name ?? 'GoHighLevel agency'}</h3>
          {a.connected ? (
            <p className="mt-1 text-xs text-gray-400">
              GoHighLevel agency · Connected · agency id <span className="font-mono text-gray-300">{a.ghlCompanyId}</span>
            </p>
          ) : (
            <p className="mt-1 text-xs text-gray-400">GoHighLevel agency · Not connected.</p>
          )}
        </div>
        {a.connected ? (
          <button
            className="btn-ghost"
            onClick={() => {
              setError(null)
              if (window.confirm('Disconnect your GoHighLevel agency? Customers stay, but syncing stops until you reconnect.')) {
                disconnect.mutate()
              }
            }}
            disabled={disconnect.isPending}
          >
            {disconnect.isPending ? 'Disconnecting…' : 'Disconnect'}
          </button>
        ) : a.appConfigured && a.installUrl ? (
          <a className="btn-primary" href={a.installUrl}>Connect GoHighLevel agency</a>
        ) : null}
      </div>

      {a.connected && a.status === 'ERROR' && (
        <div className="mt-4 rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-sm text-red-300">
          {a.lastError ?? 'The agency connection needs attention.'}{' '}
          {a.installUrl && <a className="underline" href={a.installUrl}>Reconnect</a>}
        </div>
      )}

      {!a.connected && !a.appConfigured && (
        <p className="mt-4 text-xs text-gray-500">
          Your GHL Marketplace app isn't configured yet. Set CMO2_GHL_CLIENT_ID, CMO2_GHL_CLIENT_SECRET and
          CMO2_GHL_INSTALL_URL on the backend, then reload this page.
        </p>
      )}

      {error && <p className="mt-3 text-sm text-red-300">{error}</p>}
    </GlassCard>
  )
}

function SubAccountList({ waiting, fallback }: { waiting: Map<number, number>; fallback: ReactNode }) {
  const { data, isLoading, isError, error } = useQuery<GhlSubAccount[]>({
    queryKey: ['ghl', 'sub-accounts'],
    queryFn: listSubAccounts,
  })
  const { targetsByCompany, scheduleByCompany } = useCustomerExtras()

  if (isLoading) {
    return <GlassCard><p className="text-sm text-gray-400">Loading sub-accounts from GoHighLevel…</p></GlassCard>
  }
  if (isError) {
    return (
      <>
        <GlassCard className="mb-4"><p className="text-sm text-red-300">{apiErrorMessage(error, 'Could not load sub-accounts')}</p></GlassCard>
        {fallback}
      </>
    )
  }
  const rows = data ?? []
  if (rows.length === 0) {
    return (
      <GlassCard>
        <div className="py-8 text-center">
          <p className="text-sm text-gray-300">No sub-accounts under this agency yet.</p>
          <p className="mt-1 text-xs text-gray-500">Create one in GoHighLevel (and load its Snapshot), then refresh.</p>
        </div>
      </GlassCard>
    )
  }

  return (
    <GlassCard className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead className="text-xs uppercase text-gray-500">
          <tr>
            <th className="pb-3 pr-4 font-medium">Sub-account</th>
            <th className="pb-3 pr-4 font-medium">Contact</th>
            <th className="pb-3 pr-4 font-medium">Status</th>
            <th className="pb-3 pr-4 font-medium">Last sync</th>
            <th className="pb-3 pr-4 font-medium">Loop</th>
            <th className="pb-3 pr-4 font-medium">Drafts</th>
            <th className="pb-3 pr-4 font-medium">Workspace</th>
            <th className="pb-3 font-medium" />
          </tr>
        </thead>
        <tbody className="divide-y divide-white/5">
          {rows.map((s) => (
            <SubAccountRow
              key={s.locationId}
              sub={s}
              targets={s.companyId != null ? targetsByCompany.get(s.companyId) : undefined}
              schedule={s.companyId != null ? scheduleByCompany.get(s.companyId) : undefined}
              waiting={s.companyId != null ? waiting.get(s.companyId) ?? 0 : 0}
            />
          ))}
        </tbody>
      </table>
    </GlassCard>
  )
}

function SubAccountRow({ sub, targets, schedule, waiting }: {
  sub: GhlSubAccount
  targets?: DocTargets
  schedule?: LoopSchedule
  waiting: number
}) {
  const qc = useQueryClient()
  const [error, setError] = useState<string | null>(null)
  const enable = useMutation({
    mutationFn: () => enableSubAccount(sub.locationId),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['ghl', 'sub-accounts'] })
      qc.invalidateQueries({ queryKey: ['ghl', 'customers'] })
      qc.invalidateQueries({ queryKey: ['companies'] })
      qc.invalidateQueries({ queryKey: ['docs', 'targets'] })
    },
    onError: (err) => setError(apiErrorMessage(err, 'Could not enable this sub-account')),
  })
  return (
    <tr className="align-top">
      <td className="py-3 pr-4">
        {sub.enabled && sub.companyId != null ? (
          <Link to={`/customers/${sub.companyId}`} className="text-white underline decoration-white/30 hover:decoration-white">
            {sub.name ?? 'Unnamed sub-account'}
          </Link>
        ) : (
          <div className="text-white">{sub.name ?? 'Unnamed sub-account'}</div>
        )}
        <div className="font-mono text-[11px] text-gray-500">{sub.locationId}</div>
        {sub.website && <div className="truncate text-xs text-gray-400">{sub.website}</div>}
      </td>
      <td className="py-3 pr-4 text-xs text-gray-400">
        {sub.email && <div>{sub.email}</div>}
        {sub.phone && <div>{sub.phone}</div>}
        {[sub.city, sub.country].filter(Boolean).join(', ')}
      </td>
      <td className="py-3 pr-4">
        {sub.enabled ? (
          sub.health ? <TrafficLight health={sub.health} /> : <span className="text-xs text-gray-400">Enabled</span>
        ) : (
          <span className="text-xs text-gray-500">Not enabled</span>
        )}
        {sub.customerType === 'INDIVIDUAL' && <div className="mt-1 text-[11px] text-gray-500">Added with its own key, under Individual</div>}
        {sub.lastError && <div className="mt-1 max-w-xs text-xs text-red-300">{sub.lastError}</div>}
      </td>
      <td className="py-3 pr-4 text-xs text-gray-400">
        {sub.lastSyncAt ? new Date(sub.lastSyncAt).toLocaleString() : '—'}
      </td>
      <td className="py-3 pr-4 text-xs text-gray-400">
        <LoopCell schedule={sub.enabled ? schedule : undefined} />
      </td>
      <td className="py-3 pr-4 text-xs">
        {sub.enabled && sub.companyId != null && waiting > 0 ? (
          <Link to={`/approvals?companyId=${sub.companyId}`} className="text-amber-300 underline">{waiting} waiting</Link>
        ) : <span className="text-gray-500">—</span>}
      </td>
      <td className="py-3 pr-4 text-xs">
        {sub.enabled && sub.companyId != null && <WorkspaceCell companyId={sub.companyId} targets={targets} />}
      </td>
      <td className="py-3 text-right text-xs">
        {sub.enabled && sub.companyId != null && <CreateLinks companyId={sub.companyId} />}
        {!sub.enabled && (
          <button className="btn-primary" onClick={() => { setError(null); enable.mutate() }} disabled={enable.isPending}>
            {enable.isPending ? 'Enabling…' : 'Enable'}
          </button>
        )}
        {error && <div className="mt-2 max-w-xs text-left text-xs text-red-300">{error}</div>}
      </td>
    </tr>
  )
}
