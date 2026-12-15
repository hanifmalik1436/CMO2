import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import RequireRole from '../../app/guards/RequireRole'
import { GlassCard } from '../../components/ui/GlassCard'
import { apiErrorMessage } from '../../lib/api'
import { saveCustomerAvatar } from './customersApi'
import type { CustomerProfile } from '../../lib/types'

const MAX_AVATAR = 25_000

/** Who this business sells to: saved from the Avatar Lab or written here. Every AI call for the customer gets it. */
export function AvatarCard({ profile }: { profile: CustomerProfile }) {
  const qc = useQueryClient()
  const saved = profile.avatar ?? ''
  const [text, setText] = useState(saved)
  useEffect(() => setText(saved), [saved])
  const save = useMutation({
    mutationFn: () => saveCustomerAvatar(profile.companyId, text),
    onSuccess: (p) => {
      setText(p.avatar ?? '')
      qc.setQueryData(['customers', profile.companyId, 'profile'], p)
      qc.invalidateQueries({ queryKey: ['customers', profile.companyId, 'identity'] })
      qc.invalidateQueries({ queryKey: ['avatar-runs', profile.companyId] })
      qc.invalidateQueries({ queryKey: ['avatar-run'] })
    },
  })
  const dirty = text !== saved

  return (
    <GlassCard>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h3 className="font-semibold text-white">Avatar</h3>
        <Link to={`/avatar-lab?companyId=${profile.companyId}`} className="text-xs text-brand-glow hover:text-white">Open Avatar Lab →</Link>
      </div>
      <p className="mt-1 text-xs text-gray-400">
        Who this business sells to. Posts, plans and strategist answers for this customer use it.
        {profile.avatar && profile.avatarUpdatedAt && ` Saved ${new Date(profile.avatarUpdatedAt).toLocaleString()}.`}
      </p>
      <RequireRole
        allow={['OWNER', 'ADMIN']}
        fallback={saved
          ? <pre className="mt-4 max-h-[320px] overflow-auto whitespace-pre-wrap rounded-lg bg-black/30 p-3 text-xs text-gray-300">{saved}</pre>
          : <p className="mt-4 text-sm text-gray-400">No avatar saved yet.</p>}
      >
        <textarea className="input mt-4 min-h-[220px] text-xs" aria-label="Customer avatar" maxLength={MAX_AVATAR} value={text}
                  placeholder="Create one in the Avatar Lab, or paste one here" onChange={(e) => setText(e.target.value)} />
        <div className="mt-2 flex flex-wrap items-center gap-3">
          <button type="button" className="btn-primary" disabled={!dirty || save.isPending} onClick={() => save.mutate()}>
            {save.isPending ? 'Saving…' : 'Save avatar'}
          </button>
          {save.isSuccess && !dirty && <span className="text-sm text-emerald-300">Saved</span>}
          {save.isError && <span role="alert" className="text-sm text-red-300">{apiErrorMessage(save.error, 'Could not save the avatar')}</span>}
          <span className="ml-auto text-[11px] tabular-nums text-gray-500">{text.length.toLocaleString()} / {MAX_AVATAR.toLocaleString()}</span>
        </div>
      </RequireRole>
    </GlassCard>
  )
}
