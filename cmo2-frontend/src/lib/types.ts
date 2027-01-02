// Shared API types — mirror the backend DTOs (com.cmo2.*.dto).

export type Role = 'OWNER' | 'ADMIN' | 'STRATEGIST' | 'ANALYST' | 'VIEWER'

export interface UserSummary {
  id: number
  tenantId: number
  email: string
  fullName: string
  emailVerified: boolean
  roles: Role[]
}

export interface AuthResponse {
  accessToken: string
  refreshToken: string
  expiresInSeconds: number
  user: UserSummary
}

export interface TenantInfo {
  id: number
  name: string
  status: string
  planCode: string
  trialEndsAt: string | null
}

export type CompanyStatus = 'ACTIVE' | 'ARCHIVED'

/** AGENCY: a sub-account of the owner's agency. INDIVIDUAL: the customer's own GHL account. */
export type CustomerType = 'AGENCY' | 'INDIVIDUAL'

export interface Company {
  id: number
  name: string
  industry: string | null
  brandVoice: string | null
  website: string | null
  timezone: string | null
  ghlLocationId: string | null
  customerType: CustomerType
  status: CompanyStatus
  onboardingStep: number
  createdAt: string
}

export interface CompanyInput {
  name: string
  industry?: string
  brandVoice?: string
  website?: string
}

// ---- AI Asset Generator (Phase 4) ----

export type AssetTypeKey =
  | 'EMAIL'
  | 'EMAIL_SEQUENCE'
  | 'EBOOK'
  | 'BLOG_POST'
  | 'SOCIAL_MEDIA'
  | 'LANDING_PAGE'
  | 'SMS_CAMPAIGN'
  | 'CHATBOT_SCRIPT'
  | 'VOICE_AGENT'
  | 'WEBSITE'

export interface Asset {
  id: number
  companyId: number
  type: string
  language: 'EN' | 'ES'
  status: AssetStatus
  title: string | null
  contentJson: string | null
  version: number
  parentAssetId: number | null
  tokensUsed: number
  createdAt: string
  reviewedBy: number | null
  reviewedAt: string | null
  reviewNote: string | null
  /** Content Studio drafts only: the platform and format it was written for. */
  platform: string | null
  contentFormat: string | null
  batchId: number | null
  /** Smart Schedule's suggested publishing time; nothing is scheduled until the draft is approved and published. */
  suggestedPublishAt: string | null
}

/** GENERATED and TRANSLATED only appear on drafts made before approvals existed. */
export type AssetStatus =
  | 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'DEPLOYED' | 'ARCHIVED' | 'GENERATED' | 'TRANSLATED'

export interface ApprovalItem {
  asset: Asset
  companyName: string | null
  latestDeployment: AssetDeployment | null
  /** Emails only: what the email panel needs. */
  email: EmailInfo | null
}

/** An email draft's parts; {@code problem} says why it can't be sent yet (e.g. no subject line). */
export interface EmailInfo {
  subject: string | null
  preview: string | null
  buttonText: string | null
  attachmentUrl: string | null
  attachmentName: string | null
  ghlTemplateId: string | null
  problem: string | null
  /** Landing pages: the page's link (GHL media file or a funnel page) and where it came from. */
  pageUrl?: string | null
  pageSource?: 'GHL_MEDIA' | 'FUNNEL' | null
  /** The customer's logo, shown at the top of every email. */
  logoUrl?: string | null
}

export type EmailSendStatus = 'PENDING' | 'SENDING' | 'SCHEDULED' | 'SENT' | 'FAILED' | 'UNCONFIRMED' | 'CANCELLED'

export interface EmailSend {
  id: number
  email: string | null
  test: boolean
  status: EmailSendStatus
  error: string | null
  scheduledFor: string | null
  createdAt: string
}

export interface EmailSends {
  deployment: AssetDeployment | null
  latest: EmailSend[]
}

export interface EmailAudience {
  tag: string
  recipients: number
  doNotEmail: number
  noEmail: number
  scanned: number
  truncated: boolean
  maxRecipients: number
  live: boolean
}

export interface GhlTags {
  live: boolean
  tags: string[]
}

export interface SocialAccount {
  id: string
  name: string | null
  platform: string | null
  expired: boolean
}

export interface SocialAccounts {
  live: boolean
  accounts: SocialAccount[]
  message: string | null
}

export interface PublishOptions {
  accountIds?: string[]
  scheduleAt?: string
  mediaUrls?: string[]
  confirmRetry?: boolean
}

export interface GenerateResult {
  english: Asset
  /** Null when the Spanish translation failed; translationError says why. */
  spanish: Asset | null
  translationError?: string | null
}

export interface AssetDeployment {
  id: number
  platform: string
  status: 'PENDING' | 'ACCEPTED' | 'FAILED' | 'UNCONFIRMED'
  externalRef: string | null
  errorMessage: string | null
  deployedAt: string | null
  scheduledFor: string | null
  targetAccounts: string[]
  /** Emails sent to a tag: the tag and how the send went. */
  audienceTag: string | null
  recipients: number | null
  scheduledCount: number | null
  failedCount: number | null
  unconfirmedCount: number | null
  /** Blog posts: the blog, author, categories, slug, status (DRAFT, SCHEDULED, PUBLISHED), time and link. */
  settings?: (BlogPostSettings & VoiceAgentSettings) | null
}

/** A Voice AI agent push: the choices made and the GHL ids of the agent and the call actions CMO² created. */
export interface VoiceAgentSettings {
  agentId?: string
  agentName?: string
  language?: string
  patienceLevel?: 'low' | 'medium' | 'high'
  maxCallMinutes?: number
  notifyAdmins?: boolean
  inboundNumber?: string
  transferNumber?: string
  followUpSms?: boolean
  booking?: VoiceBooking
  workflowIds?: string[]
  /** The GHL voice chosen; missing means GHL's default voice. */
  voiceId?: string
  actions?: Partial<Record<'BOOKING' | 'TRANSFER' | 'SMS', string>>
}

export interface VoiceBooking {
  calendarId: string
  daysOffered: number
  slotsPerDay: number
  hoursBetweenSlots: number
}

export interface VoiceOption {
  id: string
  name: string
}

/** A GHL Voice AI voice, with a short sample to listen to. */
export interface VoiceChoice {
  id: string
  name: string
  gender: string | null
  accent: string | null
  previewUrl: string | null
  recommended: boolean
}

/** What the voice agent panel needs: the customer's GHL Voice AI lists and the agent as GHL will get it. */
export interface VoiceAgentOptions {
  live: boolean
  agents: VoiceOption[]
  numbers: VoiceOption[]
  calendars: VoiceOption[]
  workflows: VoiceOption[]
  /** Lists GHL refused (usually a missing scope). */
  listProblems: string[]
  agentName: string | null
  welcome: string | null
  /** The full instructions: the customer's facts, the approved script, the fixed rules. */
  prompt: string | null
  sms: string | null
  language: string
  defaultTransferNumber: string | null
  timezone: string | null
  problem: string | null
  smsProblem: string | null
  latest: AssetDeployment | null
  /** Voices for the agent's language, recommended first. */
  voices: VoiceChoice[]
}

export interface VoicePushInput {
  agentId: string | null
  agentName: string
  patienceLevel: 'low' | 'medium' | 'high'
  maxCallMinutes: number
  notifyAdmins: boolean
  inboundNumber: string | null
  confirmLive: boolean
  booking: VoiceBooking | null
  transferNumber: string | null
  followUpSms: boolean
  workflowIds: string[]
  confirmRetry: boolean
  voiceId: string | null
}

/** GHL Conversation AI modes: off, suggestive (drafts replies for the team) or auto-pilot (replies itself). */
export type ChatMode = 'off' | 'suggestive' | 'auto-pilot'

export interface ChatFaq {
  question: string
  answer: string
}

/** What the chat agent panel needs: the customer's chat agents, calendars, workflows and users, and the agent as GHL will get it. */
export interface ChatAgentOptions {
  live: boolean
  agents: VoiceOption[]
  calendars: VoiceOption[]
  workflows: VoiceOption[]
  users: VoiceOption[]
  /** Lists GHL refused (usually a missing scope). */
  listProblems: string[]
  botName: string | null
  greeting: string | null
  faqs: ChatFaq[]
  /** The full prompt: the customer's facts, the approved script, the fixed rules (FAQ in the knowledge base). */
  prompt: string | null
  handoffWhen: string | null
  stopWhen: string | null
  language: string
  /** Every channel GHL accepts, e.g. WebChat, Live_Chat, FB, IG, SMS, WhatsApp, Email. */
  channels: string[]
  problem: string | null
  latest: AssetDeployment | null
}

/** A chat agent push's choices, as stored on the deployment. */
export interface ChatAgentSettings {
  agentId?: string
  agentName?: string
  mode?: ChatMode
  channels?: string[]
  waitSeconds?: number
  autoPilotMaxMessages?: number
  pushFaqs?: boolean
  knowledgeBaseId?: string
  faqCount?: number
  booking?: { calendarId: string; onlySendLink: boolean }
  handover?: boolean
  handoverUserId?: string
  handoverTags?: string[]
  stopBot?: boolean
  workflowIds?: string[]
  actions?: Partial<Record<'BOOKING' | 'HANDOVER' | 'STOP' | 'WORKFLOW', string>>
}

export interface ChatPushInput {
  agentId: string | null
  agentName: string
  mode: ChatMode
  channels: string[]
  waitSeconds: number
  autoPilotMaxMessages: number
  confirmLive: boolean
  pushFaqs: boolean
  booking: { calendarId: string; onlySendLink: boolean } | null
  handover: boolean
  handoverUserId: string | null
  handoverTags: string[]
  stopBot: boolean
  workflowIds: string[]
  confirmRetry: boolean
}

/** One approved text of an SMS campaign: as written, as GHL gets it, and how it's billed. */
export interface SmsText {
  index: number
  day: number | null
  text: string
  ghlText: string
  /** Characters, counting {{first_name}} as a 9-letter name. */
  length: number
  segments: number
  /** GSM-7 (160 per part) rather than Unicode (70 per part). */
  plain: boolean
}

/** The campaign CMO² last pushed into these GHL slots. */
export interface SmsSlotHolder {
  assetId: number
  campaign: string
  pushedAt: string
  dripDays: number
  texts: number
  thisDraft: boolean
  /** Contacts who joined since then may still be mid-drip. */
  active: boolean
}

export interface SmsManyChat {
  connected: boolean
  pageName: string | null
  keyLast4: string | null
  lastPushAssetId: number | null
  lastPushAt: string | null
  fields: string[]
  recipe: string[]
}

export interface SmsOptions {
  live: boolean
  campaign: string
  language: 'en' | 'es'
  dripDays: number
  texts: SmsText[]
  problem: string | null
  warnings: string[]
  smsNumbers: string[]
  problems: string[]
  slotPrefix: string
  startTag: string
  holder: SmsSlotHolder | null
  recipe: string[]
  manyChat: SmsManyChat
  lastPush: AssetDeployment | null
  /** The customer's lead capture link with this campaign's tracking values; null when none is set. */
  captureLink: string | null
  captureMode: CaptureMode
  /** Whether a text asks people to tap the link. */
  usesLink: boolean
}

export type CaptureMode = 'NONE' | 'GHL_FORM' | 'MANYCHAT'

/** A customer's lead capture link: a hosted GHL form, a ManyChat link, or none. */
export interface LeadCapture {
  mode: CaptureMode
  formId: string | null
  formName: string | null
  formUrl: string | null
  manyChatUrl: string | null
  exampleLink: string | null
  live: boolean
  forms: { id: string; name: string }[]
  formsProblem: string | null
  manyChatConnected: boolean
  ghlRecipe: string[]
  manyChatRecipe: string[]
}

export interface LeadCaptureInput {
  mode: CaptureMode
  formId: string | null
  formUrl: string | null
  manyChatUrl: string | null
}

export interface SmsPushResult {
  deployment: AssetDeployment
  notes: string[]
}

export interface SmsManyChatPushResult {
  pageName: string | null
  fields: string[]
  recipe: string[]
  notes: string[]
}

/** A customer's ManyChat account; the key is only ever shown as its last 4 characters. */
export interface ManyChatStatus {
  connected: boolean
  pageName: string | null
  keyLast4: string | null
  lastPushAssetId: number | null
  lastPushAt: string | null
}

/** One page of a website: its GHL path, its file in the ZIP, and whether it's been pasted into GHL. */
export interface WebsitePageInfo {
  index: number
  title: string
  path: string
  fileName: string
  pasted: boolean
  liveUrl: string | null
}

export interface WebsiteForm {
  id: string
  name: string
}

/** What the website panel needs: the pages, the look, the sub-account's GHL forms and the checklist. */
export interface WebsiteOptions {
  live: boolean
  pages: WebsitePageInfo[]
  pastedCount: number
  accent: string
  formId: string | null
  formName: string | null
  formUrl: string | null
  /** Where the Contact page's form loads from, or null when there's no form. */
  formSrc: string | null
  forms: WebsiteForm[]
  formsProblem: string | null
  problem: string | null
  privacyTemplate: boolean
  published: boolean
}

export interface WebsiteSettingsInput {
  accent: string
  formId: string | null
  formUrl: string | null
}

export interface BlogPostSettings {
  blogId?: string
  authorId?: string
  categoryIds?: string[]
  slug?: string
  status?: 'DRAFT' | 'SCHEDULED' | 'PUBLISHED'
  publishedAt?: string
  imageUrl?: string
  url?: string
}

export interface BlogOption {
  id: string
  name: string
}

/** What the blog panel needs: the customer's GHL blogs, authors, categories, and the post's parts. */
export interface BlogOptions {
  live: boolean
  blogs: BlogOption[]
  authors: BlogOption[]
  categories: BlogOption[]
  title: string | null
  description: string | null
  slug: string
  imageUrl: string | null
  imageSource: 'cover' | 'logo' | null
  problem: string | null
  latest: AssetDeployment | null
}

export interface BlogPublishInput {
  blogId: string
  authorId: string
  categoryIds: string[]
  slug: string
  mode: 'NOW' | 'SCHEDULE' | 'DRAFT'
  at?: string
  confirmRetry?: boolean
}

export interface AiUsage {
  period: string
  tokensUsed: number
  tokenCeiling: number
}

// ---- AI Strategists (Phase 5) ----

export interface StrategistAgent {
  code: string
  name: string
  phase: number
  deliverables: string[]
}

export interface StrategistSession {
  id: number
  companyId: number
  agentCode: string
  agentName: string
  status: 'ACTIVE' | 'COMPLETED' | 'APPROVED' | 'ARCHIVED'
  /** {"summary", "deliverables": [{"title", "body"}]}, or free text from sessions before the structured format. */
  deliverablesJson: string | null
  createdAt: string
  updatedAt: string | null
  messageCount: number
  deliverableCount: number
}

/** A session's deliverables as stored by the backend (StrategistDeliverables). */
export interface StrategistDeliverables {
  summary: string
  deliverables: { title: string; body: string }[]
}

export interface StrategistMessage {
  id: number
  role: 'USER' | 'ASSISTANT' | 'SYSTEM'
  content: string
  tokensUsed: number
  createdAt: string
}

export interface SessionDetail {
  session: StrategistSession
  messages: StrategistMessage[]
}

export interface ReviewGate {
  gateCode: string
  phase: number
  status: 'PENDING' | 'APPROVED'
  approvedBy: number | null
  approvedAt: string | null
  notes: string | null
  /** This phase's sessions with deliverables not approved yet: approving again releases them. */
  waiting: number
}

// ---- Strange Loop (Phase 2) ----

export type IterationStatus = 'RUNNING' | 'COMPLETED' | 'FAILED'

export interface LoopIteration {
  id: number
  companyId: number
  iterationNo: number
  status: IterationStatus
  triggerType: string
  startedAt: string | null
  completedAt: string | null
}

export interface LoopStageRun {
  stageNo: number
  stageName: string
  /** WAITING_AI: paused until the Batch API answers (scheduled cycles). */
  status: 'PENDING' | 'RUNNING' | 'WAITING_AI' | 'COMPLETED' | 'FAILED'
  progressPct: number
  dataJson: string | null
  startedAt: string | null
  completedAt: string | null
}

export interface LoopIterationDetail {
  iteration: LoopIteration
  insightsJson: string | null
  gapsJson: string | null
  stages: LoopStageRun[]
}

// ---- Integrations (Phase 3) ----

export type ConnectionHealthLevel = 'GREEN' | 'YELLOW' | 'RED'

export interface PlatformConnection {
  id: number
  companyId: number
  platform: string
  platformName: string
  maskedKey: string
  locationId: string | null
  status: string
  health: ConnectionHealthLevel
  lastSyncAt: string | null
  lastError: string | null
}

export interface ConnectInput {
  platform: string
  apiKey: string
  locationId?: string
}

export interface SyncJob {
  id: number
  type: string
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  kpisIngested: number
  startedAt: string | null
  finishedAt: string | null
  errorMessage: string | null
}

export interface SyncTriggerResult {
  connectionId: number
  health: ConnectionHealthLevel
  kpisIngested: number
  message: string
}

export interface LatestKpi {
  metric: string
  value: number
  capturedAt: string
}

// ---- Analytics, Alerts & Reports (Phase 6) ----

export interface TimeseriesPoint {
  capturedAt: string
  value: number
}

export interface MetricAggregate {
  metric: string
  value: number
  companiesWithData: number
}

export type AlertSeverity = 'INFO' | 'WARNING' | 'CRITICAL'
export type AlertOperator = 'GT' | 'LT' | 'GTE' | 'LTE'
export type AlertStatus = 'FIRED' | 'ACKED' | 'RESOLVED'
export type AlertChannelType = 'EMAIL' | 'SMS' | 'SLACK' | 'IN_APP'

export interface ChannelSpec {
  type: AlertChannelType
  target?: string | null
}

export interface AlertRule {
  id: number
  companyId: number
  metric: string
  operator: AlertOperator
  threshold: number
  severity: AlertSeverity
  channelsJson: string | null
  active: boolean
  createdAt: string
}

export interface CreateRuleInput {
  metric: string
  operator: AlertOperator
  threshold: number
  severity: AlertSeverity
  channels: ChannelSpec[]
}

export interface Alert {
  id: number
  companyId: number
  ruleId: number | null
  metric: string
  value: number
  severity: AlertSeverity
  status: AlertStatus
  message: string | null
  dispatchedJson: string | null
  firedAt: string | null
  ackedAt: string | null
}

export type ReportType = 'WEEKLY' | 'ON_DEMAND'
export type ReportStatus = 'GENERATED' | 'FAILED'

export interface ReportSummary {
  id: number
  companyId: number | null
  type: ReportType
  title: string
  period: string | null
  format: string
  status: ReportStatus
  createdAt: string
}

// ---- Expansion & advanced AI (Phase 8) ----

export interface PlatformInfo {
  code: string
  name: string
  supported: boolean
  deploysAssets: boolean
}

export interface ForecastPoint {
  step: number
  value: number
}

export interface Forecast {
  metric: string
  history: number[]
  projection: ForecastPoint[]
  trend: 'up' | 'down' | 'flat' | 'insufficient_data'
  changePerPeriod: number
  pctPerPeriod: number
  confidence: number
  narrative: string
}

export interface WhatIfScenario {
  spendChangePct?: number | null
  cplChangePct?: number | null
  conversionChangePct?: number | null
}

export interface MetricDelta {
  metric: string
  label: string
  baseline: number
  projected: number
  changePct: number
}

export interface WhatIfResult {
  metrics: MetricDelta[]
  baselineSpend: number
  projectedSpend: number
  baselineRevenue: number
  projectedRevenue: number
  summary: string
}

// ---- Billing & Team (Phase 7) ----

export interface UsageMeter {
  key: string
  label: string
  used: number
  limit: number // -1 = unlimited
}

export interface PlanOption {
  code: string
  name: string
  priceCents: number
  maxCompanies: number
  maxConnections: number
  monthlyAiTokens: number
  maxSeats: number
  current: boolean
}

export interface BillingSummary {
  plan: string
  planName: string
  status: string
  demo: boolean
  trialEndsAt: string | null
  currentPeriodEnd: string | null
  hasPaymentMethod: boolean
  usage: UsageMeter[]
  plans: PlanOption[]
}

export interface CheckoutResponse {
  url: string
  demo: boolean
  plan: string
}

export interface TeamMember {
  id: number
  email: string
  fullName: string
  status: 'PENDING_VERIFICATION' | 'ACTIVE' | 'LOCKED' | 'DISABLED'
  emailVerified: boolean
  roles: Role[]
  lastLoginAt: string | null
  createdAt: string
}

export interface InviteInput {
  email: string
  fullName: string
  role: Role
}

/** Structured payload on a 402 plan-limit response (ApiError.details). */
export interface PlanLimitDetails {
  code: 'PLAN_LIMIT'
  limitType: string
  current: number
  max: number
  plan: string
  suggestedPlan: string | null
}

/** Real-time message pushed over STOMP (`/topic/tenant.{id}.loop`). */
export interface LoopUpdate {
  type:
    | 'ITERATION_STARTED'
    | 'STAGE_STARTED'
    | 'STAGE_WAITING'
    | 'STAGE_COMPLETED'
    | 'ITERATION_COMPLETED'
    | 'ITERATION_FAILED'
  iterationId: number
  companyId: number
  iterationNo: number
  stageNo: number | null
  stageName: string | null
  stageStatus: string | null
  iterationStatus: IterationStatus
  progressPct: number
  message: string
  at: string
}

// ---- GoHighLevel agency + customers ----

export interface GhlModeInfo {
  mode: 'agency' | 'single-subaccount'
  agencyEnabled: boolean
}

export interface GhlAgencyStatus {
  appConfigured: boolean
  installUrl: string | null
  connected: boolean
  ghlCompanyId: string | null
  status: 'CONNECTED' | 'ERROR' | null
  tokenExpiresAt: string | null
  scope: string | null
  lastError: string | null
}

export interface GhlSubAccount {
  locationId: string
  name: string | null
  email: string | null
  phone: string | null
  website: string | null
  timezone: string | null
  city: string | null
  country: string | null
  enabled: boolean
  companyId: number | null
  customerType: CustomerType | null
  connectionId: number | null
  health: ConnectionHealthLevel | null
  lastSyncAt: string | null
  lastError: string | null
}

/** A customer CMO² manages, from its own records (no GHL call). */
export interface GhlCustomer {
  companyId: number
  name: string
  customerType: CustomerType
  locationId: string | null
  website: string | null
  connectionId: number | null
  maskedKey: string | null
  connectionStatus: string | null
  health: ConnectionHealthLevel | null
  lastSyncAt: string | null
  lastError: string | null
}

export interface IndividualCustomerInput {
  name: string
  website?: string
  locationId: string
  apiKey: string
}

// ---- Workspace tools (Notion / Confluence / Linear / Slack) ----

export type DocProviderKey = 'NOTION' | 'CONFLUENCE' | 'LINEAR' | 'SLACK'

export interface DocConnection {
  provider: DocProviderKey
  name: string
  configured: boolean
  maskedSecret: string | null
  settings: Record<string, string>
  status: 'CONNECTED' | 'ERROR' | null
  lastError: string | null
  lastCheckedAt: string | null
}

export interface SaveDocConnectionInput {
  secret?: string
  notionRootId?: string
  confluenceSiteUrl?: string
  confluenceEmail?: string
  confluenceSpaceKey?: string
  confluenceParentPageId?: string
  linearTeamId?: string
}

export interface DocTargets {
  companyId: number
  notionPageId: string | null
  notionUrl: string | null
  confluencePageId: string | null
  confluenceUrl: string | null
  linearProjectId: string | null
  linearUrl: string | null
  lastError: string | null
  notionShare: DocShareState | null
  confluenceShare: DocShareState | null
  linearShare: DocShareState | null
  slackShare: DocShareState | null
}

export interface DocShareState {
  status: 'SHARED' | 'WARNING' | 'FAILED' | 'SKIPPED' | null
  message: string | null
  sharedEmail: string | null
  attemptedAt: string | null
}

/** A customer's profile: the owner's notes plus the details GHL reports about the business. */
export interface CustomerProfile {
  companyId: number
  name: string
  industry: string | null
  brandVoice: string | null
  website: string | null
  timezone: string | null
  ghlLocationId: string | null
  offer: string | null
  audience: string | null
  bannedTopics: string | null
  notes: string | null
  ghlBusinessName: string | null
  city: string | null
  country: string | null
  phone: string | null
  email: string | null
  socialChannels: string[]
  factsSyncedAt: string | null
  avatar: string | null
  avatarUpdatedAt: string | null
  /** The customer's logo in their GHL media; used in landing pages, emails and blog posts. */
  logoUrl: string | null
  logoName: string | null
  /** Approved drafts get a Spanish copy, written when the English draft is approved. */
  spanishCopies: boolean
}

export type AvatarStep = 'AVATAR' | 'MARKET' | 'PAINS' | 'DAY' | 'METHOD' | 'METHOD2' | 'SURVIVAL' | 'TOPICS'
  | 'PROBLEMS' | 'QUESTIONS' | 'SLANG' | 'NEEDS' | 'PHRASES' | 'FINAL'

/** A competitor an avatar attempt was started from; the page text itself stays on the server. */
export interface AvatarCompetitor {
  name: string
  link: string | null
  reviewChars: number
  pageRead: boolean
  note: string | null
  /** A page of their reviews (Trustpilot, Yelp…), read in the background. */
  reviewsLink: string | null
  linkedReviewChars: number
  reviewsNote: string | null
}

/** Fields read from the final avatar, for its summary card. Empty strings where the avatar doesn't say. */
export interface AvatarFields {
  name: string
  coreDesire: 'Health' | 'Wealth' | 'Relationships' | string
  niches: string[]
  ageRange: string
  gender: string
  location: string
  income: string
  companyRevenue: string
  nicheSize: string
  personalityTypes: string[]
  oneLiner: string
}

export interface AvatarCompetitorInput { name: string; link?: string; reviews?: string; reviewsLink?: string }

export interface AvatarRunSummary {
  id: number
  title: string
  status: 'RUNNING' | 'READY' | 'FAILED'
  currentStep: AvatarStep | null
  done: AvatarStep[]
  /** This attempt is exactly what the customer's profile holds now. */
  live: boolean
  createdAt: string
  /** How many attempts a master avatar combines; 0 for one made from reviews. */
  sourceCount: number
  /** Kept among the saved avatars, which Avatar OS steps can build on. */
  saved: boolean
  /** The saved avatar in the profile. */
  primary: boolean
  /** The avatar's name, once its fields are read. */
  name: string | null
  /** A step was edited after the final avatar was written. */
  finalStale: boolean
}

export interface AvatarRunDetail {
  run: AvatarRunSummary
  companyId: number
  /** Null for a master avatar. */
  reviews: string | null
  sections: Partial<Record<AvatarStep, string>>
  samplePost: string | null
  note: string | null
  startedAt: string
  profileText: string
  /** A master avatar's sources, as they were when combined. */
  sources: { id: number; title: string }[]
  /** The competitors it was started from; empty for older attempts and master avatars. */
  competitors: AvatarCompetitor[]
  fields: AvatarFields | null
  /** Its page in Notion, once sent. */
  notionUrl: string | null
}

export interface CustomerProfileInput {
  name: string
  industry?: string
  brandVoice?: string
  website?: string
  timezone?: string
  offer?: string
  audience?: string
  bannedTopics?: string
  notes?: string
  spanishCopies?: boolean
}

/** Last 7 days against the 7 before, as the backend computes it for the AI. */
export interface KpiTrend {
  metric: string
  daily: boolean
  current: number
  previous: number | null
}

export type CadenceKey = 'OFF' | 'DAILY' | 'WEEKLY' | 'MONTHLY'

/** A customer's Strange Loop cadence, in the customer's own timezone. */
export interface LoopSchedule {
  companyId: number
  companyName: string
  cadence: CadenceKey
  timeOfDay: string | null
  dayOfWeek: number | null
  dayOfMonth: number | null
  timezone: string
  nextRunAt: string | null
  lastScheduledRunAt: string | null
}

export interface LoopScheduleInput {
  cadence: CadenceKey
  timeOfDay?: string
  dayOfWeek?: number
  dayOfMonth?: number
}

export interface CycleTask {
  key: string
  title: string
  detail: string
}

export interface OwnerNote {
  source: string
  ref: string | null
  text: string
}

/** One cycle's record: what CMO² did and decided, and what it read back from the owner. */
export interface CycleRecord {
  iterationId: number
  iterationNo: number
  periodStart: string
  periodEnd: string
  summary: string | null
  decisions: string[]
  tasksCompleted: string[]
  tasksPending: CycleTask[]
  contentProduced: string[]
  operatorNotes: OwnerNote[]
  links: Record<string, string>
}

export interface AiInteraction {
  id: number
  iterationId: number | null
  stage: string | null
  kind: string
  tier: string
  model: string | null
  prompt: string | null
  response: string | null
  inputTokens: number
  outputTokens: number
  createdAt: string
  cacheReadTokens: number
  cacheWriteTokens: number
}

/** What every AI call for a customer starts from; figures go only into the tasks that use them. */
export interface IdentityPreview {
  companyId: number
  text: string
  figures: string
}

export type CanonStatus = 'DRAFT' | 'APPROVED' | 'RETIRED'

export interface CanonVersion {
  id: number
  versionNo: number | null
  status: CanonStatus
  content: string
  changeNote: string | null
  proposedByUserId: number | null
  approvedByUserId: number | null
  approvedAt: string | null
  createdAt: string
  updatedAt: string
}

/** A customer's brand canon: only the approved version reaches the AI. */
export interface CustomerCanon {
  companyId: number
  approved: CanonVersion | null
  draft: CanonVersion | null
  history: CanonVersion[]
}

export interface LearningHypothesis {
  statement: string
  metric: string
  expectedDirection: 'up' | 'down'
  confidence: number
}

/** Stage 2's reading of one cycle. source: ai, rules (AI unavailable) or no-data. */
export interface LearningRecord {
  iterationId: number
  iterationNo: number
  source: 'ai' | 'rules' | 'no-data'
  observations: string[]
  hypotheses: LearningHypothesis[]
  confidence: number
  note: string | null
  createdAt: string
}

export type ExperimentStatus = 'PROPOSED' | 'APPLIED' | 'MEASURED' | 'REJECTED' | 'FAILED'

export interface Experiment {
  id: number
  iterationId: number
  hypothesis: string
  action: 'DRAFT_SOCIAL_POST' | 'UPDATE_CUSTOM_VALUE' | 'SUGGESTION'
  riskTier: string
  status: ExperimentStatus
  metric: string
  metricLabel: string
  expectedDirection: 'up' | 'down'
  params: Record<string, string>
  baselineValue: number | null
  resultValue: number | null
  outcome: 'SUPPORTED' | 'NOT_SUPPORTED' | 'INCONCLUSIVE' | null
  resultSummary: string | null
  assetId: number | null
  decisionNote: string | null
  createdAt: string
  appliedAt: string | null
  measuredAt: string | null
}

/** A Content Studio format: one platform and post type, with its AI agent's instructions. */
export interface StudioFormat {
  key: string
  platform: string
  platformLabel: string
  label: string
  assetType: string
  /** True when GoHighLevel's Social Planner can schedule it as a single post. */
  publishable: boolean
  ghlPlatform: string | null
  maxChars: number
  guidance: string
}

export type ContentSourceKind = 'TRANSCRIPT' | 'NOTES' | 'ARTICLE' | 'RECORDING' | 'UPLOAD' | 'LINK'

/** Where the background idea search stands. */
export type ContentSourceStatus = 'PENDING' | 'ANALYZING' | 'READY' | 'TOO_SHORT' | 'FAILED'

export interface ContentSourceSummary {
  id: number
  companyId: number
  title: string
  kind: ContentSourceKind
  characters: number
  preview: string
  analyzedAt: string | null
  ideaCount: number
  createdAt: string
  status: ContentSourceStatus
  statusNote: string | null
  starred: boolean
  lastUsedAt: string | null
  /** Drafts written from this source so far. */
  generated: number
  originUrl: string | null
  originFile: string | null
}

export interface ContentIdea {
  id: number
  type: 'INSIGHT' | 'STORY' | 'TIP' | 'CONTRARIAN' | 'HOW_TO' | 'STAT'
  title: string
  summary: string | null
  hooks: string[]
  quote: string | null
  /** Hook strength for this customer's audience, 0–100 (null for ideas found before scoring). */
  viralityScore: number | null
  viralityReason: string | null
}

export interface ContentSourceDetail {
  source: ContentSourceSummary
  body: string
  ideas: ContentIdea[]
}

export interface ContentBatch {
  id: number
  companyId: number
  sourceId: number
  status: 'RUNNING' | 'COMPLETED' | 'PARTIAL' | 'FAILED'
  totalPieces: number
  completed: number
  failed: number
  note: string | null
  createdAt: string
  finishedAt: string | null
}

export interface ContentBatchInput {
  sourceId: number
  includeFullSource: boolean
  ideaIds: number[]
  formats: string[]
  draftsPerFormat: number
  translate: boolean
  smartSchedule: boolean
}

// ---- Avatar OS (the steps after the customer avatar) ----

export type AvatarOsStepKey =
  | 'BRAND_STORY' | 'POSITIONING' | 'LEAD_MAGNET_IDEAS' | 'LEAD_MAGNET' | 'STORY_MINER' | 'STORY_TIME' | 'REFERRAL_PARTNERS'

export interface AvatarOsWorkSummary {
  id: number
  step: AvatarOsStepKey
  title: string
  status: 'RUNNING' | 'READY' | 'FAILED'
  /** The owner chose this run for its step; later steps read it. */
  inUse: boolean
  /** For brand story and positioning: the customer's profile holds exactly this run's text. */
  live: boolean
  hasOutput: boolean
  messageCount: number
  note: string | null
  createdAt: string
  /** The saved avatar it was built on, when not the primary one. */
  avatarRunId: number | null
}

export interface AvatarOsItem {
  title: string
  [field: string]: string | number | undefined
}

export interface AvatarOsOutput {
  summary: string
  sections: { title: string; body: string }[]
  items: AvatarOsItem[]
}

export interface AvatarOsPage { url: string; title: string | null; text: string; note: string | null }

export interface AvatarOsGiven {
  notes: string | null
  idea: string | null
  source: string | null
  pages: AvatarOsPage[]
  item: AvatarOsItem | null
  fromWorkId: number | null
}

export interface AvatarOsMessage { id: number; role: 'USER' | 'ASSISTANT'; content: string; createdAt: string }

export interface AvatarOsWorkDetail {
  work: AvatarOsWorkSummary
  companyId: number
  given: AvatarOsGiven
  output: AvatarOsOutput
  messages: AvatarOsMessage[]
}

export interface AvatarOsStepOverview {
  step: AvatarOsStepKey
  label: string
  reads: AvatarOsStepKey[]
  chat: boolean
  works: AvatarOsWorkSummary[]
  /** Earlier steps it reads that have no finished result yet. */
  waitingFor: AvatarOsStepKey[]
}

/** The avatar attempt the steps build on: the one saved to the profile, else the newest finished one. */
export interface AvatarOsAvatarSource { runId: number; title: string; saved: boolean; marketLanguage: boolean; competitors: string[] }

/** A saved avatar a step can build on. */
export interface AvatarOsSavedAvatar { runId: number; title: string; name: string | null; primary: boolean; marketLanguage: boolean; competitors: string[] }

export interface AvatarOsOverview {
  companyId: number
  avatarSaved: boolean
  offerDetails: string | null
  /** The owner skipped the core offer for now; never true once an offer is saved. */
  offerSkipped: boolean
  positioning: string | null
  brandStory: string | null
  steps: AvatarOsStepOverview[]
  avatar: AvatarOsAvatarSource | null
  /** The customer's website, which the core offer can be drafted from. */
  website: string | null
  /** The saved avatars, newest first; one is primary. */
  savedAvatars: AvatarOsSavedAvatar[]
}

export interface AvatarOsStartInput {
  title?: string
  notes?: string
  idea?: string
  source?: string
  links?: string[]
  fromWorkId?: number
  itemIndex?: number
  /** A saved avatar to build on instead of the primary one. */
  avatarRunId?: number
}
