import { api } from '../../lib/api'
import type { AvatarRunDetail, AvatarRunSummary, AvatarStep } from '../../lib/types'
import type { IconName } from '../studio/icons'

export const STEPS: { key: AvatarStep; label: string; hint: string; icon: IconName }[] = [
  { key: 'AVATAR', label: 'Customer avatar', hint: 'Who they are', icon: 'users' },
  { key: 'MARKET', label: 'Market thinking', hint: 'What they believe', icon: 'chat' },
  { key: 'PAINS', label: 'Pains and desires', hint: 'What drives them', icon: 'bulb' },
  { key: 'DAY', label: 'A day in the life', hint: 'When to reach them', icon: 'star' },
]

export async function listAvatarRuns(companyId: number): Promise<AvatarRunSummary[]> {
  return (await api.get<AvatarRunSummary[]>(`/api/companies/${companyId}/avatar-runs`)).data
}

export async function startAvatarRun(companyId: number, input: { title: string; reviews: string }): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/companies/${companyId}/avatar-runs`, input)).data
}

/** A master avatar from 2 to 5 finished attempts; written in the background like any attempt. */
export async function combineAvatarRuns(companyId: number, input: { title?: string; runIds: number[] }): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/companies/${companyId}/avatar-runs/combine`, input)).data
}

export async function getAvatarRun(id: number): Promise<AvatarRunDetail> {
  return (await api.get<AvatarRunDetail>(`/api/avatar-runs/${id}`)).data
}

export async function editAvatarSection(id: number, step: AvatarStep, text: string): Promise<AvatarRunDetail> {
  return (await api.put<AvatarRunDetail>(`/api/avatar-runs/${id}/sections/${step}`, { text })).data
}

/** A new attempt: sections before {@code from} are kept, the rest are written afresh. */
export async function rerunAvatar(id: number, from: AvatarStep): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/rerun`, null, { params: { from } })).data
}

export async function continueAvatarRun(id: number): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/continue`)).data
}

export async function writeSamplePost(id: number): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/sample-post`, null, { timeout: 5 * 60_000 })).data
}

export async function saveAvatarToProfile(id: number): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/save-to-profile`)).data
}

export async function deleteAvatarRun(id: number): Promise<void> {
  await api.delete(`/api/avatar-runs/${id}`)
}
