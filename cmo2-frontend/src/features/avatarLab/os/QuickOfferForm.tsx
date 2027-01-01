import { useForm, type Resolver } from 'react-hook-form'
import { z } from 'zod'

// The labels the drafted offer uses too, so the AI reads both the same way. Fits OfferRequest's 10,000 characters.
const schema = z.object({
  what: z.string().trim().min(3, 'Say what the business sells').max(500),
  who: z.string().trim().max(300),
  price: z.string().trim().max(200),
  included: z.string().trim().max(1000),
  guarantee: z.string().trim().max(300),
})

type FormValues = z.infer<typeof schema>

const zodResolver: Resolver<FormValues> = async (values) => {
  const parsed = schema.safeParse(values)
  if (parsed.success) return { values: parsed.data, errors: {} }
  const errors: Record<string, { type: string; message: string }> = {}
  for (const issue of parsed.error.issues) {
    const k = String(issue.path[0])
    errors[k] ??= { type: issue.code, message: issue.message }
  }
  return { values: {}, errors: errors as never }
}

const FIELDS: { name: keyof FormValues; label: string; placeholder: string; long?: boolean }[] = [
  { name: 'what', label: 'What you sell', placeholder: 'e.g. Property tax protests and payment plans for Texas homeowners' },
  { name: 'who', label: "Who it's for", placeholder: 'e.g. Homeowners behind on property taxes' },
  { name: 'price', label: 'Price', placeholder: 'e.g. 25% of the savings, or "varies"' },
  { name: 'included', label: "What's included", placeholder: 'e.g. Free review, filing, hearing, payment plan', long: true },
  { name: 'guarantee', label: 'Guarantee', placeholder: 'e.g. No savings, no fee' },
]

const line = (label: string, value: string) => `${label}: ${value.trim() || '(to confirm)'}`

/** The core offer in plain words, as the drafted one is laid out; blanks become "(to confirm)". */
export function quickOfferText(v: FormValues): string {
  return [
    line('What it is', v.what),
    line("Who it's for", v.who),
    line('Price', v.price),
    line("What's included", v.included),
    line('Guarantee', v.guarantee),
    line('Proof', ''),
  ].join('\n')
}

/** A short form for when the website can't be read: one line each, about 30 seconds, saved as the core offer. */
export function QuickOfferForm({ saving, onSave, onCancel }: { saving: boolean; onSave: (text: string) => void; onCancel: () => void }) {
  const { register, handleSubmit, formState: { errors } } = useForm<FormValues>({
    resolver: zodResolver,
    defaultValues: { what: '', who: '', price: '', included: '', guarantee: '' },
  })
  return (
    <form className="mt-3 space-y-3 rounded-xl border border-white/10 p-3" aria-label="Quick offer"
          onSubmit={handleSubmit((v) => onSave(quickOfferText(v)))}>
      <p className="text-xs text-gray-300">
        Quick offer: one line each. Leave a line empty if you don't know it yet; it's saved as "(to confirm)" and you can fill it in later.
      </p>
      <div className="grid gap-3 sm:grid-cols-2">
        {FIELDS.map((f) => (
          <label key={f.name} className={`block text-xs text-gray-400 ${f.long ? 'sm:col-span-2' : ''}`}>
            {f.label}{f.name === 'what' && <span className="text-amber-300"> *</span>}
            <input id={`quick-${f.name}`} className="input mt-1" placeholder={f.placeholder} {...register(f.name)} />
            {errors[f.name]?.message && <span className="mt-1 block text-amber-300">{errors[f.name]?.message}</span>}
          </label>
        ))}
      </div>
      <div className="flex flex-wrap items-center gap-3">
        <button type="submit" className="btn-primary h-9" disabled={saving}>{saving ? 'Saving…' : 'Save offer'}</button>
        <button type="button" className="btn-ghost h-9" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  )
}
