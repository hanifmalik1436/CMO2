import { useRef } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../app/guards/RequireRole'
import { GlassCard } from '../../components/ui/GlassCard'
import { apiErrorMessage } from '../../lib/api'
import type { CustomerProfile } from '../../lib/types'
import { removeCustomerLogo, uploadCustomerLogo } from './customersApi'

/** The customer's logo, stored in their GHL media; landing pages, emails and blog posts use it. */
export function LogoCard({ profile }: { profile: CustomerProfile }) {
  const qc = useQueryClient()
  const input = useRef<HTMLInputElement>(null)
  const done = (p: CustomerProfile) => {
    qc.setQueryData(['customers', profile.companyId, 'profile'], p)
    qc.invalidateQueries({ queryKey: ['approvals'] })
  }
  const upload = useMutation({ mutationFn: (f: File) => uploadCustomerLogo(profile.companyId, f), onSuccess: done })
  const remove = useMutation({ mutationFn: () => removeCustomerLogo(profile.companyId), onSuccess: done })
  const busy = upload.isPending || remove.isPending

  return (
    <GlassCard>
      <h3 className="font-semibold text-white">Logo</h3>
      <p className="mt-1 text-xs text-gray-400">
        Shown at the top of this customer's landing pages and emails, and used as a blog post's image when there's no other.
        It's stored in their GoHighLevel media.
      </p>
      <div className="mt-4 flex flex-wrap items-center gap-4">
        {profile.logoUrl ? (
          <img src={profile.logoUrl} alt={`${profile.name} logo`}
               className="h-16 max-w-[200px] rounded border border-white/10 bg-white object-contain p-1" />
        ) : (
          <div className="flex h-16 w-32 items-center justify-center rounded border border-dashed border-white/20 text-xs text-gray-500">
            No logo yet
          </div>
        )}
        <RequireRole allow={['OWNER', 'ADMIN']}>
          <input ref={input} type="file" accept="image/png,image/jpeg,image/webp" className="hidden"
                 onChange={(e) => {
                   const f = e.target.files?.[0]
                   e.target.value = ''
                   if (f) upload.mutate(f)
                 }} />
          <div className="flex flex-wrap items-center gap-2">
            <button type="button" className="btn-primary" disabled={busy} onClick={() => input.current?.click()}>
              {upload.isPending ? 'Uploading…' : profile.logoUrl ? 'Replace logo' : 'Upload logo'}
            </button>
            {profile.logoUrl && (
              <button type="button" className="btn-ghost" disabled={busy} onClick={() => remove.mutate()}>
                {remove.isPending ? 'Removing…' : 'Remove'}
              </button>
            )}
          </div>
        </RequireRole>
      </div>
      <p className="mt-2 text-[11px] text-gray-500">PNG, JPEG or WebP, at most 2 MB.{profile.logoName && ` Current: ${profile.logoName}.`}</p>
      {upload.isError && <p role="alert" className="mt-2 text-sm text-red-300">{apiErrorMessage(upload.error, 'Could not upload the logo')}</p>}
      {remove.isError && <p role="alert" className="mt-2 text-sm text-red-300">{apiErrorMessage(remove.error, 'Could not remove the logo')}</p>}
    </GlassCard>
  )
}
