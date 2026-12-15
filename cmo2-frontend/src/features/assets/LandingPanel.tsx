import { useState } from 'react'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem } from '../../lib/types'
import EmailPanel from './EmailPanel'
import { downloadLandingHtml, landingFragment, landingHtml, setLandingLink, uploadLandingToMedia } from './assetsApi'

/**
 * An approved landing page: preview it, use it as a web page (download, paste into a GHL funnel, or
 * put it in GHL media as a PDF), set the link its email points to, then email it like any approved email.
 */
export default function LandingPanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const email = item.email
  const preview = useQuery<string>({ queryKey: ['landing-html', a.id, email?.logoUrl ?? ''], queryFn: () => landingHtml(a.id) })
  const [copied, setCopied] = useState(false)
  const download = useMutation({ mutationFn: () => downloadLandingHtml(a.id) })
  const copy = useMutation({
    mutationFn: async () => {
      await navigator.clipboard.writeText(await landingFragment(a.id))
    },
    onSuccess: () => setCopied(true),
  })
  const upload = useMutation({ mutationFn: () => uploadLandingToMedia(a.id), onSuccess: onDone })
  if (!email) return null

  return (
    <>
      <div className="mt-4 space-y-4 rounded-lg border border-white/10 p-3">
        <h4 className="text-sm font-semibold text-white">Landing page</h4>
        {!email.logoUrl && (
          <p className="text-xs text-amber-300">
            No logo yet: upload it on the customer's page and the page and email will show it. Until then the company name is shown.
          </p>
        )}

        <section>
          <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400"><span className="text-brand-glow">1.</span> Use it as a web page</h5>
          <div className="mt-2 overflow-hidden rounded-lg border border-white/10 bg-white">
            {preview.isLoading && <p className="p-4 text-xs text-gray-500">Loading the preview…</p>}
            {preview.isError && <p className="p-4 text-xs text-red-600">{apiErrorMessage(preview.error, 'Could not load the preview')}</p>}
            {preview.data && (
              <iframe
                title={`Landing page preview ${a.id}`}
                sandbox=""
                srcDoc={preview.data}
                className="h-[420px] w-full"
              />
            )}
          </div>
          <div className="mt-3 flex flex-wrap items-center gap-2">
            <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={download.isPending} onClick={() => download.mutate()}>
              {download.isPending ? 'Preparing…' : 'Download .html'}
            </button>
            <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={copy.isPending} onClick={() => { setCopied(false); copy.mutate() }}>
              {copied ? 'Copied for GHL funnel' : 'Copy for GHL funnel'}
            </button>
            <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={upload.isPending} onClick={() => upload.mutate()}>
              {upload.isPending ? 'Uploading…' : email.pageSource === 'GHL_MEDIA' ? 'Upload PDF to GHL media again' : 'Upload PDF to GHL media'}
            </button>
          </div>
          <p className="mt-2 text-xs text-gray-500">
            <b>GHL funnel:</b> in the funnel page, add a <i>Custom code</i> element, paste, save, then put the page's link below.{' '}
            <b>GHL media:</b> GoHighLevel's media library doesn't accept .html files, so this uploads the page as a PDF and fills in its link. For a real web page, use the funnel.
          </p>
          {download.isError && <p className="mt-1 text-xs text-red-300">{apiErrorMessage(download.error, 'Could not download')}</p>}
          {copy.isError && <p className="mt-1 text-xs text-red-300">{apiErrorMessage(copy.error, 'Could not copy')}</p>}
          {upload.isError && <p role="alert" className="mt-1 text-xs text-red-300">{apiErrorMessage(upload.error, 'Could not upload')}</p>}
        </section>

        <PageLink item={item} onDone={onDone} />
      </div>
      <EmailPanel item={item} onDone={onDone} />
    </>
  )
}

const linkSchema = z.object({
  url: z.string().trim().max(2048, 'That link is too long')
    .refine((v) => v === '' || /^https:\/\/[A-Za-z0-9.-]+(:\d+)?(\/\S*)?$/.test(v), 'Enter the full https:// link'),
})
type LinkValues = z.infer<typeof linkSchema>

const linkResolver: Resolver<LinkValues> = async (values) => {
  const parsed = linkSchema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

function PageLink({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const email = item.email!
  const { register, handleSubmit, reset, formState: { errors } } = useForm<LinkValues>({
    resolver: linkResolver,
    defaultValues: { url: email.pageSource === 'FUNNEL' ? email.pageUrl ?? '' : '' },
  })
  const save = useMutation({ mutationFn: (url: string) => setLandingLink(a.id, url), onSuccess: onDone })

  return (
    <section className="border-t border-white/5 pt-3">
      <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400"><span className="text-brand-glow">2.</span> Page link</h5>
      <p className="mt-2 text-xs text-gray-400">
        {email.pageUrl ? (
          <>
            The email's button opens{' '}
            <a className="break-all text-brand-glow underline" href={email.pageUrl} target="_blank" rel="noreferrer noopener">{email.pageUrl}</a>
            {' '}({email.pageSource === 'GHL_MEDIA' ? 'PDF in GHL media' : 'GHL funnel page'}).
          </>
        ) : 'No page link yet: the email\'s button goes to the customer\'s website.'}
      </p>
      <form className="mt-2 flex flex-wrap items-start gap-2" onSubmit={handleSubmit((v) => save.mutate(v.url))}>
        <div className="min-w-[14rem] flex-1">
          <label className="sr-only" htmlFor={`page-link-${a.id}`}>GHL funnel page link</label>
          <input id={`page-link-${a.id}`} className="input h-9 text-sm" placeholder="https://… (the GHL funnel page you pasted it into)"
                 {...register('url')} />
          {errors.url && <p className="mt-1 text-xs text-red-300">{errors.url.message}</p>}
        </div>
        <button type="submit" className="btn-ghost h-9 px-3 py-0 text-xs" disabled={save.isPending}>
          {save.isPending ? 'Saving…' : 'Use this link'}
        </button>
        {email.pageUrl && (
          <button type="button" className="btn-ghost h-9 px-3 py-0 text-xs" disabled={save.isPending}
                  onClick={() => { reset({ url: '' }); save.mutate('') }}>
            Remove link
          </button>
        )}
      </form>
      {save.isError && <p role="alert" className="mt-1 text-xs text-red-300">{apiErrorMessage(save.error, 'Could not save the link')}</p>}
      {email.ghlTemplateId && <p className="mt-1 text-xs text-gray-500">After changing the link, update the GHL template below.</p>}
    </section>
  )
}
