import type { AvatarFields } from '../../lib/types'

const DESIRE_TONE: Record<string, string> = {
  Health: 'bg-emerald-500/15 text-emerald-300',
  Wealth: 'bg-amber-500/15 text-amber-200',
  Relationships: 'bg-pink-500/15 text-pink-200',
}

/** The final avatar at a glance, like a card in the owner's Avatars OS: read from the final avatar by the AI. */
export function AvatarSummary({ fields }: { fields: AvatarFields }) {
  const facts: [string, string][] = ([
    ['Age', fields.ageRange],
    ['Gender', fields.gender],
    ['Location', fields.location],
    ['Income', fields.income],
    ['Company revenue', fields.companyRevenue],
    ['Market size', fields.nicheSize],
  ] as [string, string][]).filter(([, v]) => v && v.trim())
  return (
    <div className="mb-5 rounded-xl border border-brand-glow/30 bg-brand/[0.07] p-4">
      <div className="flex flex-wrap items-center gap-2">
        <h4 className="mr-1 text-base font-semibold text-white">{fields.name || 'Customer avatar'}</h4>
        {fields.coreDesire && (
          <span className={`rounded-full px-2.5 py-0.5 text-xs ${DESIRE_TONE[fields.coreDesire] ?? 'bg-white/10 text-gray-300'}`}>{fields.coreDesire}</span>
        )}
        {fields.personalityTypes?.map((p) => (
          <span key={p} className="rounded-full border border-white/15 px-2 py-0.5 font-mono text-[11px] text-gray-300">{p}</span>
        ))}
      </div>
      {fields.oneLiner && <p className="mt-1.5 text-sm text-gray-300">{fields.oneLiner}</p>}
      {fields.niches?.length > 0 && (
        <div className="mt-2 flex flex-wrap gap-1.5">
          {fields.niches.map((n) => <span key={n} className="rounded-md bg-white/5 px-2 py-0.5 text-xs text-gray-300">{n}</span>)}
        </div>
      )}
      {facts.length > 0 && (
        <dl className="mt-3 grid grid-cols-2 gap-x-4 gap-y-2 text-xs sm:grid-cols-3">
          {facts.map(([k, v]) => (
            <div key={k} className="min-w-0">
              <dt className="text-gray-500">{k}</dt>
              <dd className="break-words text-gray-200">{v}</dd>
            </div>
          ))}
        </dl>
      )}
    </div>
  )
}
