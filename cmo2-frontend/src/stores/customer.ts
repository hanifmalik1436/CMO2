import { create } from 'zustand'
import { persist } from 'zustand/middleware'

interface CustomerState {
  /** The customer last worked on, so moving between pages doesn't fall back to another one. */
  lastCompanyId: number | null
  remember: (companyId: number) => void
}

export const useLastCustomer = create<CustomerState>()(
  persist(
    (set) => ({ lastCompanyId: null, remember: (companyId) => set({ lastCompanyId: companyId }) }),
    { name: 'cmo2.lastCustomer' },
  ),
)
