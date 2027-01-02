import { Link } from 'react-router-dom'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { GlassCard } from '../../components/ui/GlassCard'
import { TrafficLight } from '../../components/ui/TrafficLight'
import { apiErrorMessage } from '../../lib/api'
import { addIndividualCustomer } from './customersApi'
import { LoopCell, WorkspaceCell, useCustomerExtras } from './CustomerCells'
import { CustomerTypeBadge } from './CustomerPicker'
import type { GhlCustomer } from '../../lib/types'

// Mirrors AddIndividualRequest's Bean Validation on the backend.
const schema = z.object({
  name: z.string().trim().min(1, 'Name is required').max(160),
  website: z.string().trim().max(255),
  locationId: z.string().trim().regex(/^[A-Za-z0-9_-]{1,64}$/, 'Paste the location id from their GoHighLevel'),
  apiKey: z.string().trim().min(1, 'Paste the private integration token').max(4096),
})
type FormValues = z.infer<typeof schema>

const resolver: Resolver<FormValues> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) {
    errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  }
  return { values: {}, errors }
}

export function AddIndividualForm({ onDone }: { onDone: () => void }) {
  const qc = useQueryClient()
  const { register, handleSubmit, formState: { errors } } = useForm<FormValues>({
    resolver, defaultValues: { name: '', website: '', locationId: '', apiKey: '' },
  })
  const add = useMutation({
    mutationFn: addIndividualCustomer,
    onSuccess: () => {
      for (const queryKey of [['ghl', 'customers'], ['ghl', 'sub-accounts'], ['companies'], ['docs', 'targets']]) {
        qc.invalidateQueries({ queryKey })
      }
      onDone()
    },
  })
  const field = (name: keyof FormValues, label: string, placeholder: string, type = 'text') => (
    <div>
      <label className="label" htmlFor={`individual-${name}`}>{label}</label>
      <input id={`individual-${name}`} className="input" type={type} autoComplete={type === 'password' ? 'new-password' : 'off'}
             placeholder={placeholder} aria-invalid={!!errors[name]} {...register(name)} />
      {errors[name] && <p role="alert" className="mt-1 text-xs text-red-300">{errors[name]?.message}</p>}
    </div>
  )

  return (
    <GlassCard className="mb-6">
      <h3 className="font-semibold text-white">Add an individual customer</h3>
      <p className="mt-1 text-xs text-gray-400">
        For someone with their own GoHighLevel account, outside your agency. In their sub-account, go to
        Settings → Private Integrations, create a token with the permissions CMO² needs, and paste it here. It's stored
        encrypted, and nothing is saved unless GoHighLevel accepts it.
      </p>
      <form onSubmit={handleSubmit((v) => add.mutate(v))} className="mt-4 grid gap-4 sm:grid-cols-2" noValidate>
        {field('name', 'Business name *', 'Acme Dental')}
        {field('website', 'Website', 'https://acme.com')}
        {field('locationId', 'GHL location id *', 'e.g. ve9EPM428h8vShlRW1KT')}
        {field('apiKey', 'Private integration token *', 'pit-…', 'password')}
        {add.isError && (
          <p role="alert" className="rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-sm text-red-300 sm:col-span-2">
            {apiErrorMessage(add.error, 'Could not add this customer')}
          </p>
        )}
        <div className="flex gap-2 sm:col-span-2">
          <button type="submit" className="btn-primary" disabled={add.isPending}>
            {add.isPending ? 'Checking with GoHighLevel…' : 'Add customer'}
          </button>
          <button type="button" className="btn-ghost" onClick={onDone} disabled={add.isPending}>Cancel</button>
        </div>
      </form>
    </GlassCard>
  )
}

/** Customers from CMO²'s own records: the individual ones, or the agency's when GHL can't list them. */
export function CustomerTable({ customers, waiting }: { customers: GhlCustomer[]; waiting: Map<number, number> }) {
  const { targetsByCompany, scheduleByCompany } = useCustomerExtras()
  return (
    <GlassCard className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead className="text-xs uppercase text-gray-500">
          <tr>
            <th className="pb-3 pr-4 font-medium">Customer</th>
            <th className="pb-3 pr-4 font-medium">Connection</th>
            <th className="pb-3 pr-4 font-medium">Last sync</th>
            <th className="pb-3 pr-4 font-medium">Loop</th>
            <th className="pb-3 pr-4 font-medium">Drafts</th>
            <th className="pb-3 pr-4 font-medium">Workspace</th>
            <th className="pb-3 font-medium" />
          </tr>
        </thead>
        <tbody className="divide-y divide-white/5">
          {customers.map((c) => {
            const drafts = waiting.get(c.companyId) ?? 0
            return (
              <tr key={c.companyId} className="align-top">
                <td className="py-3 pr-4">
                  <div className="flex flex-wrap items-center gap-2">
                    <Link to={`/customers/${c.companyId}`} className="text-white underline decoration-white/30 hover:decoration-white">{c.name}</Link>
                    <CustomerTypeBadge type={c.customerType} />
                  </div>
                  {c.locationId && <div className="font-mono text-[11px] text-gray-500">{c.locationId}</div>}
                  {c.website && <div className="truncate text-xs text-gray-400">{c.website}</div>}
                </td>
                <td className="py-3 pr-4 text-xs text-gray-400">
                  {c.connectionStatus === null || c.connectionStatus === 'DISCONNECTED' ? (
                    <Link to={`/integrations?companyId=${c.companyId}`} className="text-amber-300 underline">Not connected</Link>
                  ) : (
                    <>
                      {c.health && <TrafficLight health={c.health} />}
                      <div className="mt-1">{c.maskedKey}</div>
                    </>
                  )}
                  {c.lastError && <div className="mt-1 max-w-xs text-red-300">{c.lastError}</div>}
                </td>
                <td className="py-3 pr-4 text-xs text-gray-400">
                  {c.lastSyncAt ? new Date(c.lastSyncAt).toLocaleString() : '—'}
                </td>
                <td className="py-3 pr-4 text-xs text-gray-400"><LoopCell schedule={scheduleByCompany.get(c.companyId)} /></td>
                <td className="py-3 pr-4 text-xs">
                  {drafts > 0
                    ? <Link to={`/approvals?companyId=${c.companyId}`} className="text-amber-300 underline">{drafts} waiting</Link>
                    : <span className="text-gray-500">—</span>}
                </td>
                <td className="py-3 pr-4 text-xs"><WorkspaceCell companyId={c.companyId} targets={targetsByCompany.get(c.companyId)} /></td>
                <td className="py-3 text-right text-xs"><CreateLinks companyId={c.companyId} /></td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </GlassCard>
  )
}

/** Straight into content work for one customer. */
export function CreateLinks({ companyId }: { companyId: number }) {
  return (
    <span className="inline-flex flex-wrap justify-end gap-3">
      <Link to={`/assets?companyId=${companyId}`} className="whitespace-nowrap text-gray-200 underline">Generate content</Link>
      <Link to={`/content-studio?companyId=${companyId}`} className="whitespace-nowrap text-gray-200 underline">Content Studio</Link>
    </span>
  )
}
