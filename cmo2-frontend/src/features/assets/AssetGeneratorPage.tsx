import { useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { GlassCard, PageHeader } from '../../components/ui/GlassCard'
import RequireRole from '../../app/guards/RequireRole'
import { apiErrorMessage } from '../../lib/api'
import { listCompanies } from '../companies/companiesApi'
import { getCustomerProfile } from '../customers/customersApi'
import { assetBody, currentUsage, generateAsset, listAssets, rejectAsset, translateAsset } from './assetsApi'
import type { AiUsage, Asset, AssetTypeKey, Company, CustomerProfile } from '../../lib/types'
import {
  type DraftGroup, type LibraryFilter, LIBRARY_FILTERS, STATUS_LABEL, filterOf, groupDrafts, needsSpanish, shortDate,
  spanishComesOnApproval,
} from './draftGroups'

const TYPES: { key: AssetTypeKey; label: string }[] = [
  { key: 'EMAIL', label: 'Email' },
  { key: 'EMAIL_SEQUENCE', label: 'Email Sequence' },
  { key: 'EBOOK', label: 'eBook' },
  { key: 'BLOG_POST', label: 'Blog Post' },
  { key: 'SOCIAL_MEDIA', label: 'Social Media' },
  { key: 'LANDING_PAGE', label: 'Landing Page' },
  { key: 'SMS_CAMPAIGN', label: 'SMS Campaign' },
  { key: 'CHATBOT_SCRIPT', label: 'Chatbot Script' },
  { key: 'VOICE_AGENT', label: 'Voice AI Agent' },
  { key: 'WEBSITE', label: 'Website' },
]
const TYPE_KEYS = new Set<string>(TYPES.map((t) => t.key))
const typeLabel = (type: string) => TYPES.find((t) => t.key === type)?.label ?? type.replace(/_/g, ' ').toLowerCase()
const DISCARD_REASON = 'Discarded from the Asset Generator'
/** A waiting draft of the same type this recent counts as a likely duplicate. */
const DUPLICATE_WINDOW_MS = 24 * 60 * 60 * 1000

function ago(iso: string): string {
  const mins = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 60_000))
  if (mins < 1) return 'just now'
  if (mins < 60) return `${mins} min ago`
  const hours = Math.round(mins / 60)
  return `${hours} hour${hours === 1 ? '' : 's'} ago`
}

/** Link to this draft in Approvals, on the tab it's in. */
function approvalsLink(a: Asset): string {
  const q = new URLSearchParams({ companyId: String(a.companyId), asset: String(a.id) })
  const f = filterOf(a.status)
  if (f && f !== 'WAITING') q.set('status', f)
  return `/approvals?${q}`
}

export default function AssetGeneratorPage() {
  const qc = useQueryClient()
  const { data: companies } = useQuery<Company[]>({ queryKey: ['companies'], queryFn: listCompanies })
  const activeCompanies = useMemo(() => (companies ?? []).filter((c) => c.status === 'ACTIVE'), [companies])

  // Customer, type, open draft and library filters live in the URL, so leaving the page,
  // refreshing or sharing the link brings back the same view.
  const [params, setParams] = useSearchParams()
  const update = (changes: Record<string, string | null>) => {
    const next = new URLSearchParams(params)
    for (const [k, v] of Object.entries(changes)) {
      if (v == null || v === '') next.delete(k)
      else next.set(k, v)
    }
    setParams(next, { replace: true })
  }
  const companyParam = Number(params.get('companyId'))
  const companyId = activeCompanies.some((c) => c.id === companyParam) ? companyParam : activeCompanies[0]?.id ?? null
  const typeParam = params.get('type')
  const type: AssetTypeKey = typeParam && TYPE_KEYS.has(typeParam) ? (typeParam as AssetTypeKey) : 'EMAIL_SEQUENCE'
  const assetParam = params.get('asset') ? Number(params.get('asset')) : null
  const lang: 'EN' | 'ES' = params.get('lang') === 'ES' ? 'ES' : 'EN'
  const filterParam = params.get('show') as LibraryFilter | null
  const filter: LibraryFilter = LIBRARY_FILTERS.some((f) => f.key === filterParam) ? filterParam! : 'WAITING'
  const allTypes = params.get('types') === 'all'

  const [brief, setBrief] = useState('')
  const [error, setError] = useState<string | null>(null)
  /** Why the last generation's Spanish translation failed, keyed by the English draft. */
  const [translationError, setTranslationError] = useState<{ assetId: number; message: string | null } | null>(null)
  const [discarding, setDiscarding] = useState<number | null>(null)
  /** Set when Generate found recent waiting drafts of the same type; the owner chooses what to do. */
  const [duplicates, setDuplicates] = useState<DraftGroup[] | null>(null)

  // The customer's "Spanish copies" switch. When it's off, no Spanish is written on approval
  // and the library doesn't nag about missing Spanish copies.
  const profileQuery = useQuery<CustomerProfile>({
    queryKey: ['customers', companyId, 'profile'],
    queryFn: () => getCustomerProfile(companyId!),
    enabled: companyId !== null,
    retry: false,
  })
  const spanishOff = profileQuery.data?.spanishCopies === false

  const { data: usage } = useQuery<AiUsage>({
    queryKey: ['usage', 'current'],
    queryFn: currentUsage,
    refetchInterval: 20_000,
  })

  const assetsQuery = useQuery<Asset[]>({
    queryKey: ['assets', companyId],
    queryFn: () => listAssets(companyId!),
    enabled: companyId !== null,
  })
  const groups = useMemo(() => groupDrafts(assetsQuery.data ?? []), [assetsQuery.data])

  /** Adds new drafts to the cached library at once, so the preview doesn't wait for the refetch. */
  const remember = (...added: (Asset | null)[]) => {
    qc.setQueryData<Asset[]>(['assets', companyId], (old) => {
      const fresh = added.filter((a): a is Asset => a != null)
      return [...fresh, ...(old ?? []).filter((a) => !fresh.some((f) => f.id === a.id))]
    })
    qc.invalidateQueries({ queryKey: ['assets', companyId] })
    qc.invalidateQueries({ queryKey: ['usage', 'current'] })
  }

  const generate = useMutation({
    mutationFn: () => generateAsset(companyId!, type, brief.trim()),
    onMutate: () => setError(null),
    onSuccess: (res) => {
      setDuplicates(null)
      remember(res.english, res.spanish)
      setTranslationError(res.translationError ? { assetId: res.english.id, message: res.translationError } : null)
      update({ asset: String(res.english.id), lang: null, show: null })
    },
    onError: (err) => setError(apiErrorMessage(err, 'Generation failed')),
  })

  const translate = useMutation({
    mutationFn: (assetId: number) => translateAsset(assetId),
    onSuccess: (spanish) => {
      remember(spanish)
      setTranslationError((t) => (t && t.assetId === spanish.parentAssetId ? null : t))
    },
  })

  const discard = useMutation({
    mutationFn: async (g: DraftGroup) => {
      await rejectAsset(g.main.id, DISCARD_REASON)
      if (g.spanish?.status === 'PENDING_APPROVAL') await rejectAsset(g.spanish.id, DISCARD_REASON)
    },
    onSuccess: () => {
      setDiscarding(null)
      qc.invalidateQueries({ queryKey: ['assets', companyId] })
      qc.invalidateQueries({ queryKey: ['approvals'] })
    },
  })

  // The open draft: the one in the URL, else the newest waiting draft of the chosen type.
  const requested = assetParam == null ? null
    : groups.find((g) => g.main.id === assetParam || g.spanish?.id === assetParam) ?? null
  const latest = groups.find((g) => g.main.type === type && filterOf(g.main.status) === 'WAITING') ?? null
  const open = assetParam != null ? requested : latest
  const openLang: 'EN' | 'ES' = open && assetParam != null && open.spanish?.id === assetParam && params.get('lang') == null ? 'ES' : lang
  const shown = !open ? null
    : openLang === 'ES' ? (open.main.language === 'ES' ? open.main : open.spanish)
    : open.main.language === 'EN' ? open.main : null
  const failure = open && translationError?.assetId === open.main.id ? translationError : null

  const inType = groups.filter((g) => allTypes || g.main.type === type)
  const counts = LIBRARY_FILTERS.reduce<Record<LibraryFilter, number>>((acc, f) => {
    acc[f.key] = f.key === 'ALL' ? inType.length : inType.filter((g) => filterOf(g.main.status) === f.key).length
    return acc
  }, { WAITING: 0, APPROVED: 0, DEPLOYED: 0, REJECTED: 0, ALL: 0 })
  const listed = filter === 'ALL' ? inType : inType.filter((g) => filterOf(g.main.status) === filter)

  const openDraft = (g: DraftGroup) => {
    update({
      asset: String(g.main.id),
      lang: null,
      type: TYPE_KEYS.has(g.main.type) ? g.main.type : null,
    })
    window.scrollTo({ top: 0, behavior: 'smooth' })
  }

  /** Generate, unless a waiting draft of the same type was made recently: then ask first. */
  const onGenerate = () => {
    const recent = groups.filter((g) => g.main.type === type && g.main.status === 'PENDING_APPROVAL'
      && Date.now() - new Date(g.main.createdAt).getTime() < DUPLICATE_WINDOW_MS)
    if (recent.length > 0) setDuplicates(recent)
    else generate.mutate()
  }
  const duplicateWarning = duplicates && duplicates.length > 0 && duplicates[0].main.type === type ? duplicates : null

  const usedPct = usage && usage.tokenCeiling > 0 ? Math.min(100, (usage.tokensUsed / usage.tokenCeiling) * 100) : 0

  return (
    <div>
      <PageHeader
        title="AI Asset Generator"
        subtitle="Generate on-brand content in English. Nothing is published before you approve it, and the Spanish copy is written when you do."
        action={
          <select className="input w-48" value={companyId ?? ''}
                  onChange={(e) => update({ companyId: e.target.value, asset: null, lang: null })}>
            {activeCompanies.length === 0 && <option value="">No companies</option>}
            {activeCompanies.map((c) => (
              <option key={c.id} value={c.id}>{c.name}</option>
            ))}
          </select>
        }
      />

      {/* Token meter */}
      {usage && (
        <GlassCard className="mb-6">
          <div className="flex items-center justify-between text-sm">
            <span className="text-gray-300">AI tokens this period ({usage.period})</span>
            <span className="text-gray-400">
              {usage.tokensUsed.toLocaleString()} / {usage.tokenCeiling.toLocaleString()}
            </span>
          </div>
          <div className="mt-2 h-2 w-full overflow-hidden rounded-full bg-white/10">
            <div className={`h-full rounded-full ${usedPct > 90 ? 'bg-red-400' : 'bg-brand'}`} style={{ width: `${usedPct}%` }} />
          </div>
        </GlassCard>
      )}

      {activeCompanies.length === 0 ? (
        <GlassCard><p className="text-sm text-gray-300">Add a company first.</p></GlassCard>
      ) : (
        <div className="grid gap-6 lg:grid-cols-[16rem_1fr]">
          {/* Type sidebar + config */}
          <div className="space-y-4">
            <GlassCard>
              <div className="mb-2 text-xs font-semibold uppercase tracking-wide text-gray-400">Asset type</div>
              <div className="space-y-1">
                {TYPES.map((t) => (
                  <button
                    key={t.key}
                    onClick={() => update({ type: t.key, asset: null, lang: null })}
                    className={`block w-full rounded-lg px-3 py-2 text-left text-sm transition ${
                      type === t.key ? 'bg-brand/20 text-white' : 'text-gray-400 hover:bg-white/5'
                    }`}
                  >
                    {t.label}
                  </button>
                ))}
              </div>
            </GlassCard>

            <GlassCard>
              <label className="label">Brief (optional)</label>
              <textarea
                className="input h-28 resize-none"
                placeholder="Audience, offer, tone…"
                value={brief}
                onChange={(e) => setBrief(e.target.value)}
              />
              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={
                <p className="mt-3 text-xs text-gray-500">Your role can view but not generate.</p>
              }>
                <button
                  className="btn-primary mt-3 w-full"
                  disabled={companyId === null || generate.isPending || duplicateWarning != null}
                  onClick={onGenerate}
                >
                  {generate.isPending ? (type === 'WEBSITE' ? 'Writing 6 pages…' : 'Generating…') : `✦ Generate ${typeLabel(type)}`}
                </button>
                {type === 'WEBSITE' && (
                  <p className="mt-2 text-xs text-gray-500">
                    Writes 6 pages (Home, Services, About Us, Contact Us, FAQ, Get started) and adds a Thank you page and a
                    Privacy Policy template. Takes a few minutes. Open it in Approvals to see the pages.
                  </p>
                )}
                {duplicateWarning && (
                  <div role="alert" className="mt-3 rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-xs text-amber-200">
                    <p>
                      You already have {duplicateWarning.length === 1 ? 'a waiting' : `${duplicateWarning.length} waiting`}{' '}
                      {typeLabel(type)} draft{duplicateWarning.length === 1 ? '' : 's'} for this customer
                      (newest {ago(duplicateWarning[0].main.createdAt)}). A new one uses more AI tokens.
                    </p>
                    <div className="mt-2 flex flex-wrap gap-3">
                      <button className="underline hover:text-white" onClick={() => { openDraft(duplicateWarning[0]); setDuplicates(null) }}>
                        Open it
                      </button>
                      <button className="underline hover:text-white" onClick={() => { setDuplicates(null); generate.mutate() }}>
                        Generate anyway
                      </button>
                      <button className="text-gray-400 underline hover:text-white" onClick={() => setDuplicates(null)}>Cancel</button>
                    </div>
                  </div>
                )}
              </RequireRole>
            </GlassCard>
          </div>

          {/* Preview + library */}
          <div className="space-y-4">
            {error && (
              <div className="rounded-lg border border-red-500/30 bg-red-500/10 px-3 py-2 text-sm text-red-300">{error}</div>
            )}

            {failure && open && !open.spanish && (
              <div role="alert" className="rounded-lg border border-amber-500/30 bg-amber-500/10 px-3 py-2 text-sm text-amber-200">
                <p>
                  The English draft is saved, but the Spanish translation failed
                  {failure.message ? `: ${failure.message}` : '.'}
                </p>
                <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
                  <div className="mt-2 flex flex-wrap items-center gap-3">
                    <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={translate.isPending}
                            onClick={() => translate.mutate(open.main.id)}>
                      {translate.isPending ? 'Translating…' : 'Translate to Spanish'}
                    </button>
                    {translate.isError && <span className="text-xs text-red-300">{apiErrorMessage(translate.error, 'Translation failed')}</span>}
                  </div>
                </RequireRole>
              </div>
            )}

            <Preview
              open={open}
              shown={shown}
              lang={openLang}
              isLatest={assetParam == null}
              loading={assetsQuery.isLoading}
              missing={assetParam != null && assetsQuery.isSuccess && requested == null}
              type={type}
              translating={translate.isPending}
              spanishOff={spanishOff}
              onLang={(l) => update({ asset: open ? String(open.main.id) : null, lang: l === 'ES' ? 'ES' : null })}
              onTranslate={(id) => translate.mutate(id)}
              onClose={() => update({ asset: null, lang: null })}
            />

            <GlassCard>
              <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
                <h2 className="text-sm font-semibold text-white">
                  Asset library{!allTypes && <span className="font-normal text-gray-400"> · {typeLabel(type)}</span>}
                </h2>
                <label className="flex items-center gap-2 text-xs text-gray-400">
                  <input type="checkbox" checked={allTypes} onChange={(e) => update({ types: e.target.checked ? 'all' : null })} />
                  Show all types
                </label>
              </div>
              <div className="mb-3 flex flex-wrap gap-1 text-xs" role="tablist" aria-label="Filter by status">
                {LIBRARY_FILTERS.map((f) => (
                  <button
                    key={f.key}
                    role="tab"
                    aria-selected={filter === f.key}
                    onClick={() => update({ show: f.key === 'WAITING' ? null : f.key })}
                    className={`rounded-full border px-3 py-1 ${
                      filter === f.key ? 'border-brand bg-brand text-white' : 'border-white/10 text-gray-400 hover:bg-white/5'
                    }`}
                  >
                    {f.label} <span className="opacity-70">{counts[f.key]}</span>
                  </button>
                ))}
              </div>

              {translate.isError && !failure && (
                <p role="alert" className="mb-2 text-xs text-red-300">{apiErrorMessage(translate.error, 'Translation failed')}</p>
              )}
              {discard.isError && (
                <p role="alert" className="mb-2 text-xs text-red-300">{apiErrorMessage(discard.error, 'Could not discard the draft')}</p>
              )}

              {assetsQuery.isLoading ? (
                <p className="text-sm text-gray-400">Loading drafts…</p>
              ) : assetsQuery.isError ? (
                <p className="text-sm text-red-300">{apiErrorMessage(assetsQuery.error, 'Could not load the library')}</p>
              ) : listed.length === 0 ? (
                <p className="py-4 text-sm text-gray-400">
                  {groups.length === 0 ? 'No drafts yet: generate one above.'
                    : `No ${filter === 'ALL' ? '' : LIBRARY_FILTERS.find((f) => f.key === filter)!.label.toLowerCase() + ' '}drafts${allTypes ? '' : ` of this type`}.`}
                </p>
              ) : (
                <ul className="divide-y divide-white/5">
                  {listed.map((g) => {
                    const a = g.main
                    const selected = open?.main.id === a.id
                    const waiting = a.status === 'PENDING_APPROVAL'
                    return (
                      <li key={a.id} className={`-mx-2 rounded-lg px-2 py-2 text-sm ${selected ? 'bg-brand/10' : ''}`}>
                        <div className="flex flex-wrap items-center justify-between gap-2">
                          <button className="min-w-0 flex-1 text-left" onClick={() => openDraft(g)}>
                            <span className="block truncate text-gray-200 hover:text-white">{a.title ?? typeLabel(a.type)}</span>
                            <span className="text-xs text-gray-500">
                              {shortDate(a.createdAt)}
                              {allTypes && ` · ${typeLabel(a.type)}`}
                              {' · '}{a.language}{g.spanish ? ' + ES' : ''}
                              {' · '}<span className={waiting ? 'text-amber-300' : a.status === 'REJECTED' ? 'text-red-300' : 'text-emerald-300'}>
                                {STATUS_LABEL[a.status]}
                              </span>
                            </span>
                          </button>
                          <span className="flex flex-wrap items-center gap-3 text-xs">
                            {needsSpanish(g) && !spanishOff && (
                              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']}>
                                <button className="text-brand-glow underline disabled:opacity-50" disabled={translate.isPending}
                                        title={spanishComesOnApproval(g) ? 'The Spanish copy is written when you approve this draft' : undefined}
                                        onClick={() => translate.mutate(a.id)}>
                                  {spanishComesOnApproval(g) ? 'ES on approval · translate now' : 'ES missing · translate'}
                                </button>
                              </RequireRole>
                            )}
                            <button className="text-gray-300 underline hover:text-white" onClick={() => openDraft(g)}>View</button>
                            <RequireRole allow={['OWNER', 'ADMIN']}>
                              <Link className="text-gray-300 underline hover:text-white" to={approvalsLink(a)}>Open in Approvals</Link>
                              {waiting && (discarding === a.id ? (
                                <span className="flex items-center gap-2 text-gray-300">
                                  Discard{g.spanish ? ' EN + ES' : ''}?
                                  <button className="text-red-300 underline disabled:opacity-50" disabled={discard.isPending}
                                          onClick={() => discard.mutate(g)}>
                                    {discard.isPending ? 'Discarding…' : 'Yes'}
                                  </button>
                                  <button className="underline" onClick={() => setDiscarding(null)}>No</button>
                                </span>
                              ) : (
                                <button className="text-red-300/80 underline hover:text-red-300"
                                        onClick={() => { discard.reset(); setDiscarding(a.id) }}>
                                  Discard
                                </button>
                              ))}
                            </RequireRole>
                          </span>
                        </div>
                      </li>
                    )
                  })}
                </ul>
              )}
            </GlassCard>
          </div>
        </div>
      )}
    </div>
  )
}

function Preview(props: {
  open: DraftGroup | null
  shown: Asset | null
  lang: 'EN' | 'ES'
  isLatest: boolean
  loading: boolean
  missing: boolean
  type: AssetTypeKey
  translating: boolean
  spanishOff: boolean
  onLang: (l: 'EN' | 'ES') => void
  onTranslate: (id: number) => void
  onClose: () => void
}) {
  const { open, shown, lang, isLatest, loading, missing, type } = props
  if (loading) {
    return <GlassCard><div className="py-12 text-center text-sm text-gray-400">Loading drafts…</div></GlassCard>
  }
  if (missing) {
    return (
      <GlassCard>
        <div className="py-12 text-center text-sm text-gray-400">
          That draft isn't in this customer's library.{' '}
          <button className="text-brand-glow underline" onClick={props.onClose}>Show the latest draft</button>
        </div>
      </GlassCard>
    )
  }
  if (!open) {
    return (
      <GlassCard>
        <div className="py-12 text-center text-sm text-gray-400">
          No {typeLabel(type)} waiting for approval. Click <span className="text-brand-glow">Generate</span> to write one,
          or open any draft from the library below.
        </div>
      </GlassCard>
    )
  }
  const a = shown ?? open.main
  return (
    <GlassCard>
      <div className="mb-3 flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0">
          {isLatest && <p className="mb-1 text-xs font-semibold uppercase tracking-wide text-brand-glow">Latest waiting draft</p>}
          <h3 className="font-semibold text-white">{a.title ?? typeLabel(a.type)}</h3>
          <p className="text-xs text-gray-500">
            {typeLabel(a.type)} · {shortDate(a.createdAt)} · v{a.version} · {STATUS_LABEL[a.status]} · {a.tokensUsed.toLocaleString()} tokens
          </p>
          {a.reviewNote && (
            <p className="mt-1 text-xs text-gray-400">{a.status === 'REJECTED' ? 'Rejected: ' : 'Note: '}{a.reviewNote}</p>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <div className="flex rounded-lg border border-white/10 p-0.5 text-xs">
            {(['EN', 'ES'] as const).map((l) => (
              <button
                key={l}
                onClick={() => props.onLang(l)}
                className={`rounded px-2 py-1 ${lang === l ? 'bg-brand text-white' : 'text-gray-400'}`}
              >
                {l}
              </button>
            ))}
          </div>
          <RequireRole allow={['OWNER', 'ADMIN']}>
            <Link className="btn-primary" to={approvalsLink(open.main)}>
              {open.main.status === 'PENDING_APPROVAL' ? 'Review & approve' : 'Open in Approvals'}
            </Link>
          </RequireRole>
        </div>
      </div>
      {shown ? (
        <pre className="max-h-[28rem] overflow-auto whitespace-pre-wrap rounded-lg bg-black/30 p-4 text-xs text-gray-200">
          {assetBody(shown)}
        </pre>
      ) : (
        <div className="py-12 text-center text-sm text-gray-400">
          {lang === 'EN' ? 'This draft is in Spanish only: switch to ES.' : props.spanishOff && needsSpanish(open) ? (
            <>
              Spanish copies are off for this customer, so none is written on approval.{' '}
              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={<span />}>
                <button className="text-brand-glow underline disabled:opacity-50" disabled={props.translating}
                        onClick={() => props.onTranslate(open.main.id)}>
                  {props.translating ? 'Translating…' : 'Translate this one anyway'}
                </button>
              </RequireRole>
            </>
          ) : needsSpanish(open) ? (
            <>
              {spanishComesOnApproval(open)
                ? 'The Spanish copy is written when you approve the English draft, from the approved text.'
                : 'No Spanish copy yet.'}{' '}
              <RequireRole allow={['OWNER', 'ADMIN', 'STRATEGIST']} fallback={<span />}>
                <button className="text-brand-glow underline disabled:opacity-50" disabled={props.translating}
                        onClick={() => props.onTranslate(open.main.id)}>
                  {props.translating ? 'Translating…' : spanishComesOnApproval(open) ? 'Translate now instead' : 'Translate to Spanish'}
                </button>
              </RequireRole>
            </>
          ) : 'This draft has no Spanish copy.'}
        </div>
      )}
    </GlassCard>
  )
}
