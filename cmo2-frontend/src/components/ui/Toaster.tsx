import { useEffect, useState } from 'react'

const EVENT = 'cmo2-toast'
const TOAST_MS = 10_000

type Tone = 'info' | 'warn' | 'ok'
interface Toast { id: number; text: string; tone: Tone }

let nextId = 1

/** Shows a quiet, sound-free message in the corner of any page, for about ten seconds. */
export function toast(text: string, tone: Tone = 'info') {
  window.dispatchEvent(new CustomEvent<Toast>(EVENT, { detail: { id: nextId++, text, tone } }))
}

/** Mounted once in the app shell. */
export function Toaster() {
  const [toasts, setToasts] = useState<Toast[]>([])

  useEffect(() => {
    const add = (e: Event) => setToasts((all) => [...all, (e as CustomEvent<Toast>).detail].slice(-3))
    window.addEventListener(EVENT, add)
    return () => window.removeEventListener(EVENT, add)
  }, [])

  useEffect(() => {
    if (toasts.length === 0) return
    const t = setTimeout(() => setToasts((all) => all.slice(1)), TOAST_MS)
    return () => clearTimeout(t)
  }, [toasts])

  if (toasts.length === 0) return null
  return (
    <div className="fixed right-4 top-20 z-50 flex w-[min(26rem,calc(100vw-2rem))] flex-col gap-2" role="status" aria-live="polite">
      {toasts.map((t) => (
        <div key={t.id} className="lab-in flex items-start gap-3 rounded-xl border border-white/10 bg-ink/95 p-3 text-sm shadow-glass backdrop-blur">
          <span className={`grid h-7 w-7 shrink-0 place-items-center rounded-full ${t.tone === 'ok' ? 'bg-emerald-500/20 text-emerald-300' : t.tone === 'warn' ? 'bg-amber-500/20 text-amber-200' : 'bg-white/10 text-gray-200'}`}>
            {t.tone === 'ok' ? '✓' : t.tone === 'warn' ? '!' : 'i'}
          </span>
          <span className="min-w-0 flex-1 text-gray-100">{t.text}</span>
          <button type="button" aria-label="Dismiss" className="text-gray-500 hover:text-white"
                  onClick={() => setToasts((all) => all.filter((x) => x.id !== t.id))}>×</button>
        </div>
      ))}
    </div>
  )
}
