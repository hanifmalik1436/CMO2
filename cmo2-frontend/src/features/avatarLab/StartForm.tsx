import { useRef, useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useFieldArray, useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { GlassCard } from '../../components/ui/GlassCard'
import { apiErrorMessage } from '../../lib/api'
import { Icon } from '../studio/icons'
import { startAvatarRun } from './avatarLabApi'
import { watchRun } from './RunWatcher'
import type { AvatarRunDetail } from '../../lib/types'

const MIN_REVIEWS = 200
const MAX_REVIEWS = 60_000
const MAX_COMPETITORS = 5
const ENOUGH = 25

// Mirrors StartRunRequest and AvatarLabService's checks on the backend.
const competitor = z.object({
  name: z.string().trim().min(1, 'Name this competitor').max(200),
  link: z.string().trim().max(2000)
    .refine((v) => v === '' || /^https?:\/\/\S+$/i.test(v), 'Use a web address starting with http:// or https://'),
  reviews: z.string().max(MAX_REVIEWS),
  reviewsLink: z.string().trim().max(2000)
    .refine((v) => v === '' || /^https?:\/\/\S+$/i.test(v), 'Use a web address starting with http:// or https://')
    .refine((v) => !isGoogle(v), "Google reviews can't be read automatically: open them, copy the reviews and paste them below"),
}).refine((c) => c.link !== '' || c.reviews.trim() !== '' || c.reviewsLink !== '',
  { message: 'Paste their reviews, or add their reviews page or web page', path: ['reviews'] })

/** Google Maps and Search load their reviews with JavaScript, so nothing readable comes back (as the backend says). */
function isGoogle(url: string): boolean {
  try {
    const host = new URL(url).hostname.toLowerCase()
    return host === 'g.page' || host === 'goo.gl' || host === 'maps.app.goo.gl' || /(^|\.)google\.[a-z.]+$/.test(host)
  } catch {
    return false
  }
}

const schema = z.object({
  title: z.string().trim().min(1, 'Name this attempt').max(200),
  competitors: z.array(competitor).min(1).max(MAX_COMPETITORS),
}).superRefine((v, ctx) => {
  const chars = v.competitors.reduce((n, c) => n + c.reviews.trim().length, 0)
  const linked = v.competitors.some((c) => c.reviewsLink.trim() !== '')
  if (chars < MIN_REVIEWS && !linked) ctx.addIssue({ code: 'custom', path: ['total'], message: `Paste at least ${MIN_REVIEWS} characters of reviews in all` })
  if (chars > MAX_REVIEWS) ctx.addIssue({ code: 'custom', path: ['total'], message: `At most ${MAX_REVIEWS.toLocaleString()} characters of reviews in all` })
})
type FormValues = { title: string; competitors: { name: string; link: string; reviews: string; reviewsLink: string }[] }

type Tree = Record<string, unknown>

/** Errors nested by path (competitors → 0 → reviews), the shape React Hook Form re-checks fields against. */
const zodResolver: Resolver<FormValues> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values, errors: {} }
  const errors: Tree = {}
  for (const issue of parsed.error.issues) {
    let node = errors
    issue.path.forEach((key, i) => {
      const k = String(key)
      if (i === issue.path.length - 1) node[k] ??= { type: issue.code, message: issue.message }
      else node = (node[k] ??= {}) as Tree
    })
  }
  return { values: {}, errors: errors as never }
}

function messageAt(errors: unknown, path: string): string | undefined {
  let node: unknown = errors
  for (const k of path.split('.')) node = node && typeof node === 'object' ? (node as Tree)[k] : undefined
  const message = node && typeof node === 'object' ? (node as Tree).message : undefined
  return typeof message === 'string' ? message : undefined
}

const blank = { name: '', link: '', reviews: '', reviewsLink: '' }

/** Blank lines separate reviews; without any, each line counts as one. */
function countReviews(text: string): number {
  if (!text.trim()) return 0
  const blocks = text.split(/\n\s*\n/).filter((b) => b.trim())
  return blocks.length > 1 ? blocks.length : text.split('\n').filter((l) => l.trim()).length
}

/** Step 1.1: the competitors whose reviews (and web pages) the avatar is built from. */
export function StartForm({ companyId, companyName, onStarted }: { companyId: number; companyName: string; onStarted: (d: AvatarRunDetail) => void }) {
  const file = useRef<HTMLInputElement>(null)
  const loadInto = useRef<number>(0)
  const [error, setError] = useState<string | null>(null)
  const { register, control, handleSubmit, watch, setValue, getValues, formState: { errors, isSubmitted } } = useForm<FormValues>({
    resolver: zodResolver, defaultValues: { title: '', competitors: [{ ...blank }] },
  })
  const { fields, append, remove } = useFieldArray({ control, name: 'competitors' })
  const err = (path: string): string | undefined => messageAt(errors, path)
  const start = useMutation({
    mutationFn: (v: FormValues) => startAvatarRun(companyId, {
      title: v.title.trim(),
      competitors: v.competitors.map((c) => ({
        name: c.name.trim(), link: c.link.trim() || undefined, reviews: c.reviews.trim() || undefined,
        reviewsLink: c.reviewsLink.trim() || undefined,
      })),
    }),
    onSuccess: (d) => { watchRun(d.run, companyId); onStarted(d) },
    onError: (e) => setError(apiErrorMessage(e, 'Could not start')),
  })
  const competitors = watch('competitors')
  const count = competitors.reduce((n, c) => n + countReviews(c.reviews), 0)
  const chars = competitors.reduce((n, c) => n + c.reviews.trim().length, 0)
  const linked = competitors.some((c) => c.reviewsLink.trim() !== '')
  const totalProblem = chars < MIN_REVIEWS && !linked ? `Paste at least ${MIN_REVIEWS} characters of reviews in all`
    : chars > MAX_REVIEWS ? `At most ${MAX_REVIEWS.toLocaleString()} characters of reviews in all` : null

  async function load(f: File | undefined) {
    if (!f) return
    if (f.size > 1_000_000) {
      setError('That file is too large. Paste the reviews you want to use instead.')
      return
    }
    const text = await f.text()
    const path = `competitors.${loadInto.current}.reviews` as const
    setValue(path, [getValues(path).trim(), text.trim()].filter(Boolean).join('\n\n'), { shouldDirty: true })
    setError(null)
  }

  return (
    <GlassCard className="lab-in">
      <p className="text-xs font-semibold uppercase tracking-wide text-brand-glow">Step 1.1</p>
      <h2 className="text-lg font-semibold text-white">Competitors &amp; reviews: who buys from businesses like {companyName}?</h2>
      <p className="mt-1 max-w-2xl text-sm text-gray-400">
        Add the competitors whose customers you want to understand: their web page (its about, services, pricing and reviews
        pages are read too), a page of their reviews (Trustpilot, Yelp, Facebook…), or reviews you paste (Google's have to be
        pasted). That's all it needs: the 13 research steps (avatar, market thinking, pains and desires,
        a day in the life, preferred methods, survival and enjoyment, topics and keywords, problem statements, questions,
        colloquialisms, need and desire statements, relevant phrases) run one after another, each fed by the ones before, and
        then the final customer avatar is written from all of them.
      </p>
      <form className="mt-5 space-y-4" onSubmit={handleSubmit((v) => { setError(null); start.mutate(v) })}>
        <div>
          <label className="label" htmlFor="lab-title">Name this attempt</label>
          <input id="lab-title" className="input" placeholder="e.g. Homeowners, from competitor reviews" {...register('title')} />
          {err('title') && <p className="mt-1 text-xs text-red-300">{err('title')}</p>}
        </div>

        <input ref={file} type="file" accept=".txt,.csv,.md,text/plain,text/csv" className="hidden" aria-label="Load reviews from a file"
               onChange={(e) => { void load(e.target.files?.[0]); e.target.value = '' }} />
        <ol className="space-y-3">
          {fields.map((f, i) => {
            const reviews = competitors[i]?.reviews ?? ''
            return (
              <li key={f.id} className="lab-in rounded-xl border border-white/10 bg-white/[0.03] p-4">
                <div className="mb-3 flex items-center gap-3">
                  <span className="grid h-7 w-7 shrink-0 place-items-center rounded-full bg-brand/30 text-xs font-semibold text-white">{i + 1}</span>
                  <span className="flex-1 text-sm font-medium text-white">Competitor {i + 1}</span>
                  {fields.length > 1 && (
                    <button type="button" className="inline-flex items-center gap-1.5 rounded-lg px-2 py-1 text-xs text-gray-400 hover:bg-white/10 hover:text-red-300"
                            aria-label={`Remove competitor ${i + 1}`} onClick={() => remove(i)}>
                      <Icon name="trash" className="h-3.5 w-3.5" /> Remove
                    </button>
                  )}
                </div>
                <div className="grid gap-3 sm:grid-cols-2">
                  <div>
                    <label className="label" htmlFor={`comp-name-${i}`}>Name</label>
                    <input id={`comp-name-${i}`} className="input" placeholder="e.g. Rival Solar" {...register(`competitors.${i}.name`)} />
                    {err(`competitors.${i}.name`) && <p className="mt-1 text-xs text-red-300">{err(`competitors.${i}.name`)}</p>}
                  </div>
                  <div>
                    <label className="label" htmlFor={`comp-link-${i}`}>Web page (optional)</label>
                    <input id={`comp-link-${i}`} className="input" inputMode="url" placeholder="https://…" {...register(`competitors.${i}.link`)} />
                    {err(`competitors.${i}.link`) && <p className="mt-1 text-xs text-red-300">{err(`competitors.${i}.link`)}</p>}
                  </div>
                  <div className="sm:col-span-2">
                    <label className="label" htmlFor={`comp-rlink-${i}`}>Reviews page (optional)</label>
                    <input id={`comp-rlink-${i}`} className="input" inputMode="url" placeholder="https://www.trustpilot.com/review/… or a Yelp, Facebook or Houzz page"
                           {...register(`competitors.${i}.reviewsLink`)} />
                    {err(`competitors.${i}.reviewsLink`)
                      ? <p className="mt-1 text-xs text-red-300">{err(`competitors.${i}.reviewsLink`)}</p>
                      : <p className="mt-1 text-xs text-gray-500">Read in the background and added to their reviews. Google reviews can't be read this way: paste them below.</p>}
                  </div>
                </div>
                <div className="mt-3">
                  <div className="flex items-end justify-between gap-3">
                    <label className="label" htmlFor={`comp-reviews-${i}`}>Their reviews{competitors[i]?.reviewsLink.trim() ? ' (optional with a reviews page)' : ''}</label>
                    <button type="button" className="mb-1 inline-flex items-center gap-1.5 text-xs text-brand-glow hover:text-white"
                            onClick={() => { loadInto.current = i; file.current?.click() }}>
                      <Icon name="upload" className="h-3.5 w-3.5" /> Load .txt or .csv
                    </button>
                  </div>
                  <textarea id={`comp-reviews-${i}`} className="input min-h-[160px]" placeholder="Paste their reviews here, with a blank line between each one"
                            {...register(`competitors.${i}.reviews`)} />
                  <div className="mt-1 flex justify-between gap-3 text-xs">
                    <span className="text-red-300">{err(`competitors.${i}.reviews`)}</span>
                    <span className="tabular-nums text-gray-500">{countReviews(reviews)} reviews</span>
                  </div>
                </div>
              </li>
            )
          })}
        </ol>
        <button type="button" className="btn-ghost" disabled={fields.length >= MAX_COMPETITORS} onClick={() => append({ ...blank })}
                title={fields.length >= MAX_COMPETITORS ? `At most ${MAX_COMPETITORS} competitors` : undefined}>
          + Add competitor{fields.length >= MAX_COMPETITORS ? ` (max ${MAX_COMPETITORS})` : ''}
        </button>

        <div className="flex flex-wrap items-center gap-3 text-xs">
          <div className="h-1.5 w-32 overflow-hidden rounded-full bg-white/10" aria-hidden="true">
            <div className={`h-full rounded-full transition-all ${count >= ENOUGH ? 'bg-emerald-400' : 'bg-amber-400'}`} style={{ width: `${Math.min(100, (count / ENOUGH) * 100)}%` }} />
          </div>
          <span className={count >= ENOUGH ? 'text-emerald-300' : 'text-gray-400'}>
            {count >= ENOUGH ? `About ${count} reviews` : `About ${count} reviews; ${ENOUGH} or more gives a better avatar`}
          </span>
          <span className="ml-auto tabular-nums text-gray-500">{chars.toLocaleString()} / {MAX_REVIEWS.toLocaleString()}</span>
        </div>
        {isSubmitted && totalProblem && <p className="text-xs text-red-300">{totalProblem}</p>}

        <div className="flex flex-wrap items-center gap-3">
          <button type="submit" className="btn-primary" disabled={start.isPending}>
            <Icon name="sparkles" /> {start.isPending ? 'Starting…' : 'Create avatar'}
          </button>
          {error && <span role="alert" className="text-sm text-red-300">{error}</span>}
        </div>
      </form>
    </GlassCard>
  )
}
