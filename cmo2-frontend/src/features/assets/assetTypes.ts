import type { AssetTypeKey } from '../../lib/types'

/** The types the Asset Generator writes, in the order it offers them. */
export const GENERATOR_TYPES: { key: AssetTypeKey; label: string }[] = [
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

/** Every asset type's label, including the Content Studio formats that aren't a single post. */
const LABELS: Record<string, string> = {
  ...Object.fromEntries(GENERATOR_TYPES.map((t) => [t.key, t.label])),
  VIDEO_SCRIPT: 'Video Script',
  CAROUSEL: 'Carousel',
  NEWSLETTER: 'Newsletter',
}

/** Where a type sits in lists: the Generator's order, then the Studio formats, then anything new. */
export const typeOrder = (type: string): number => {
  const i = Object.keys(LABELS).indexOf(type)
  return i < 0 ? Number.MAX_SAFE_INTEGER : i
}

export const typeLabel = (type: string): string => LABELS[type] ?? type.replace(/_/g, ' ').toLowerCase()
