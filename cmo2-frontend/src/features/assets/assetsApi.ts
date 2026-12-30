import { api } from '../../lib/api'
import type {
  AiUsage, ApprovalItem, Asset, AssetDeployment, AssetStatus, BlogOptions, BlogPublishInput, EmailAudience, EmailInfo, VoiceAgentOptions, VoicePushInput, ChatAgentOptions, ChatPushInput, SmsOptions, SmsPushResult, SmsManyChatPushResult,
  EmailSend, EmailSends, GenerateResult, GhlTags, PublishOptions, SocialAccounts, WebsiteOptions, WebsiteSettingsInput,
} from '../../lib/types'

export async function generateAsset(companyId: number, type: string, brief: string): Promise<GenerateResult> {
  return (await api.post<GenerateResult>(`/api/companies/${companyId}/assets`, { type, brief })).data
}

/** Makes the Spanish copy of an English draft that has none (e.g. after a failed translation). */
export async function translateAsset(assetId: number): Promise<Asset> {
  return (await api.post<Asset>(`/api/assets/${assetId}/translate`)).data
}

export async function listAssets(companyId: number): Promise<Asset[]> {
  return (await api.get<Asset[]>(`/api/companies/${companyId}/assets`)).data
}

/** Publishes an approved asset; live GHL social posts are scheduled in the customer's Social Planner. */
export async function publishAsset(assetId: number, options: PublishOptions = {}): Promise<AssetDeployment> {
  return (await api.post<AssetDeployment>(`/api/assets/${assetId}/deploy`, { platform: 'GOHIGHLEVEL', ...options })).data
}

export async function listApprovals(params: { companyId?: number; status?: AssetStatus } = {}): Promise<ApprovalItem[]> {
  return (await api.get<ApprovalItem[]>('/api/approvals', { params })).data
}

export async function editAssetContent(assetId: number, body: string): Promise<Asset> {
  return (await api.put<Asset>(`/api/assets/${assetId}/content`, { body })).data
}

export async function approveAsset(assetId: number, note?: string): Promise<Asset> {
  return (await api.post<Asset>(`/api/assets/${assetId}/approve`, { note })).data
}

/** Turns an email sequence into one Email draft per email; each waits for approval. */
export async function splitEmailSequence(assetId: number): Promise<{ emails: Asset[] }> {
  return (await api.post<{ emails: Asset[] }>(`/api/assets/${assetId}/split-emails`)).data
}

/** The ids of the Email drafts a sequence was split into, or null if it hasn't been split. */
export function splitInto(asset: Asset): number[] | null {
  if (!asset.contentJson) return null
  try {
    const parsed = JSON.parse(asset.contentJson) as { splitInto?: number[] }
    return Array.isArray(parsed.splitInto) ? parsed.splitInto : null
  } catch {
    return null
  }
}

export async function rejectAsset(assetId: number, reason: string): Promise<Asset> {
  return (await api.post<Asset>(`/api/assets/${assetId}/reject`, { reason })).data
}

export async function listSocialAccounts(companyId: number): Promise<SocialAccounts> {
  return (await api.get<SocialAccounts>(`/api/companies/${companyId}/social-accounts`)).data
}

// ---- Email and eBook publishing ----

/** Downloads an eBook as a branded PDF and triggers a browser save. */
export async function downloadEbookPdf(assetId: number): Promise<void> {
  const res = await api.get(`/api/assets/${assetId}/ebook.pdf`, { responseType: 'blob' })
  const disposition = String(res.headers['content-disposition'] ?? '')
  const name = /filename="?([^";]+)"?/.exec(disposition)?.[1] ?? `ebook-${assetId}.pdf`
  const url = window.URL.createObjectURL(res.data as Blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.URL.revokeObjectURL(url)
}

export async function attachEbook(assetId: number, ebookAssetId: number): Promise<EmailInfo> {
  return (await api.post<EmailInfo>(`/api/assets/${assetId}/email/attach-ebook`, { ebookAssetId })).data
}

export async function attachEmailFile(assetId: number, file: File): Promise<EmailInfo> {
  const form = new FormData()
  form.append('file', file)
  return (await api.post<EmailInfo>(`/api/assets/${assetId}/email/attach-file`, form)).data
}

export async function removeEmailAttachment(assetId: number): Promise<EmailInfo> {
  return (await api.delete<EmailInfo>(`/api/assets/${assetId}/email/attachment`)).data
}

export async function saveEmailTemplate(assetId: number): Promise<EmailInfo> {
  return (await api.post<EmailInfo>(`/api/assets/${assetId}/email/template`)).data
}

export async function sendTestEmail(assetId: number, email: string): Promise<EmailSend> {
  return (await api.post<EmailSend>(`/api/assets/${assetId}/email/test`, { email })).data
}

export async function emailAudience(assetId: number, tag: string): Promise<EmailAudience> {
  return (await api.post<EmailAudience>(`/api/assets/${assetId}/email/audience`, { tag })).data
}

export async function scheduleEmail(assetId: number, input: { tag: string; scheduleAt: string; consent: boolean }): Promise<AssetDeployment> {
  return (await api.post<AssetDeployment>(`/api/assets/${assetId}/email/schedule`, input)).data
}

export async function emailSends(assetId: number): Promise<EmailSends> {
  return (await api.get<EmailSends>(`/api/assets/${assetId}/email/sends`)).data
}

export async function cancelScheduledEmails(assetId: number): Promise<EmailSends> {
  return (await api.post<EmailSends>(`/api/assets/${assetId}/email/cancel`)).data
}

export async function listGhlTags(companyId: number): Promise<GhlTags> {
  return (await api.get<GhlTags>(`/api/companies/${companyId}/ghl-tags`)).data
}

export async function currentUsage(): Promise<AiUsage> {
  return (await api.get<AiUsage>('/api/usage/current')).data
}

/** Pull the readable "body" out of an asset's content JSON. */
export function assetBody(asset: Asset): string {
  if (!asset.contentJson) return ''
  try {
    const parsed = JSON.parse(asset.contentJson) as { body?: string }
    return parsed.body ?? asset.contentJson
  } catch {
    return asset.contentJson
  }
}

// ---------------------------------------------------------------- landing pages

/** The approved landing page as a complete HTML document (for the preview). */
export async function landingHtml(assetId: number): Promise<string> {
  const res = await api.get(`/api/assets/${assetId}/landing.html`, { responseType: 'text' })
  return String(res.data)
}

/** Saves the landing page as an .html file. */
export async function downloadLandingHtml(assetId: number): Promise<void> {
  const res = await api.get(`/api/assets/${assetId}/landing.html`, { responseType: 'blob' })
  const disposition = String(res.headers['content-disposition'] ?? '')
  const name = /filename="?([^";]+)"?/.exec(disposition)?.[1] ?? `landing-page-${assetId}.html`
  const url = window.URL.createObjectURL(res.data as Blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.URL.revokeObjectURL(url)
}

export async function landingFragment(assetId: number): Promise<string> {
  return (await api.get<{ html: string }>(`/api/assets/${assetId}/landing/fragment`)).data.html
}

export async function uploadLandingToMedia(assetId: number): Promise<EmailInfo> {
  return (await api.post<EmailInfo>(`/api/assets/${assetId}/landing/upload`)).data
}

export async function setLandingLink(assetId: number, url: string): Promise<EmailInfo> {
  return (await api.put<EmailInfo>(`/api/assets/${assetId}/landing/link`, { url })).data
}

// ---------------------------------------------------------------- blog posts

export async function blogOptions(assetId: number): Promise<BlogOptions> {
  return (await api.get<BlogOptions>(`/api/assets/${assetId}/blog/options`)).data
}

export async function uploadBlogCover(assetId: number, file: File): Promise<BlogOptions> {
  const form = new FormData()
  form.append('file', file)
  return (await api.post<BlogOptions>(`/api/assets/${assetId}/blog/cover`, form)).data
}

export async function publishBlogPost(assetId: number, input: BlogPublishInput): Promise<AssetDeployment> {
  return (await api.post<AssetDeployment>(`/api/assets/${assetId}/blog/publish`, input)).data
}

export async function publishBlogPostNow(assetId: number): Promise<AssetDeployment> {
  return (await api.post<AssetDeployment>(`/api/assets/${assetId}/blog/publish-now`)).data
}

// ---------------------------------------------------------------- Voice AI agents

// ---------------------------------------------------------------- websites

export async function websiteOptions(assetId: number): Promise<WebsiteOptions> {
  return (await api.get<WebsiteOptions>(`/api/assets/${assetId}/website/options`)).data
}

/** One page as HTML: a whole file, the block for GHL's custom-code element, or the preview of the whole site. */
export async function websitePage(assetId: number, index: number, mode: 'full' | 'ghl' | 'preview'): Promise<string> {
  const res = await api.get(`/api/assets/${assetId}/website/pages/${index}`, { params: { mode }, responseType: 'text' })
  return String(res.data)
}

/** Saves the whole website as a ZIP. */
export async function downloadWebsiteZip(assetId: number): Promise<void> {
  const res = await api.get(`/api/assets/${assetId}/website.zip`, { responseType: 'blob' })
  const disposition = String(res.headers['content-disposition'] ?? '')
  const name = /filename="?([^";]+)"?/.exec(disposition)?.[1] ?? `website-${assetId}.zip`
  const url = window.URL.createObjectURL(res.data as Blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.URL.revokeObjectURL(url)
}

export async function saveWebsiteSettings(assetId: number, input: WebsiteSettingsInput): Promise<WebsiteOptions> {
  return (await api.put<WebsiteOptions>(`/api/assets/${assetId}/website/settings`, input)).data
}

export async function markWebsitePage(assetId: number, index: number, pasted: boolean, liveUrl: string | null): Promise<WebsiteOptions> {
  return (await api.put<WebsiteOptions>(`/api/assets/${assetId}/website/pages/${index}`, { pasted, liveUrl })).data
}

export async function voiceAgentOptions(assetId: number): Promise<VoiceAgentOptions> {
  return (await api.get<VoiceAgentOptions>(`/api/assets/${assetId}/voice-agent/options`)).data
}

export async function pushVoiceAgent(assetId: number, input: VoicePushInput): Promise<AssetDeployment> {
  return (await api.post<AssetDeployment>(`/api/assets/${assetId}/voice-agent/push`, input)).data
}

// ---------------------------------------------------------------- Chat agents (GHL Conversation AI)

export async function chatAgentOptions(assetId: number): Promise<ChatAgentOptions> {
  return (await api.get<ChatAgentOptions>(`/api/assets/${assetId}/chat-agent/options`)).data
}

export async function pushChatAgent(assetId: number, input: ChatPushInput): Promise<AssetDeployment> {
  return (await api.post<AssetDeployment>(`/api/assets/${assetId}/chat-agent/push`, input)).data
}

export async function smsOptions(assetId: number): Promise<SmsOptions> {
  return (await api.get<SmsOptions>(`/api/assets/${assetId}/sms/options`)).data
}

export async function pushSmsToGhl(assetId: number, confirmOverwrite: boolean): Promise<SmsPushResult> {
  return (await api.post<SmsPushResult>(`/api/assets/${assetId}/sms/push`, { confirmOverwrite })).data
}

export async function pushSmsToManyChat(assetId: number): Promise<SmsManyChatPushResult> {
  return (await api.post<SmsManyChatPushResult>(`/api/assets/${assetId}/sms/manychat`)).data
}
