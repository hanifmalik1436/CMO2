import { useEffect } from 'react'
import { Link } from 'react-router-dom'
import { useLastCustomer } from '../../stores/customer'
import type { Company, CustomerType } from '../../lib/types'

const TYPE_LABELS: Record<CustomerType, string> = { AGENCY: 'Agency', INDIVIDUAL: 'Individual' }

export function CustomerTypeBadge({ type }: { type: CustomerType }) {
  return (
    <span
      className={`rounded-full px-2 py-0.5 text-[10px] uppercase ${
        type === 'AGENCY' ? 'bg-brand/20 text-brand-glow' : 'bg-amber-400/15 text-amber-200'
      }`}
    >
      {TYPE_LABELS[type]}
    </span>
  )
}

/** The options of a customer <select>, grouped by Agency and Individual. */
export function CustomerOptions({ companies }: { companies: Company[] }) {
  return (['AGENCY', 'INDIVIDUAL'] as const).map((type) => {
    const group = companies.filter((c) => c.customerType === type)
    return group.length === 0 ? null : (
      <optgroup key={type} label={TYPE_LABELS[type]}>
        {group.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
      </optgroup>
    )
  })
}

/** The customer a page opens on: the one asked for, else the last one worked on, else the first. */
export function useCustomerChoice(active: Company[], asked: number | null): Company | undefined {
  const last = useLastCustomer((s) => s.lastCompanyId)
  return active.find((c) => c.id === asked) ?? active.find((c) => c.id === last) ?? active[0]
}

/** Says which customer this page's work is for, and remembers it for the other pages. */
export function WorkingOn({ company }: { company: Company | undefined }) {
  const remember = useLastCustomer((s) => s.remember)
  const id = company?.id
  useEffect(() => {
    if (id !== undefined) remember(id)
  }, [id, remember])
  if (!company) return null
  return (
    <div className="mb-4 flex flex-wrap items-center gap-2 rounded-lg border border-white/10 bg-white/5 px-3 py-2 text-sm">
      <span className="text-gray-400">Working on</span>
      <Link to={`/customers/${company.id}`} className="font-semibold text-white underline decoration-white/30 hover:decoration-white">
        {company.name}
      </Link>
      <CustomerTypeBadge type={company.customerType} />
    </div>
  )
}
