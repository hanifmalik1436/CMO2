import { useRef, useState } from 'react'
import { useMutation } from '@tanstack/react-query'
import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'
import { apiErrorMessage } from '../../../lib/api'
import { Icon } from '../../studio/icons'
import { readOsFile, startOsStep } from './osApi'
import { STEP_FIELDS } from './steps'
import type { AvatarOsStepKey, AvatarOsWorkDetail } from '../../../lib/types'

/** An idea or story picked from an earlier run's list. */
export interface Picked { fromWorkId: number; itemIndex: number; title: string }

const url = z.string().trim().regex(/^https?:\/\/\S+$/i, 'Use a web address starting with http:// or https://').max(2048)

// Mirrors StartRequest's Bean Validation on the backend.
const schema = z.object({
  title: z.string().trim().max(200),
  notes: z.string().max(10_000),
  idea: z.string().max(4_000),
  source: z.string().max(60_000),
  link1: z.union([z.literal(''), url]),
  link2: z.union([z.literal(''), url]),
  link3: z.union([z.literal(''), url]),
})
type FormValues = z.infer<typeof schema>

const zodResolver: Resolver<FormValues> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) errors[String(issue.path[0])] ??= { type: issue.code, message: issue.message }
  return { values: {}, errors }
}

const EMPTY: FormValues = { title: '', notes: '', idea: '', source: '', link1: '', link2: '', link3: '' }

export function StartPanel({ companyId, step, picked, onClearPicked, onStarted, avatarRunId }: {
  companyId: number
  /** A saved avatar other than the primary one to build on. */
  avatarRunId?: number
  step: AvatarOsStepKey
  picked: Picked | null
  onClearPicked: () => void
  onStarted: (d: AvatarOsWorkDetail) => void
}) {
  const f = STEP_FIELDS[step]
  const { register, handleSubmit, setValue, setError, formState: { errors } } = useForm<FormValues>({ resolver: zodResolver, defaultValues: EMPTY })
  const [error, setErrorText] = useState<string | null>(null)
  const [fileNote, setFileNote] = useState<string | null>(null)
  const fileInput = useRef<HTMLInputElement>(null)

  const start = useMutation({
    mutationFn: (v: FormValues) => startOsStep(companyId, step, {
      title: v.title.trim() || undefined,
      notes: v.notes.trim() || undefined,
      idea: picked ? undefined : v.idea.trim() || undefined,
      source: v.source.trim() || undefined,
      links: [v.link1, v.link2, v.link3].map((l) => l.trim()).filter(Boolean),
      fromWorkId: picked?.fromWorkId,
      itemIndex: picked?.itemIndex,
      avatarRunId,
    }),
    onSuccess: onStarted,
    onError: (err) => setErrorText(apiErrorMessage(err, 'Could not start this step')),
  })
  const read = useMutation({
    mutationFn: (file: File) => readOsFile(companyId, file),
    onSuccess: (r) => {
      setValue('source', r.text, { shouldDirty: true })
      setFileNote(r.note ?? `Read "${r.title}" — check the text below.`)
    },
    onError: (err) => setFileNote(apiErrorMessage(err, 'Could not read that file')),
  })

  const submit = handleSubmit((v) => {
    setErrorText(null)
    const links = [v.link1, v.link2, v.link3].filter((l) => l.trim())
    if (f.linksRequired && links.length === 0) return setError('link1', { message: 'Add at least one web page' })
    if (step === 'LEAD_MAGNET' && !picked && !v.idea.trim()) return setError('idea', { message: 'Pick an idea above or describe your own' })
    if (step === 'STORY_TIME' && !picked && !v.source.trim()) return setError('source', { message: 'Paste or upload a story, or pick one from the story bank' })
    start.mutate(v)
  })

  return (
    <form onSubmit={submit} className="space-y-3 rounded-xl border border-white/10 bg-black/20 p-4" noValidate>
      {picked && (
        <div className="flex items-start justify-between gap-2 rounded-lg border border-brand-glow/40 bg-brand/10 px-3 py-2 text-sm">
          <span><span className="text-xs text-gray-400">{step === 'LEAD_MAGNET' ? 'Idea' : 'Story'}:</span> <span className="text-white">{picked.title}</span></span>
          <button type="button" className="text-xs text-gray-400 hover:text-white" onClick={onClearPicked}>Clear</button>
        </div>
      )}
      {f.idea && !picked && (
        <Field label="Your own idea" error={errors.idea?.message}>
          <textarea className="input min-h-[70px]" placeholder="e.g. A 7-day home workout checklist for busy parents" {...register('idea')} />
        </Field>
      )}
      {f.links && (
        <Field label={f.links} error={errors.link1?.message ?? errors.link2?.message ?? errors.link3?.message}>
          <div className="space-y-2">
            {(['link1', 'link2', 'link3'] as const).map((k) => (
              <input key={k} className="input" type="url" placeholder="https://…" aria-label={`${f.links} ${k.slice(-1)}`} {...register(k)} />
            ))}
          </div>
        </Field>
      )}
      {f.source && (
        <Field label={f.source} error={errors.source?.message}>
          <textarea className="input min-h-[110px]" {...register('source')} />
          {f.file && (
            <div className="mt-2 flex flex-wrap items-center gap-2">
              <input ref={fileInput} type="file" className="hidden" accept=".txt,.md,.pdf,.docx,audio/*"
                     onChange={(e) => { const file = e.target.files?.[0]; if (file) read.mutate(file); e.target.value = '' }} />
              <button type="button" className="btn-ghost h-8 px-3 py-0 text-xs" disabled={read.isPending} onClick={() => fileInput.current?.click()}>
                <Icon name="upload" /> {read.isPending ? 'Reading…' : 'Upload a file or recording'}
              </button>
              {fileNote && <span className="text-xs text-gray-400">{fileNote}</span>}
            </div>
          )}
        </Field>
      )}
      {f.notes && (
        <Field label={f.notes} error={errors.notes?.message}>
          <textarea className="input min-h-[60px]" {...register('notes')} />
        </Field>
      )}
      <Field label="Name (optional)" error={errors.title?.message}>
        <input className="input" maxLength={200} {...register('title')} />
      </Field>
      {error && <p role="alert" className="text-sm text-red-300">{error}</p>}
      <button type="submit" className="btn-primary" disabled={start.isPending || read.isPending}>
        <Icon name="sparkles" /> {start.isPending ? 'Starting…' : step === 'STORY_MINER' ? 'Start the interview' : 'Write it'}
      </button>
    </form>
  )
}

function Field({ label, error, children }: { label: string; error?: string; children: React.ReactNode }) {
  return (
    <label className="block">
      <span className="mb-1 block text-xs text-gray-400">{label}</span>
      {children}
      {error && <span role="alert" className="mt-1 block text-xs text-red-300">{error}</span>}
    </label>
  )
}
