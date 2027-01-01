import { api } from '../../../lib/api'
import type { Asset, AvatarOsOverview, AvatarOsStartInput, AvatarOsStepKey, AvatarOsWorkDetail } from '../../../lib/types'

/** AI steps can take a minute or two; chat replies and hand-offs wait for the AI. */
const SLOW = { timeout: 5 * 60_000 }

export async function getAvatarOs(companyId: number): Promise<AvatarOsOverview> {
  return (await api.get<AvatarOsOverview>(`/api/companies/${companyId}/avatar-os`)).data
}

export async function saveCoreOffer(companyId: number, text: string): Promise<AvatarOsOverview> {
  return (await api.put<AvatarOsOverview>(`/api/companies/${companyId}/avatar-os/offer`, { text })).data
}

/** Skips the core offer for now, or takes the skip back; saving an offer clears it. */
export async function skipCoreOffer(companyId: number, skipped: boolean): Promise<AvatarOsOverview> {
  return (await api.put<AvatarOsOverview>(`/api/companies/${companyId}/avatar-os/offer/skip`, { skipped })).data
}

export async function startOsStep(companyId: number, step: AvatarOsStepKey, input: AvatarOsStartInput): Promise<AvatarOsWorkDetail> {
  return (await api.post<AvatarOsWorkDetail>(`/api/companies/${companyId}/avatar-os/${step}`, input, SLOW)).data
}

/** Reads a text, PDF or Word file, or transcribes a recording, so its text can be checked and used. */
/** A core offer drafted from the customer's website, for the owner to check; nothing is saved. */
export interface OfferDraft { text: string; source: string; note: string | null }

/** Drafts the core offer from the customer's website (its home page and the pages it links to), or from pasted text. */
export async function draftCoreOffer(companyId: number, pageText?: string): Promise<OfferDraft> {
  return (await api.post<OfferDraft>(`/api/companies/${companyId}/avatar-os/offer/draft`,
    { pageText: pageText ?? null }, { timeout: 3 * 60_000 })).data
}

export async function readOsFile(companyId: number, file: File): Promise<{ title: string; text: string; note: string | null }> {
  const form = new FormData()
  form.append('file', file)
  return (await api.post(`/api/companies/${companyId}/avatar-os/read-file`, form, SLOW)).data
}

export async function getOsWork(id: number): Promise<AvatarOsWorkDetail> {
  return (await api.get<AvatarOsWorkDetail>(`/api/avatar-os/works/${id}`)).data
}

export async function editOsSection(id: number, section: string, body: string): Promise<AvatarOsWorkDetail> {
  return (await api.patch<AvatarOsWorkDetail>(`/api/avatar-os/works/${id}/sections`, { section, body })).data
}

export async function retryOsWork(id: number): Promise<AvatarOsWorkDetail> {
  return (await api.post<AvatarOsWorkDetail>(`/api/avatar-os/works/${id}/retry`)).data
}

export async function useOsWork(id: number): Promise<AvatarOsWorkDetail> {
  return (await api.post<AvatarOsWorkDetail>(`/api/avatar-os/works/${id}/use`)).data
}

export async function deleteOsWork(id: number): Promise<void> {
  await api.delete(`/api/avatar-os/works/${id}`)
}

export async function sendOsMessage(id: number, content: string): Promise<AvatarOsWorkDetail> {
  return (await api.post<AvatarOsWorkDetail>(`/api/avatar-os/works/${id}/messages`, { content }, SLOW)).data
}

export async function writeUpStories(id: number): Promise<AvatarOsWorkDetail> {
  return (await api.post<AvatarOsWorkDetail>(`/api/avatar-os/works/${id}/write-up`)).data
}

export type Handoff = 'to-ebook' | 'to-landing-page' | 'to-emails'

export async function handOff(id: number, kind: Handoff, notes?: string): Promise<Asset> {
  return (await api.post<Asset>(`/api/avatar-os/works/${id}/${kind}`, kind === 'to-ebook' ? null : { notes: notes || null }, SLOW)).data
}
