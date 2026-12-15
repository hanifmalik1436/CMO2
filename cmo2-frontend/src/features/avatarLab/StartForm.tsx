import { useRef, useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { GlassCard } from '../../components/ui/GlassCard'
import { apiErrorMessage } from '../../lib/api'
import { Icon } from '../studio/icons'
import { startAvatarRun } from './avatarLabApi'
import type { AvatarRunDetail } from '../../lib/types'

const MAX_REVIEWS = 60_000
const ENOUGH = 25

// Mirrors StartRunRequest's Bean Validation on the backend.
const schema = z.object({
  title: z.string().trim().min(1, 'Name this attempt').max(200),
  reviews: z.string().trim().min(200, 'Paste at least 200 characters of reviews')
    .max(MAX_REVIEWS, `At most ${MAX_REVIEWS.toLocaleString()} characters`),
})
type FormValues = z.infer<typeof schema>

const zodResolver: Resolver<FormValues> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

/** Blank lines separate reviews; without any, each line counts as one. */
function countReviews(text: string): number {
  const blocks = text.split(/\n\s*\n/).filter((b) => b.trim())
  return blocks.length > 1 ? blocks.length : text.split('\n').filter((l) => l.trim()).length
}

export function StartForm({ companyId, companyName, onStarted }: { companyId: number; companyName: string; onStarted: (d: AvatarRunDetail) => void }) {
  const file = useRef<HTMLInputElement>(null)
  const [error, setError] = useState<string | null>(null)
  const { register, handleSubmit, watch, setValue, getValues, formState: { errors } } = useForm<FormValues>({
    resolver: zodResolver, defaultValues: { title: '', reviews: '' },
  })
  const start = useMutation({
    mutationFn: (v: FormValues) => startAvatarRun(companyId, v),
    onSuccess: onStarted,
    onError: (err) => setError(apiErrorMessage(err, 'Could not start')),
  })
  const reviews = watch('reviews')
  const count = countReviews(reviews)

  async function load(f: File | undefined) {
    if (!f) return
    if (f.size > 1_000_000) {
      setError('That file is too large. Paste the reviews you want to use instead.')
      return
    }
    const text = await f.text()
    setValue('reviews', [getValues('reviews').trim(), text.trim()].filter(Boolean).join('\n\n'), { shouldDirty: true })
    setError(null)
  }

  return (
    <GlassCard className="lab-in">
      <h2 className="text-lg font-semibold text-white">Who buys from {companyName}?</h2>
      <p className="mt-1 max-w-2xl text-sm text-gray-400">
        Paste what real people say: the business's own reviews, competitors' reviews, book reviews or video comments.
      </p>
      <form className="mt-5 space-y-4" onSubmit={handleSubmit((v) => { setError(null); start.mutate(v) })}>
        <div>
          <label className="label" htmlFor="lab-title">Name</label>
          <input id="lab-title" className="input" placeholder="e.g. Homeowners, from competitor reviews" {...register('title')} />
          {errors.title && <p className="mt-1 text-xs text-red-300">{errors.title.message}</p>}
        </div>
        <div>
          <div className="flex items-end justify-between gap-3">
            <label className="label" htmlFor="lab-reviews">Reviews</label>
            <button type="button" className="mb-1 inline-flex items-center gap-1.5 text-xs text-brand-glow hover:text-white" onClick={() => file.current?.click()}>
              <Icon name="upload" className="h-3.5 w-3.5" /> Load .txt or .csv
            </button>
            <input ref={file} type="file" accept=".txt,.csv,.md,text/plain,text/csv" className="hidden" aria-label="Load reviews from a file"
                   onChange={(e) => { void load(e.target.files?.[0]); e.target.value = '' }} />
          </div>
          <textarea id="lab-reviews" className="input min-h-[260px]" placeholder="Paste reviews here, with a blank line between each one" {...register('reviews')} />
          {errors.reviews && <p className="mt-1 text-xs text-red-300">{errors.reviews.message}</p>}
          <div className="mt-2 flex items-center gap-3 text-xs">
            <div className="h-1.5 w-32 overflow-hidden rounded-full bg-white/10" aria-hidden="true">
              <div className={`h-full rounded-full transition-all ${count >= ENOUGH ? 'bg-emerald-400' : 'bg-amber-400'}`} style={{ width: `${Math.min(100, (count / ENOUGH) * 100)}%` }} />
            </div>
            <span className={count >= ENOUGH ? 'text-emerald-300' : 'text-gray-400'}>
              {count >= ENOUGH ? `About ${count} reviews` : `About ${count} reviews; ${ENOUGH} or more gives a better avatar`}
            </span>
            <span className="ml-auto tabular-nums text-gray-500">{reviews.length.toLocaleString()} / {MAX_REVIEWS.toLocaleString()}</span>
          </div>
        </div>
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
