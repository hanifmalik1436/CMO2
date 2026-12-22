import type { Asset, AssetStatus } from '../../lib/types'

/** One generated draft: the English original with its Spanish copy, when there is one. */
export interface DraftGroup {
  /** The original: English for generated drafts, or a lone Spanish draft (e.g. split from a Spanish sequence). */
  main: Asset
  spanish: Asset | null
}

export type LibraryFilter = 'WAITING' | 'APPROVED' | 'DEPLOYED' | 'REJECTED' | 'ALL'

export const LIBRARY_FILTERS: { key: LibraryFilter; label: string }[] = [
  { key: 'WAITING', label: 'Waiting' },
  { key: 'APPROVED', label: 'Approved' },
  { key: 'DEPLOYED', label: 'Published' },
  { key: 'REJECTED', label: 'Rejected' },
  { key: 'ALL', label: 'All' },
]

/** GENERATED and TRANSLATED are drafts made before approvals existed: they wait like the rest. */
export function filterOf(status: AssetStatus): LibraryFilter | null {
  switch (status) {
    case 'PENDING_APPROVAL':
    case 'GENERATED':
    case 'TRANSLATED':
      return 'WAITING'
    case 'APPROVED':
    case 'DEPLOYED':
    case 'REJECTED':
      return status
    default:
      return null
  }
}

export const STATUS_LABEL: Record<AssetStatus, string> = {
  PENDING_APPROVAL: 'Waiting',
  GENERATED: 'Waiting',
  TRANSLATED: 'Waiting',
  APPROVED: 'Approved',
  DEPLOYED: 'Published',
  REJECTED: 'Rejected',
  ARCHIVED: 'Archived',
}

/** Pairs each Spanish translation with its English original; newest first. */
export function groupDrafts(assets: Asset[]): DraftGroup[] {
  const byId = new Map(assets.map((a) => [a.id, a]))
  const spanishOf = new Map<number, Asset>()
  for (const a of assets) {
    if (a.language === 'ES' && a.parentAssetId != null && byId.has(a.parentAssetId)) {
      const seen = spanishOf.get(a.parentAssetId)
      if (!seen || seen.id < a.id) spanishOf.set(a.parentAssetId, a)
    }
  }
  return assets
    .filter((a) => !(a.language === 'ES' && a.parentAssetId != null && byId.has(a.parentAssetId)))
    .map((main) => ({ main, spanish: spanishOf.get(main.id) ?? null }))
    .sort((x, y) => y.main.createdAt.localeCompare(x.main.createdAt) || y.main.id - x.main.id)
}

/** An email split out of a sequence: its Spanish version comes from splitting the Spanish sequence, not from translating. */
export function splitFromSequence(asset: Asset): boolean {
  if (!asset.contentJson) return false
  try {
    return (JSON.parse(asset.contentJson) as { splitFrom?: unknown }).splitFrom != null
  } catch {
    return false
  }
}

/** True when the draft's Spanish copy is written as soon as the English draft is approved. */
export function spanishOnApproval(asset: Asset): boolean {
  if (!asset.contentJson) return false
  try {
    return (JSON.parse(asset.contentJson) as { spanishOnApproval?: unknown }).spanishOnApproval === true
  } catch {
    return false
  }
}

/** An English draft still in play with no Spanish copy: one can be made now. */
export function needsSpanish(g: DraftGroup): boolean {
  return g.main.language === 'EN' && g.main.parentAssetId == null && g.spanish == null
    && g.main.status !== 'REJECTED' && g.main.status !== 'ARCHIVED' && !splitFromSequence(g.main)
}

/** Waiting, and its Spanish copy will be written on approval: nothing is missing yet. */
export function spanishComesOnApproval(g: DraftGroup): boolean {
  return needsSpanish(g) && filterOf(g.main.status) === 'WAITING' && spanishOnApproval(g.main)
}

export function shortDate(iso: string): string {
  return new Date(iso).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' })
}
