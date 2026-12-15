import { useEffect, useRef } from 'react'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem, AssetDeployment, BlogOptions } from '../../lib/types'
import { blogOptions, publishBlogPost, publishBlogPostNow, uploadBlogCover } from './assetsApi'

/**
 * An approved blog post: pick the customer's GHL blog, author and categories, check the link and
 * the featured image, then publish now, schedule it, or save it as a draft in GHL.
 */
export default function BlogPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const qc = useQueryClient()
  const options = useQuery<BlogOptions>({ queryKey: ['blog-options', a.id], queryFn: () => blogOptions(a.id) })
  const refresh = () => {
    onDone()
    qc.invalidateQueries({ queryKey: ['blog-options', a.id] })
  }

  return (
    <div className="mt-4 space-y-3 rounded-lg border border-white/10 p-3">
      <h4 className="text-sm font-semibold text-white">Publish to the customer's GHL blog</h4>
      {options.isLoading && <p className="text-xs text-gray-500">Loading the customer's blogs…</p>}
      {options.isError && <p className="text-xs text-red-300">{apiErrorMessage(options.error, 'Could not load the blog settings')}</p>}
      {options.data && <BlogBody assetId={a.id} data={options.data} onDone={refresh} />}
    </div>
  )
}

function BlogBody({ assetId, data, onDone }: { assetId: number; data: BlogOptions; onDone: () => void }) {
  const latest = data.latest
  const inGhl = latest?.status === 'ACCEPTED'
  return (
    <>
      {!data.live && <p className="text-xs text-gray-500">Demo connection: the blog and the post are simulated.</p>}
      <div className="space-y-1 rounded-lg bg-white/[0.03] p-3 text-sm">
        <p className="break-words"><span className="text-gray-500">Title: </span><span className="text-white">{data.title ?? '(none)'}</span></p>
        <p className="break-words text-xs"><span className="text-gray-500">Description: </span><span className="text-gray-300">{data.description ?? '(none)'}</span></p>
        {data.problem && <p className="text-xs text-amber-300">{data.problem}.</p>}
      </div>
      <Cover assetId={assetId} data={data} disabled={inGhl} onDone={onDone} />
      {inGhl ? <Result assetId={assetId} deployment={latest!} onDone={onDone} /> : <PublishForm assetId={assetId} data={data} onDone={onDone} />}
    </>
  )
}

function Cover({ assetId, data, disabled, onDone }: { assetId: number; data: BlogOptions; disabled: boolean; onDone: () => void }) {
  const input = useRef<HTMLInputElement>(null)
  const upload = useMutation({ mutationFn: (f: File) => uploadBlogCover(assetId, f), onSuccess: onDone })
  return (
    <div className="flex flex-wrap items-center gap-3">
      {data.imageUrl ? (
        <img src={data.imageUrl} alt="Featured image" className="h-14 w-24 rounded border border-white/10 bg-white object-contain" />
      ) : (
        <div className="flex h-14 w-24 items-center justify-center rounded border border-dashed border-white/20 text-[10px] text-gray-500">No image</div>
      )}
      <div className="min-w-[12rem] flex-1 text-xs text-gray-400">
        {data.imageSource === 'cover' ? 'Featured image: uploaded for this post.'
          : data.imageSource === 'logo' ? 'Featured image: the customer\'s logo. Upload another image for this post if you like.'
          : 'GHL needs a featured image: upload one, or add the customer\'s logo on their page.'}
      </div>
      {!disabled && (
        <>
          <input ref={input} type="file" accept="image/png,image/jpeg,image/webp" className="hidden"
                 onChange={(e) => {
                   const f = e.target.files?.[0]
                   e.target.value = ''
                   if (f) upload.mutate(f)
                 }} />
          <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={upload.isPending} onClick={() => input.current?.click()}>
            {upload.isPending ? 'Uploading…' : 'Upload image'}
          </button>
        </>
      )}
      {upload.isError && <p role="alert" className="w-full text-xs text-red-300">{apiErrorMessage(upload.error, 'Could not upload the image')}</p>}
    </div>
  )
}

const publishSchema = z.object({
  blogId: z.string().min(1, 'Choose a blog'),
  authorId: z.string().min(1, 'Choose an author'),
  categoryIds: z.array(z.string()),
  slug: z.string().trim().min(1, 'Enter the post\'s link')
    .max(100, 'At most 100 characters')
    .regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/, 'Lower-case letters, digits and dashes only'),
  mode: z.enum(['NOW', 'SCHEDULE', 'DRAFT']),
  when: z.string(),
  confirmRetry: z.boolean(),
}).refine((v) => v.mode !== 'SCHEDULE' || (v.when !== '' && new Date(v.when).getTime() > Date.now() + 60_000), {
  message: 'Pick a time at least a minute from now',
  path: ['when'],
})
type PublishValues = z.infer<typeof publishSchema>

const publishResolver: Resolver<PublishValues> = async (values) => {
  const parsed = publishSchema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

function PublishForm({ assetId, data, onDone }: { assetId: number; data: BlogOptions; onDone: () => void }) {
  const unconfirmed = data.latest?.status === 'UNCONFIRMED'
  const { register, handleSubmit, watch, setValue, formState: { errors } } = useForm<PublishValues>({
    resolver: publishResolver,
    defaultValues: {
      blogId: data.blogs.length === 1 ? data.blogs[0].id : '',
      authorId: data.authors.length === 1 ? data.authors[0].id : '',
      categoryIds: [],
      slug: data.slug,
      mode: 'NOW',
      when: localInput(new Date(Date.now() + 24 * 60 * 60_000)),
      confirmRetry: false,
    },
  })
  // Options arrive after the form mounts when a blog is added in GHL meanwhile; keep a single choice preselected.
  useEffect(() => {
    if (data.blogs.length === 1) setValue('blogId', data.blogs[0].id)
    if (data.authors.length === 1) setValue('authorId', data.authors[0].id)
  }, [data.blogs, data.authors, setValue])
  const mode = watch('mode')
  const publish = useMutation({
    mutationFn: (v: PublishValues) => publishBlogPost(assetId, {
      blogId: v.blogId, authorId: v.authorId, categoryIds: v.categoryIds, slug: v.slug, mode: v.mode,
      at: v.mode === 'SCHEDULE' ? new Date(v.when).toISOString() : undefined, confirmRetry: v.confirmRetry,
    }),
    onSuccess: onDone,
  })
  const blocked = data.problem != null || !data.imageUrl

  if (data.blogs.length === 0) {
    return <p className="text-xs text-amber-300">This customer has no blog in GoHighLevel yet: create one under Sites → Blogs, then reload.</p>
  }
  if (data.authors.length === 0) {
    return <p className="text-xs text-amber-300">The customer's GHL blog has no authors: add one in GoHighLevel, then reload.</p>
  }
  return (
    <form className="space-y-3" onSubmit={handleSubmit((v) => publish.mutate(v))}>
      {data.latest && data.latest.status !== 'ACCEPTED' && data.latest.errorMessage && (
        <p className="text-xs text-amber-300">Last attempt: {data.latest.errorMessage}</p>
      )}
      <div className="grid gap-3 sm:grid-cols-2">
        <div>
          <label className="label" htmlFor={`blog-${assetId}`}>Blog</label>
          <select id={`blog-${assetId}`} className="input h-9 py-0 text-sm" {...register('blogId')}>
            <option value="">Choose a blog…</option>
            {data.blogs.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
          </select>
          {errors.blogId && <p className="mt-1 text-xs text-red-300">{errors.blogId.message}</p>}
        </div>
        <div>
          <label className="label" htmlFor={`author-${assetId}`}>Author</label>
          <select id={`author-${assetId}`} className="input h-9 py-0 text-sm" {...register('authorId')}>
            <option value="">Choose an author…</option>
            {data.authors.map((b) => <option key={b.id} value={b.id}>{b.name}</option>)}
          </select>
          {errors.authorId && <p className="mt-1 text-xs text-red-300">{errors.authorId.message}</p>}
        </div>
      </div>
      {data.categories.length > 0 && (
        <fieldset>
          <legend className="label">Categories</legend>
          <div className="flex flex-wrap gap-3">
            {data.categories.map((c) => (
              <label key={c.id} className="flex items-center gap-1.5 text-xs text-gray-300">
                <input type="checkbox" value={c.id} {...register('categoryIds')} /> {c.name}
              </label>
            ))}
          </div>
        </fieldset>
      )}
      <div>
        <label className="label" htmlFor={`slug-${assetId}`}>Link (URL slug)</label>
        <input id={`slug-${assetId}`} className="input h-9 font-mono text-sm" {...register('slug')} />
        {errors.slug && <p className="mt-1 text-xs text-red-300">{errors.slug.message}</p>}
      </div>
      <fieldset>
        <legend className="label">When</legend>
        <div className="flex flex-wrap gap-4 text-xs text-gray-300">
          <label className="flex items-center gap-1.5"><input type="radio" value="NOW" {...register('mode')} /> Publish now</label>
          <label className="flex items-center gap-1.5"><input type="radio" value="SCHEDULE" {...register('mode')} /> Schedule</label>
          <label className="flex items-center gap-1.5"><input type="radio" value="DRAFT" {...register('mode')} /> Save as GHL draft</label>
        </div>
      </fieldset>
      {mode === 'SCHEDULE' && (
        <div className="max-w-xs">
          <label className="label" htmlFor={`blog-when-${assetId}`}>Goes live at (your time)</label>
          <input id={`blog-when-${assetId}`} type="datetime-local" className="input h-9 text-sm" {...register('when')} />
          {errors.when && <p className="mt-1 text-xs text-red-300">{errors.when.message}</p>}
        </div>
      )}
      {unconfirmed && (
        <label className="flex items-start gap-2 text-xs text-amber-200">
          <input type="checkbox" className="mt-0.5" {...register('confirmRetry')} />
          I checked the customer's blog and the post from the last attempt isn't there.
        </label>
      )}
      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className="btn-primary" disabled={blocked || publish.isPending}>
          {publish.isPending ? 'Sending to GHL…' : mode === 'NOW' ? 'Publish now' : mode === 'SCHEDULE' ? 'Schedule post' : 'Save as draft'}
        </button>
        {publish.isError && <span role="alert" className="text-sm text-red-300">{apiErrorMessage(publish.error, 'Could not publish')}</span>}
      </div>
    </form>
  )
}

function Result({ assetId, deployment, onDone }: { assetId: number; deployment: AssetDeployment; onDone: () => void }) {
  const s = deployment.settings ?? {}
  const now = useMutation({ mutationFn: () => publishBlogPostNow(assetId), onSuccess: onDone })
  const label = s.status === 'DRAFT' ? 'Saved as a draft in GHL'
    : s.status === 'SCHEDULED' ? `Scheduled for ${s.publishedAt ? new Date(s.publishedAt).toLocaleString() : '—'}`
    : `Published ${s.publishedAt ? new Date(s.publishedAt).toLocaleString() : ''}`
  return (
    <div className="space-y-2 text-sm">
      <p className="text-gray-200">{label}</p>
      <p className="text-xs text-gray-500">
        Post <span className="font-mono">{deployment.externalRef}</span>
        {s.slug && <> · link <span className="font-mono">{s.slug}</span></>}
        {s.url && <> · <a className="text-brand-glow underline" href={s.url} target="_blank" rel="noreferrer noopener">open</a></>}
      </p>
      {s.status !== 'PUBLISHED' && (
        <div className="flex flex-wrap items-center gap-3">
          <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={now.isPending} onClick={() => now.mutate()}>
            {now.isPending ? 'Publishing…' : 'Publish now'}
          </button>
          {now.isError && <span role="alert" className="text-xs text-red-300">{apiErrorMessage(now.error, 'Could not publish')}</span>}
        </div>
      )}
    </div>
  )
}

function localInput(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
