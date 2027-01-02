import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { GlassCard, PageHeader } from '../../components/ui/GlassCard'
import RequireRole from '../../app/guards/RequireRole'
import { apiErrorMessage } from '../../lib/api'
import { listCompanies } from '../companies/companiesApi'
import { CustomerOptions } from '../customers/CustomerPicker'
import { typeLabel, typeOrder } from './assetTypes'
import {
  approveAsset, assetBody, editAssetContent, listApprovals, listSocialAccounts, publishAsset, rejectAsset,
  splitEmailSequence, splitInto,
} from './assetsApi'
import type { ApprovalItem, Asset, AssetStatus, Company, SocialAccounts, StudioFormat } from '../../lib/types'
import { spanishOnApproval } from './draftGroups'
import { listStudioFormats } from '../studio/studioApi'
import EmailPanel, { EbookPanel, EmailHeader } from './EmailPanel'
import LandingPanel from './LandingPanel'
import BlogPanel from './BlogPanel'
import VoiceAgentPanel from './VoiceAgentPanel'
import WebsitePanel from './WebsitePanel'
import ChatAgentPanel from './ChatAgentPanel'
import SmsPanel from './SmsPanel'

const TABS: { status: AssetStatus; label: string }[] = [
  { status: 'PENDING_APPROVAL', label: 'Waiting' },
  { status: 'APPROVED', label: 'Approved' },
  { status: 'DEPLOYED', label: 'Published' },
  { status: 'REJECTED', label: 'Rejected' },
]

export default function ApprovalsPage() {
  const [params, setParams] = useSearchParams()
  const companyId = params.get('companyId') ? Number(params.get('companyId')) : undefined
  const status = (params.get('status') as AssetStatus | null) ?? 'PENDING_APPROVAL'
  // Opened from the Asset Generator: show just that draft (and its Spanish copy).
  const assetId = params.get('asset') ? Number(params.get('asset')) : null
  // One kind of asset only (e.g. SMS_CAMPAIGN); kept in the URL so a reload keeps it.
  const type = params.get('type')
  const setParam = (key: string, value?: string) => {
    const next = new URLSearchParams(params)
    if (value) next.set(key, value)
    else next.delete(key)
    setParams(next, { replace: true })
  }

  const companies = useQuery<Company[]>({ queryKey: ['companies'], queryFn: listCompanies })
  // After approving an English draft, its Spanish copy is written in the background: refresh for a
  // minute so it appears under Waiting without a reload.
  const [translatingUntil, setTranslatingUntil] = useState<number | null>(null)
  const queue = useQuery<ApprovalItem[]>({
    queryKey: ['approvals', companyId ?? 'all', status],
    queryFn: () => listApprovals({ companyId, status }),
    refetchInterval: () => (translatingUntil != null && Date.now() < translatingUntil ? 4000 : false),
  })
  const onApproved = (a: Asset) => {
    if (a.language === 'EN' && a.parentAssetId == null && spanishOnApproval(a)) setTranslatingUntil(Date.now() + 60_000)
  }
  useEffect(() => {
    if (translatingUntil == null) return
    const t = setTimeout(() => setTranslatingUntil(null), Math.max(0, translatingUntil - Date.now()))
    return () => clearTimeout(t)
  }, [translatingUntil])
  const translating = translatingUntil != null

  const opened = (queue.data ?? []).filter((item) =>
    assetId == null || item.asset.id === assetId || item.asset.parentAssetId === assetId)
  // A Spanish copy has its draft's type, so pairs stay together.
  const shown = type ? opened.filter((item) => item.asset.type === type) : opened
  const counts = new Map<string, number>()
  for (const item of opened) counts.set(item.asset.type, (counts.get(item.asset.type) ?? 0) + 1)
  if (type && !counts.has(type)) counts.set(type, 0)
  const typeCounts = [...counts.entries()].sort((a, b) => typeOrder(a[0]) - typeOrder(b[0]))
  const tabLabel = TABS.find((t) => t.status === status)?.label ?? status

  return (
    <div>
      <PageHeader
        title="Approvals"
        subtitle="Everything CMO² writes for a customer waits here. Nothing reaches their audience until you approve it."
      />
      <RequireRole
        allow={['OWNER', 'ADMIN']}
        fallback={<GlassCard><p className="text-sm text-gray-400">Only the owner or an admin can review drafts.</p></GlassCard>}
      >
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <div className="flex rounded-lg border border-white/10 p-0.5 text-xs">
            {TABS.map((t) => (
              <button
                key={t.status}
                onClick={() => {
                  const next = new URLSearchParams(params)
                  if (t.status === 'PENDING_APPROVAL') next.delete('status')
                  else next.set('status', t.status)
                  next.delete('asset')
                  setParams(next, { replace: true })
                }}
                className={`rounded px-3 py-1 ${status === t.status ? 'bg-brand text-white' : 'text-gray-400'}`}
              >
                {t.label}
              </button>
            ))}
          </div>
          <select
            className="input h-8 w-auto py-0 text-xs"
            value={companyId ?? ''}
            onChange={(e) => setParam('companyId', e.target.value || undefined)}
          >
            <option value="">All customers</option>
            <CustomerOptions companies={companies.data ?? []} />
          </select>
          <select
            aria-label="Asset type"
            className="input h-8 w-auto py-0 text-xs"
            value={type ?? ''}
            onChange={(e) => setParam('type', e.target.value || undefined)}
            disabled={!queue.data}
          >
            <option value="">All types ({opened.length})</option>
            {typeCounts.map(([t, n]) => <option key={t} value={t}>{typeLabel(t)} ({n})</option>)}
          </select>
        </div>

        {queue.isLoading && <GlassCard><p className="text-sm text-gray-400">Loading drafts…</p></GlassCard>}
        {queue.isError && (
          <GlassCard><p className="text-sm text-red-300">{apiErrorMessage(queue.error, 'Could not load drafts')}</p></GlassCard>
        )}
        {assetId != null && queue.data && (
          <div className="mb-4 flex flex-wrap items-center gap-3 rounded-lg border border-brand/30 bg-brand/10 px-3 py-2 text-sm text-gray-200">
            {shown.length > 0
              ? 'Showing the draft you opened from the Asset Generator.'
              : `That draft isn't under ${tabLabel} any more.`}
            <button className="text-brand-glow underline" onClick={() => setParam('asset')}>Show all</button>
          </div>
        )}
        {translating && (
          <div role="status" className="mb-4 flex flex-wrap items-center gap-3 rounded-lg border border-emerald-500/30 bg-emerald-500/10 px-3 py-2 text-sm text-emerald-200">
            Approved. The Spanish copy is being written from the approved text and will appear under Waiting in a moment.
            <button className="underline" onClick={() => setTranslatingUntil(null)}>Dismiss</button>
          </div>
        )}
        {queue.data && queue.data.length === 0 && !type && (
          <GlassCard>
            <p className="py-8 text-center text-sm text-gray-400">
              {status === 'PENDING_APPROVAL' ? 'Nothing waiting for approval.' : 'Nothing here.'}
            </p>
          </GlassCard>
        )}
        {queue.data && type && shown.length === 0 && (
          <GlassCard>
            <div className="flex flex-wrap items-center justify-center gap-3 py-8 text-sm text-gray-400">
              No {typeLabel(type)} drafts under {tabLabel}.
              <button className="text-brand-glow underline" onClick={() => setParam('type')}>Show all types</button>
            </div>
          </GlassCard>
        )}
        <div className="space-y-4">
          {shown.map((item) => <DraftCard key={item.asset.id} item={item} onApproved={onApproved} />)}
        </div>
      </RequireRole>
    </div>
  )
}

function DraftCard({ item, onApproved }: { item: ApprovalItem; onApproved: (asset: Asset) => void }) {
  const qc = useQueryClient()
  const a = item.asset
  const format = useFormat(a.contentFormat)
  const pending = a.status === 'PENDING_APPROVAL'
  const [text, setText] = useState(() => assetBody(a))
  const [rejecting, setRejecting] = useState(false)
  const [reason, setReason] = useState('')
  const [error, setError] = useState<string | null>(null)
  const refresh = () => qc.invalidateQueries({ queryKey: ['approvals'] })
  const fail = (fallback: string) => (err: unknown) => setError(apiErrorMessage(err, fallback))

  const edited = text.trim() !== assetBody(a).trim()
  const save = useMutation({ mutationFn: () => editAssetContent(a.id, text), onSuccess: refresh, onError: fail('Could not save the edit') })
  const approve = useMutation({
    mutationFn: async () => {
      if (edited) await editAssetContent(a.id, text)
      return approveAsset(a.id)
    },
    onSuccess: (approved) => { onApproved(approved); refresh() },
    onError: fail('Could not approve'),
  })
  const reject = useMutation({ mutationFn: () => rejectAsset(a.id, reason.trim()), onSuccess: refresh, onError: fail('Could not reject') })
  const busy = save.isPending || approve.isPending || reject.isPending

  return (
    <GlassCard>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h3 className="font-semibold text-white">{item.companyName ?? `Customer #${a.companyId}`}</h3>
          <p className="text-xs text-gray-500">
            {format ? `${format.platformLabel} · ${format.label.toLowerCase()}` : a.type.replace(/_/g, ' ').toLowerCase()}
            {' '}· {a.language} · v{a.version} · {new Date(a.createdAt).toLocaleString()}
          </p>
          {a.suggestedPublishAt && (
            <p className="mt-1 text-xs text-brand-glow">
              Smart Schedule suggests {new Date(a.suggestedPublishAt).toLocaleString()} (only once you approve and publish)
            </p>
          )}
        </div>
        <StatusPill status={a.status} />
      </div>

      {item.email && <EmailHeader email={item.email} />}

      {pending ? (
        <textarea
          className="input mt-3 min-h-[180px] font-mono text-xs"
          value={text}
          onChange={(e) => setText(e.target.value)}
        />
      ) : (
        <pre className="mt-3 max-h-72 overflow-auto whitespace-pre-wrap rounded-lg bg-black/30 p-3 text-xs text-gray-200">
          {assetBody(a)}
        </pre>
      )}

      {a.reviewNote && (
        <p className="mt-2 text-xs text-gray-400">
          {a.status === 'REJECTED' ? 'Rejected: ' : 'Note: '}{a.reviewNote}
        </p>
      )}

      {pending && (
        <div className="mt-3 flex flex-wrap items-center gap-2">
          <button className="btn-primary" disabled={busy || !text.trim()} onClick={() => { setError(null); approve.mutate() }}>
            {approve.isPending ? 'Approving…' : edited ? 'Save & approve' : 'Approve'}
          </button>
          {edited && (
            <button className="btn-ghost" disabled={busy || !text.trim()} onClick={() => { setError(null); save.mutate() }}>
              {save.isPending ? 'Saving…' : 'Save edit'}
            </button>
          )}
          {!rejecting ? (
            <button className="btn-ghost hover:text-red-300" disabled={busy} onClick={() => setRejecting(true)}>Reject</button>
          ) : (
            <form
              className="flex flex-1 flex-wrap gap-2"
              onSubmit={(e) => { e.preventDefault(); setError(null); reject.mutate() }}
            >
              <input
                className="input h-9 min-w-[220px] flex-1"
                placeholder="Why? (kept with the draft)"
                maxLength={1000}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
              />
              <button type="submit" className="btn-ghost text-red-300" disabled={busy || !reason.trim()}>
                {reject.isPending ? 'Rejecting…' : 'Confirm reject'}
              </button>
              <button type="button" className="btn-ghost" onClick={() => setRejecting(false)}>Cancel</button>
            </form>
          )}
        </div>
      )}

      {a.type === 'EMAIL' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <EmailPanel item={item} onDone={refresh} />}
      {a.type === 'LANDING_PAGE' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <LandingPanel item={item} onDone={refresh} />}
      {blogPost(a) && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <BlogPanel item={item} onDone={refresh} />}
      {a.type === 'VOICE_AGENT' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <VoiceAgentPanel item={item} onDone={refresh} />}
      {a.type === 'WEBSITE' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <WebsitePanel item={item} onDone={refresh} />}
      {a.type === 'CHATBOT_SCRIPT' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <ChatAgentPanel item={item} onDone={refresh} />}
      {a.type === 'SMS_CAMPAIGN' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <SmsPanel item={item} onDone={refresh} />}
      {a.type === 'EBOOK' && (a.status === 'APPROVED' || a.status === 'DEPLOYED') && <EbookPanel item={item} copyText={assetBody(a)} />}
      {a.type === 'EMAIL_SEQUENCE' && (pending || a.status === 'APPROVED') && <SplitPanel item={item} onDone={refresh} />}
      {a.status === 'APPROVED' && !OWN_PANEL.has(a.type) && !blogPost(a) && (
        <PublishPanel item={item} onDone={refresh} />
      )}

      {/* An approved draft GHL can't publish only gets "copy the text", so an old failed attempt would just be noise. */}
      {item.latestDeployment && !OWN_PANEL.has(a.type) && !blogPost(a) && (postLike(item) || a.status !== 'APPROVED') && <LastAttempt item={item} />}

      {error && <p className="mt-3 text-sm text-red-300">{error}</p>}
    </GlassCard>
  )
}

/** The Content Studio format a draft was written for, if any (the catalogue is fetched once and cached). */
function useFormat(key: string | null): StudioFormat | undefined {
  const formats = useQuery<StudioFormat[]>({ queryKey: ['studio', 'formats'], queryFn: listStudioFormats, staleTime: Infinity })
  return key ? formats.data?.find((f) => f.key === key) : undefined
}

/** Kinds with their own panel (emails, landing pages, eBooks, sequences), which shows their own history. */
const OWN_PANEL = new Set(['EMAIL', 'LANDING_PAGE', 'EBOOK', 'EMAIL_SEQUENCE', 'VOICE_AGENT', 'WEBSITE', 'CHATBOT_SCRIPT', 'SMS_CAMPAIGN'])

/** Blog posts for the customer's website: Asset Generator posts and Content Studio website articles. */
function blogPost(a: ApprovalItem['asset']) {
  return a.type === 'BLOG_POST' && (a.contentFormat == null || a.contentFormat === 'SITE_ARTICLE')
}

/** Social posts and Content Studio drafts: the only kinds the Publish panel can send to GoHighLevel. */
function postLike(item: ApprovalItem) {
  return item.asset.type === 'SOCIAL_MEDIA' || item.asset.contentFormat != null
}

function PublishPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const format = useFormat(a.contentFormat)
  if (format && !format.publishable) {
    return <CopyPanel item={item} message={`GoHighLevel can't schedule this format, so copy the approved text into ${format.platformLabel}.`} />
  }
  if (!postLike(item)) {
    const kind = a.type.replace(/_/g, ' ').toLowerCase()
    return <CopyPanel item={item} message={`GoHighLevel has no way to publish a ${kind} from CMO², so copy the approved text into GHL.`} />
  }
  return <PostPanel item={item} onDone={onDone} format={format} />
}

/** An email sequence becomes one Email draft per email; each is approved and sent from its own email panel. */
function SplitPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const done = splitInto(a)
  const [error, setError] = useState<string | null>(null)
  const split = useMutation({
    mutationFn: () => splitEmailSequence(a.id),
    onSuccess: onDone,
    onError: (err) => setError(apiErrorMessage(err, 'Could not split the sequence')),
  })
  return (
    <div className="mt-4 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Send through GoHighLevel</h4>
      {done ? (
        <p className="mt-2 text-xs text-gray-400">
          Split into {done.length} email draft{done.length === 1 ? '' : 's'}. Approve each under <b>Waiting</b>, then send it
          from its email panel.
        </p>
      ) : (
        <>
          <p className="mt-2 text-xs text-gray-400">
            GoHighLevel sends one email at a time. Split this sequence into separate Email drafts (one per "Email 1",
            "Email 2"…); each waits for your approval and is then sent from its own email panel. This sequence stays as it is.
            {a.status === 'PENDING_APPROVAL' && ' Unsaved edits above are not included: save them first.'}
          </p>
          <button className="btn-primary mt-3" disabled={split.isPending} onClick={() => { setError(null); split.mutate() }}>
            {split.isPending ? 'Splitting…' : 'Split into emails'}
          </button>
        </>
      )}
      {error && <p className="mt-2 text-xs text-red-300">{error}</p>}
    </div>
  )
}

/** Threads, carousels, scripts, articles and newsletters: approved here, then pasted into the platform. */
function CopyPanel({ item, message }: { item: ApprovalItem; message: string }) {
  const [copied, setCopied] = useState(false)
  return (
    <div className="mt-4 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Use it</h4>
      <p className="mt-2 text-xs text-gray-400">{message}</p>
      <button
        className="btn-primary mt-3"
        onClick={async () => {
          try {
            await navigator.clipboard.writeText(assetBody(item.asset))
            setCopied(true)
          } catch {
            setCopied(false)
          }
        }}
      >
        {copied ? 'Copied' : 'Copy text'}
      </button>
    </div>
  )
}

function PostPanel({ item, onDone, format }: { item: ApprovalItem; onDone: () => void; format?: StudioFormat }) {
  const a = item.asset
  const social = a.type === 'SOCIAL_MEDIA'
  const unconfirmed = item.latestDeployment?.status === 'UNCONFIRMED'
  const accounts = useQuery<SocialAccounts>({
    queryKey: ['social-accounts', a.companyId],
    queryFn: () => listSocialAccounts(a.companyId),
    enabled: social,
  })
  const [chosen, setChosen] = useState<string[] | null>(null)
  // Smart Schedule's suggestion, when it's still ahead; otherwise ten minutes from now.
  const [when, setWhen] = useState(() => {
    const suggested = a.suggestedPublishAt ? new Date(a.suggestedPublishAt) : null
    return localInput(suggested && suggested.getTime() > Date.now() + 5 * 60_000 ? suggested : new Date(Date.now() + 10 * 60_000))
  })
  const [media, setMedia] = useState('')
  const [checked, setChecked] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const usable = (accounts.data?.accounts ?? []).filter((x) => !x.expired)
  // A studio draft written for one platform starts with that platform's accounts ticked.
  const matching = format?.ghlPlatform ? usable.filter((x) => x.platform === format.ghlPlatform) : []
  const selected = chosen ?? (matching.length ? matching : format?.ghlPlatform ? [] : usable).map((x) => x.id)
  const live = social && accounts.data?.live

  const publish = useMutation({
    mutationFn: () => publishAsset(a.id, live ? {
      accountIds: selected,
      scheduleAt: new Date(when).toISOString(),
      mediaUrls: media.split(/[\s,]+/).map((m) => m.trim()).filter(Boolean),
      confirmRetry: unconfirmed && checked,
    } : { confirmRetry: unconfirmed && checked }),
    onSuccess: onDone,
    onError: (err) => setError(apiErrorMessage(err, 'Could not publish')),
  })

  return (
    <div className="mt-4 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Publish</h4>
      {social && accounts.isLoading && <p className="mt-2 text-xs text-gray-400">Loading the customer's social accounts…</p>}
      {social && accounts.isError && (
        <p className="mt-2 text-xs text-red-300">{apiErrorMessage(accounts.error, 'Could not load social accounts')}</p>
      )}
      {accounts.data?.message && <p className="mt-2 text-xs text-gray-400">{accounts.data.message}</p>}
      {!social && (
        <p className="mt-2 text-xs text-gray-400">
          GoHighLevel publishes social posts. For this kind of draft, copy the approved text into GHL.
        </p>
      )}

      {live && format?.ghlPlatform && matching.length === 0 && (
        <p className="mt-2 text-xs text-amber-300">
          No {format.platformLabel} account is connected in this customer's GoHighLevel. Pick another account or connect one in GHL.
        </p>
      )}
      {live && format?.key === 'INSTAGRAM_CAPTION' && (
        <p className="mt-2 text-xs text-gray-400">Instagram posts need an image: add its link below.</p>
      )}
      {live && (
        <div className="mt-3 space-y-3">
          <div className="flex flex-wrap gap-3">
            {(accounts.data?.accounts ?? []).map((acc) => (
              <label key={acc.id} className={`flex items-center gap-2 text-xs ${acc.expired ? 'text-gray-600' : 'text-gray-300'}`}>
                <input
                  type="checkbox"
                  disabled={acc.expired}
                  checked={selected.includes(acc.id)}
                  onChange={(e) => setChosen(e.target.checked ? [...selected, acc.id] : selected.filter((id) => id !== acc.id))}
                />
                {acc.name ?? acc.id} <span className="text-gray-500">({acc.platform ?? 'unknown'}{acc.expired ? ', expired' : ''})</span>
              </label>
            ))}
          </div>
          <div className="grid gap-3 sm:grid-cols-2">
            <div>
              <label className="label">Goes out at (your time)</label>
              <input className="input" type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} />
            </div>
            <div>
              <label className="label">Image or video links (optional, https)</label>
              <input className="input" placeholder="https://…/photo.jpg" value={media} onChange={(e) => setMedia(e.target.value)} />
            </div>
          </div>
        </div>
      )}

      {unconfirmed && (
        <label className="mt-3 flex items-start gap-2 text-xs text-amber-300">
          <input type="checkbox" checked={checked} onChange={(e) => setChecked(e.target.checked)} />
          I checked the customer's Social Planner and this post isn't there, so publishing again won't duplicate it.
        </label>
      )}

      <div className="mt-3 flex items-center gap-3">
        <button
          className="btn-primary"
          disabled={publish.isPending || (unconfirmed && !checked) || (live === true && selected.length === 0) || (social && accounts.isLoading)}
          onClick={() => { setError(null); publish.mutate() }}
        >
          {publish.isPending ? 'Publishing…' : live ? 'Schedule in GoHighLevel' : 'Publish'}
        </button>
        {error && <span className="text-sm text-red-300">{error}</span>}
      </div>
    </div>
  )
}

function LastAttempt({ item }: { item: ApprovalItem }) {
  const d = item.latestDeployment!
  const tone = d.status === 'ACCEPTED' ? 'text-emerald-300' : d.status === 'UNCONFIRMED' ? 'text-amber-300' : 'text-red-300'
  return (
    <div className="mt-3 text-xs">
      <span className={tone}>
        {d.status === 'ACCEPTED' ? (d.scheduledFor ? `Scheduled for ${new Date(d.scheduledFor).toLocaleString()}` : 'Published')
          : d.status === 'UNCONFIRMED' ? 'Not confirmed by GoHighLevel' : 'Last attempt failed'}
      </span>
      {d.externalRef && <span className="ml-2 font-mono text-gray-500">{d.externalRef}</span>}
      {d.errorMessage && <p className="mt-1 text-gray-400">{d.errorMessage}</p>}
    </div>
  )
}

function StatusPill({ status }: { status: AssetStatus }) {
  const style: Record<string, string> = {
    PENDING_APPROVAL: 'bg-amber-500/15 text-amber-300',
    APPROVED: 'bg-sky-500/15 text-sky-300',
    DEPLOYED: 'bg-emerald-500/15 text-emerald-300',
    REJECTED: 'bg-red-500/15 text-red-300',
  }
  const label: Record<string, string> = {
    PENDING_APPROVAL: 'Waiting', APPROVED: 'Approved', DEPLOYED: 'Published', REJECTED: 'Rejected',
  }
  return (
    <span className={`rounded-full px-2 py-0.5 text-[10px] uppercase ${style[status] ?? 'bg-white/10 text-gray-300'}`}>
      {label[status] ?? status}
    </span>
  )
}

/** A Date as the value a datetime-local input expects, in the viewer's own timezone. */
function localInput(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
