import { useState } from 'react'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiErrorMessage } from '../../lib/api'
import type { ApprovalItem, WebsiteOptions, WebsitePageInfo } from '../../lib/types'
import { downloadWebsiteZip, markWebsitePage, saveWebsiteSettings, websiteOptions, websitePage } from './assetsApi'

const HTTPS = /^https:\/\/[A-Za-z0-9.-]+(:\d+)?(\/\S*)?$/

function issues(error: z.ZodError) {
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return errors
}

/**
 * An approved website: choose its look and the Contact page's GHL form, preview every page,
 * download it as a ZIP, and paste each page into a GHL website (GHL has no API for website pages),
 * ticking them off. When every page is pasted the website counts as published.
 */
export default function WebsitePanel({ item, onDone }: { item: ApprovalItem; onDone: () => void }) {
  const a = item.asset
  const qc = useQueryClient()
  const options = useQuery<WebsiteOptions>({ queryKey: ['website-options', a.id], queryFn: () => websiteOptions(a.id) })
  const update = (data: WebsiteOptions) => {
    qc.setQueryData(['website-options', a.id], data)
    qc.invalidateQueries({ queryKey: ['website-page', a.id] })
    if (data.published !== options.data?.published) onDone()
  }

  return (
    <div className="mt-4 space-y-4 rounded-lg border border-white/10 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h4 className="text-sm font-semibold text-white">Website</h4>
        {options.data && options.data.pages.length > 0 && (
          <span className={`rounded-full px-2 py-0.5 text-[11px] ${options.data.published ? 'bg-emerald-500/15 text-emerald-300' : 'bg-white/5 text-gray-300'}`}>
            {options.data.published ? 'Published: every page is in GHL' : `${options.data.pastedCount} of ${options.data.pages.length} pages pasted`}
          </span>
        )}
      </div>
      {options.isLoading && <p className="text-xs text-gray-500">Loading the website…</p>}
      {options.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(options.error, 'Could not load the website')}</p>}
      {options.data && (options.data.problem
        ? <p role="alert" className="text-xs text-amber-300">{options.data.problem}. Edit the draft's text to fix it.</p>
        : <WebsiteBody assetId={a.id} data={options.data} onUpdate={update} />)}
    </div>
  )
}

function WebsiteBody({ assetId, data, onUpdate }: { assetId: number; data: WebsiteOptions; onUpdate: (d: WebsiteOptions) => void }) {
  const [shown, setShown] = useState(0)
  const download = useMutation({ mutationFn: () => downloadWebsiteZip(assetId) })
  const preview = useQuery<string>({
    queryKey: ['website-page', assetId, shown, 'preview'],
    queryFn: () => websitePage(assetId, shown, 'preview'),
  })

  return (
    <>
      {data.privacyTemplate && (
        <p className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-2 text-xs text-amber-200">
          The Privacy Policy is a template, not legal advice. Review it (and have it checked if needed) before the site goes live.
        </p>
      )}

      <section>
        <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400"><span className="text-brand-glow">1.</span> Look</h5>
        <LookForm assetId={assetId} data={data} onSaved={onUpdate} />
      </section>

      <section className="border-t border-white/5 pt-3">
        <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400"><span className="text-brand-glow">2.</span> Preview</h5>
        <div className="mt-2 flex flex-wrap gap-1" role="tablist" aria-label="Pages">
          {data.pages.map((p) => (
            <button key={p.index} role="tab" aria-selected={shown === p.index}
                    className={`rounded-md px-2 py-1 text-xs ${shown === p.index ? 'bg-brand-glow/20 text-white' : 'text-gray-400 hover:text-white'}`}
                    onClick={() => setShown(p.index)}>
              {p.title}
            </button>
          ))}
        </div>
        <div className="mt-2 overflow-hidden rounded-lg border border-white/10 bg-white">
          {preview.isLoading && <p className="p-4 text-xs text-gray-500">Loading the preview…</p>}
          {preview.isError && <p className="p-4 text-xs text-red-600">{apiErrorMessage(preview.error, 'Could not load the preview')}</p>}
          {preview.data && (
            <iframe title={`Website preview ${assetId}`} sandbox="" srcDoc={preview.data} className="h-[520px] w-full" />
          )}
        </div>
        <p className="mt-1 text-[11px] text-gray-500">The menu in the preview works too. GHL's form shows on the live page, not here.</p>
        <div className="mt-2 flex flex-wrap items-center gap-2">
          <button className="btn-ghost h-8 px-3 py-0 text-xs" disabled={download.isPending} onClick={() => download.mutate()}>
            {download.isPending ? 'Preparing…' : 'Download the website (.zip)'}
          </button>
          <span className="text-[11px] text-gray-500">One .html file per page, for any web host.</span>
        </div>
        {download.isError && <p className="mt-1 text-xs text-red-300">{apiErrorMessage(download.error, 'Could not download')}</p>}
      </section>

      <section className="border-t border-white/5 pt-3">
        <h5 className="text-xs font-semibold uppercase tracking-wide text-gray-400"><span className="text-brand-glow">3.</span> Paste into GHL</h5>
        <ol className="mt-2 list-decimal space-y-1 pl-5 text-xs text-gray-400">
          <li>In the customer's GHL sub-account, open <b>Sites → Websites</b> and create a website from a blank template.</li>
          <li>Add one page per row below, using the path shown (the menu links rely on these paths).</li>
          <li>On each page, add a full-width section with a <b>Custom code</b> element, then <b>Copy for GHL</b> and paste.</li>
          {data.formSrc && <li>In the form's settings in GHL, send people to <code>/thank-you</code> after they submit.</li>}
          <li>Publish the GHL website, then tick the page here and add its live link.</li>
        </ol>
        <ul className="mt-3 space-y-2">
          {data.pages.map((p) => <PageRow key={`${p.index}-${p.path}`} assetId={assetId} page={p} onSaved={onUpdate} />)}
        </ul>
      </section>
    </>
  )
}

const lookSchema = z.object({
  accent: z.string().regex(/^#[0-9a-fA-F]{6}$/, 'A colour like #4f46e5'),
  formMode: z.enum(['NONE', 'GHL', 'LINK']),
  formId: z.string(),
  formUrl: z.string().trim().max(2048, 'That link is too long'),
}).superRefine((v, ctx) => {
  if (v.formMode === 'GHL' && !v.formId) ctx.addIssue({ code: 'custom', path: ['formId'], message: 'Choose a form' })
  if (v.formMode === 'LINK' && !HTTPS.test(v.formUrl)) {
    ctx.addIssue({ code: 'custom', path: ['formUrl'], message: "Paste the form's full https:// link" })
  }
})
type LookValues = z.infer<typeof lookSchema>
const lookResolver: Resolver<LookValues> = async (values) => {
  const parsed = lookSchema.safeParse(values)
  return parsed.success ? { values: parsed.data, errors: {} } : { values: {}, errors: issues(parsed.error) }
}

function LookForm({ assetId, data, onSaved }: { assetId: number; data: WebsiteOptions; onSaved: (d: WebsiteOptions) => void }) {
  const { register, handleSubmit, watch, setValue, formState: { errors, isDirty }, reset } = useForm<LookValues>({
    resolver: lookResolver,
    defaultValues: {
      accent: data.accent,
      formMode: data.formUrl ? 'LINK' : data.formId ? 'GHL' : 'NONE',
      formId: data.formId ?? '',
      formUrl: data.formUrl ?? '',
    },
  })
  const save = useMutation({
    mutationFn: (v: LookValues) => saveWebsiteSettings(assetId, {
      accent: v.accent,
      formId: v.formMode === 'GHL' ? v.formId : null,
      formUrl: v.formMode === 'LINK' ? v.formUrl : null,
    }),
    onSuccess: (d, v) => { reset(v); onSaved(d) },
  })
  const w = watch()
  const id = (f: string) => `site-${f}-${assetId}`
  const chosenMissing = data.formId && !data.forms.some((f) => f.id === data.formId)

  return (
    <form className="mt-2 space-y-3" onSubmit={handleSubmit((v) => save.mutate(v))}>
      <div className="flex flex-wrap items-end gap-3">
        <div>
          <label className="label" htmlFor={id('accent')}>Accent colour</label>
          <div className="flex items-center gap-2">
            <input type="color" aria-label="Pick the accent colour" className="h-9 w-12 cursor-pointer rounded border border-white/10 bg-transparent"
                   value={/^#[0-9a-fA-F]{6}$/.test(w.accent) ? w.accent : '#4f46e5'}
                   onChange={(e) => setValue('accent', e.target.value, { shouldDirty: true })} />
            <input id={id('accent')} className="input h-9 w-28 text-sm" maxLength={7} {...register('accent')} />
          </div>
          {errors.accent && <p className="mt-1 text-xs text-red-300">{errors.accent.message}</p>}
        </div>
      </div>

      <fieldset className="space-y-2 rounded-lg border border-white/10 p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-gray-400">Form on the Contact page</legend>
        <label className="flex items-center gap-2 text-sm text-gray-200">
          <input type="radio" value="NONE" {...register('formMode')} /> No form: show the phone number and email
        </label>
        <label className="flex items-center gap-2 text-sm text-gray-200">
          <input type="radio" value="GHL" disabled={data.forms.length === 0 && !data.formId} {...register('formMode')} />
          A form from the customer's GHL{!data.live && <span className="text-xs text-gray-500"> (demo forms)</span>}
        </label>
        {w.formMode === 'GHL' && (
          <div className="pl-6">
            <select aria-label="GHL form" className="input h-9 py-0 text-sm" {...register('formId')}>
              <option value="">Choose a form…</option>
              {chosenMissing && <option value={data.formId!}>{data.formName ?? data.formId} (no longer listed)</option>}
              {data.forms.map((f) => <option key={f.id} value={f.id}>{f.name}</option>)}
            </select>
            {errors.formId && <p className="mt-1 text-xs text-red-300">{errors.formId.message}</p>}
          </div>
        )}
        {data.formsProblem && <p className="pl-6 text-xs text-amber-300">{data.formsProblem}. You can paste the form's link instead.</p>}
        <label className="flex items-center gap-2 text-sm text-gray-200">
          <input type="radio" value="LINK" {...register('formMode')} /> Paste the form's link
        </label>
        {w.formMode === 'LINK' && (
          <div className="pl-6">
            <input aria-label="Form link" className="input h-9 text-sm" placeholder="https://…/widget/form/…" {...register('formUrl')} />
            {errors.formUrl && <p className="mt-1 text-xs text-red-300">{errors.formUrl.message}</p>}
            <p className="mt-1 text-[11px] text-gray-500">In GHL: Sites → Forms → your form → Integrate → copy the link. Use this if the chosen form doesn't load on your domain.</p>
          </div>
        )}
        {data.formSrc && <p className="break-all text-[11px] text-gray-500">The form loads from {data.formSrc}</p>}
      </fieldset>

      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={save.isPending || !isDirty}>
          {save.isPending ? 'Saving…' : 'Save the look'}
        </button>
        {save.isError && <p role="alert" className="text-xs text-red-300">{apiErrorMessage(save.error, 'Could not save')}</p>}
      </div>
    </form>
  )
}

const linkSchema = z.object({
  liveUrl: z.string().trim().max(2048, 'That link is too long').refine((v) => v === '' || HTTPS.test(v), 'Enter the full https:// link'),
})
type LinkValues = z.infer<typeof linkSchema>
const linkResolver: Resolver<LinkValues> = async (values) => {
  const parsed = linkSchema.safeParse(values)
  return parsed.success ? { values: parsed.data, errors: {} } : { values: {}, errors: issues(parsed.error) }
}

function PageRow({ assetId, page, onSaved }: { assetId: number; page: WebsitePageInfo; onSaved: (d: WebsiteOptions) => void }) {
  const [copied, setCopied] = useState(false)
  const { register, handleSubmit, getValues, formState: { errors } } = useForm<LinkValues>({
    resolver: linkResolver,
    defaultValues: { liveUrl: page.liveUrl ?? '' },
  })
  const copy = useMutation({
    mutationFn: async () => navigator.clipboard.writeText(await websitePage(assetId, page.index, 'ghl')),
    onSuccess: () => setCopied(true),
  })
  const mark = useMutation({
    mutationFn: (v: { pasted: boolean; liveUrl: string }) => markWebsitePage(assetId, page.index, v.pasted, v.liveUrl || null),
    onSuccess: onSaved,
  })
  const linkOk = () => {
    const v = getValues('liveUrl').trim()
    return v === '' || HTTPS.test(v) ? v : null
  }

  return (
    <li className={`rounded-lg border p-2 ${page.pasted ? 'border-emerald-500/30 bg-emerald-500/5' : 'border-white/10'}`}>
      <div className="flex flex-wrap items-center gap-2">
        <label className="flex min-w-[10rem] flex-1 items-center gap-2 text-sm text-gray-200">
          <input type="checkbox" checked={page.pasted} disabled={mark.isPending}
                 onChange={(e) => { const l = linkOk(); if (l !== null) mark.mutate({ pasted: e.target.checked, liveUrl: l }) }} />
          <span className="font-medium">{page.title}</span>
          <code className="rounded bg-white/5 px-1.5 text-xs text-gray-300">{page.path}</code>
        </label>
        <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={copy.isPending}
                onClick={() => { setCopied(false); copy.mutate() }}>
          {copy.isPending ? 'Copying…' : copied ? 'Copied' : 'Copy for GHL'}
        </button>
      </div>
      <form className="mt-2 flex flex-wrap items-start gap-2 pl-6" onSubmit={handleSubmit((v) => mark.mutate({ pasted: true, liveUrl: v.liveUrl }))}>
        <div className="min-w-[12rem] flex-1">
          <label className="sr-only" htmlFor={`site-link-${assetId}-${page.index}`}>Live link of {page.title}</label>
          <input id={`site-link-${assetId}-${page.index}`} className="input h-8 text-xs" placeholder="https://… (the live page, optional)"
                 {...register('liveUrl')} />
          {errors.liveUrl && <p className="mt-1 text-xs text-red-300">{errors.liveUrl.message}</p>}
        </div>
        <button type="submit" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={mark.isPending}>
          {page.pasted ? 'Save link' : 'Pasted, save'}
        </button>
        {page.liveUrl && (
          <a className="self-center text-xs text-brand-glow underline" href={page.liveUrl} target="_blank" rel="noreferrer noopener">Open</a>
        )}
      </form>
      {copy.isError && <p className="mt-1 pl-6 text-xs text-red-300">{apiErrorMessage(copy.error, 'Could not copy')}</p>}
      {mark.isError && <p role="alert" className="mt-1 pl-6 text-xs text-red-300">{apiErrorMessage(mark.error, 'Could not save')}</p>}
    </li>
  )
}
