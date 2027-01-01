import { api } from '../../lib/api'
import type { AvatarCompetitorInput, AvatarRunDetail, AvatarRunSummary, AvatarStep } from '../../lib/types'
import type { IconName } from '../studio/icons'

/** The 13 market research steps of the Avatars OS, in order, then the final avatar saved to the profile. */
export const STEPS: { key: AvatarStep; label: string; hint: string; icon: IconName }[] = [
  { key: 'AVATAR', label: 'Customer avatar', hint: 'Who they are', icon: 'users' },
  { key: 'MARKET', label: 'Market thinking', hint: 'What they believe', icon: 'chat' },
  { key: 'PAINS', label: 'Pains & desires', hint: 'What drives them', icon: 'bulb' },
  { key: 'DAY', label: 'A day in the life', hint: 'When to reach them', icon: 'star' },
  { key: 'METHOD', label: 'Preferred method', hint: 'How they solve it', icon: 'search' },
  { key: 'METHOD2', label: 'Preferred method 2', hint: 'How they buy and learn', icon: 'search' },
  { key: 'SURVIVAL', label: 'Survival & enjoyment', hint: 'Need vs. better life', icon: 'bulb' },
  { key: 'TOPICS', label: 'Topics & keywords', hint: 'What they search', icon: 'search' },
  { key: 'PROBLEMS', label: 'Problem statements', hint: 'The problem, in their words', icon: 'pen' },
  { key: 'QUESTIONS', label: 'Questions in their mind', hint: 'What they ask', icon: 'chat' },
  { key: 'SLANG', label: 'Colloquialisms', hint: 'How they talk', icon: 'chat' },
  { key: 'NEEDS', label: 'Need & desire statements', hint: '"I need…", "I want…"', icon: 'pen' },
  { key: 'PHRASES', label: 'Relevant phrases', hint: 'Words for copy', icon: 'pen' },
  { key: 'FINAL', label: 'Final customer avatar', hint: 'Built from all 13 steps', icon: 'sparkles' },
]

export async function listAvatarRuns(companyId: number): Promise<AvatarRunSummary[]> {
  return (await api.get<AvatarRunSummary[]>(`/api/companies/${companyId}/avatar-runs`)).data
}

export async function startAvatarRun(companyId: number, input: { title: string; competitors: AvatarCompetitorInput[] }): Promise<AvatarRunDetail> {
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

/** Keeps it among the saved avatars; it becomes primary (goes in the profile) when asked or when there is none. */
export async function saveAvatar(id: number, primary = false): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/save`, null, { params: { primary } })).data
}

export async function unsaveAvatar(id: number): Promise<AvatarRunDetail> {
  return (await api.delete<AvatarRunDetail>(`/api/avatar-runs/${id}/save`)).data
}

/** Puts it in the profile; also how a primary avatar's profile is updated after an edit. */
export async function makeAvatarPrimary(id: number): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/primary`)).data
}

/** Writes the final avatar again from the steps as they are now, in the background. */
export async function rewriteFinalAvatar(id: number): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/rewrite-final`)).data
}

export async function sendAvatarToNotion(id: number): Promise<AvatarRunDetail> {
  return (await api.post<AvatarRunDetail>(`/api/avatar-runs/${id}/to-notion`, null, { timeout: 2 * 60_000 })).data
}

export async function deleteAvatarRun(id: number): Promise<void> {
  await api.delete(`/api/avatar-runs/${id}`)
}
