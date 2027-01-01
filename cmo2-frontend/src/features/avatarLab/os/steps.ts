import type { AvatarOsStepKey } from '../../../lib/types'

export type OsTab = 'offer' | 'leads' | 'stories' | 'referrals'
export type LabTab = 'avatar' | OsTab

/**
 * The Avatar Lab's stages, in the order they build on each other. Stages 1 and 2 feed every AI call for the customer;
 * the optional ones are tools to use when a customer needs them, and don't count towards progress.
 */
export const TABS: { key: LabTab; no: number; label: string; hint: string; optional: boolean }[] = [
  { key: 'avatar', no: 1, label: 'Avatar', hint: 'Competitors → 13 research steps → final avatar', optional: false },
  { key: 'offer', no: 2, label: 'Offer & position', hint: 'Core offer (from the website) → positioning → brand story', optional: false },
  { key: 'leads', no: 3, label: 'Lead magnets', hint: 'Ideas → lead magnet → page & emails', optional: true },
  { key: 'stories', no: 4, label: 'Stories', hint: 'Story Miner → Story Time', optional: true },
  { key: 'referrals', no: 5, label: 'Referral partners', hint: 'Partners → follow-up chat', optional: true },
]

export const isOptional = (tab: LabTab) => !!TABS.find((t) => t.key === tab)?.optional

/** The tab named in the link; "message" is the old name of "offer". */
export function tabFromParam(value: string | null): LabTab {
  if (value === 'message') return 'offer'
  return TABS.find((t) => t.key === value)?.key ?? 'avatar'
}

export interface StepMeta {
  key: AvatarOsStepKey
  /** Stage and step, e.g. "2.2". */
  no: string
  label: string
  hint: string
  /** What the step reads, shown before it's started. */
  needs: string
}

export const STEP_META: Record<AvatarOsStepKey, StepMeta> = {
  POSITIONING: { key: 'POSITIONING', no: '2.2', label: 'Positioning', hint: 'What makes this business the obvious choice against the competitors: alternatives, what\'s unique, positioning statement, angles and taglines.', needs: 'Reads the avatar, its competitors and market language, and the core offer.' },
  BRAND_STORY: { key: 'BRAND_STORY', no: '2.3', label: 'Brand story', hint: 'The customer is the hero, the business the guide: problem, plan, success, one-liner and website hero.', needs: 'Reads the avatar, market language, core offer and positioning.' },
  LEAD_MAGNET_IDEAS: { key: 'LEAD_MAGNET_IDEAS', no: '3.1', label: 'Lead magnet ideas', hint: 'Ten free offers this avatar would swap their details for, scored for fit. Pick one to write.', needs: 'Reads the avatar, market language, positioning and brand story.' },
  LEAD_MAGNET: { key: 'LEAD_MAGNET', no: '3.2', label: 'Lead magnet', hint: 'The finished free resource, from an idea and your own material (notes, a file, a recording or a page).', needs: 'Pick an idea in 3.1, or describe your own.' },
  STORY_MINER: { key: 'STORY_MINER', no: '4.1', label: 'Story Miner', hint: 'A conversation that digs up true stories, one question at a time, then writes them up as a story bank.', needs: 'Reads the avatar, market language and brand story.' },
  STORY_TIME: { key: 'STORY_TIME', no: '4.2', label: 'Story Time', hint: 'Turns a rough story into hooks, a social post, an email story and a long version.', needs: 'Pick a story from the story bank in 4.1, or paste or record your own.' },
  REFERRAL_PARTNERS: { key: 'REFERRAL_PARTNERS', no: '5.1', label: 'Referral partners', hint: 'Up to 3 businesses that serve the same customers: fit, what\'s in it for them, and the messages to send. Then ask follow-up questions.', needs: 'Give their web pages (and reviews of them if you have some). Reads the avatar and positioning.' },
}

export const TAB_STEPS: Record<OsTab, AvatarOsStepKey[]> = {
  offer: ['POSITIONING', 'BRAND_STORY'],
  leads: ['LEAD_MAGNET_IDEAS', 'LEAD_MAGNET'],
  stories: ['STORY_MINER', 'STORY_TIME'],
  referrals: ['REFERRAL_PARTNERS'],
}

/** A place in the journey: a stage and the card to scroll to in it. */
export interface Target { tab: LabTab; id: string; label: string }

/** Every card of stages 2 to 5 in order; "Continue" goes to the one after. */
export const FLOW: Target[] = [
  { tab: 'offer', id: 'os-offer', label: '2.1 Core offer' },
  { tab: 'offer', id: 'os-POSITIONING', label: '2.2 Positioning' },
  { tab: 'offer', id: 'os-BRAND_STORY', label: '2.3 Brand story' },
  { tab: 'leads', id: 'os-LEAD_MAGNET_IDEAS', label: '3.1 Lead magnet ideas' },
  { tab: 'leads', id: 'os-LEAD_MAGNET', label: '3.2 Lead magnet' },
  { tab: 'leads', id: 'os-handoff', label: '3.3 Landing page & emails' },
  { tab: 'stories', id: 'os-STORY_MINER', label: '4.1 Story Miner' },
  { tab: 'stories', id: 'os-STORY_TIME', label: '4.2 Story Time' },
  { tab: 'referrals', id: 'os-REFERRAL_PARTNERS', label: '5.1 Referral partners' },
]

export function nextAfter(id: string): Target | null {
  const i = FLOW.findIndex((t) => t.id === id)
  return i >= 0 && i < FLOW.length - 1 ? FLOW[i + 1] : null
}

/** Which inputs each step's start form shows. */
export const STEP_FIELDS: Record<AvatarOsStepKey, { notes?: string; idea?: boolean; source?: string; file?: boolean; links?: string; linksRequired?: boolean }> = {
  POSITIONING: { notes: 'Notes (optional)', links: 'More competitor pages (optional, up to 3; the avatar\'s competitors are already included)' },
  BRAND_STORY: { notes: 'Notes for this run (optional): tone, what to stress' },
  LEAD_MAGNET_IDEAS: { notes: 'Focus (optional): a topic, format or audience to aim at' },
  LEAD_MAGNET: { idea: true, source: 'Your own material (optional): notes, a transcript, an outline', file: true, links: 'Source pages (optional, up to 3)' },
  STORY_MINER: {},
  STORY_TIME: { source: 'The rough story, as you\'d tell it', file: true, notes: 'Notes (optional): where you\'ll use it' },
  REFERRAL_PARTNERS: { links: 'Partner web pages (1 to 3)', linksRequired: true, source: 'Reviews of these businesses (optional)', notes: 'Notes (optional)' },
}
