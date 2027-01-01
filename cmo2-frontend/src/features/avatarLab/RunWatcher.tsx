import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { getAvatarRun } from './avatarLabApi'

const KEY = 'cmo2.avatarWatch'
const EVENT = 'cmo2-avatar-watch'
const POLL_MS = 10_000
const TOAST_MS = 15_000
const MARK = '✓ '

interface Watched { id: number; companyId: number; title: string }
interface Toast { id: number; companyId: number; text: string; ok: boolean }

function read(): Watched[] {
  try {
    const v = JSON.parse(sessionStorage.getItem(KEY) ?? '[]')
    return Array.isArray(v) ? v : []
  } catch {
    return []
  }
}

function write(list: Watched[]) {
  sessionStorage.setItem(KEY, JSON.stringify(list))
  window.dispatchEvent(new Event(EVENT))
}

/** Remembers an attempt started in this browser tab, so {@link RunWatcher} says when it's done, on any page. */
export function watchRun(run: { id: number; title: string }, companyId: number) {
  write([...read().filter((w) => w.id !== run.id), { id: run.id, companyId, title: run.title }])
}

/**
 * Mounted once in the app shell: checks the attempts started in this tab every 10 seconds while any is being written,
 * then shows a quiet toast and puts a ✓ in the tab title until the tab is looked at again.
 */
export function RunWatcher() {
  const [watched, setWatched] = useState<Watched[]>(read)
  const [toasts, setToasts] = useState<Toast[]>([])

  useEffect(() => {
    const sync = () => setWatched(read())
    window.addEventListener(EVENT, sync)
    return () => window.removeEventListener(EVENT, sync)
  }, [])

  useEffect(() => {
    if (watched.length === 0) return
    let stopped = false
    const check = async () => {
      for (const w of read()) {
        try {
          const d = await getAvatarRun(w.id)
          if (stopped || d.run.status === 'RUNNING') continue
          write(read().filter((x) => x.id !== w.id))
          const name = d.run.name ?? d.run.title
          const ok = d.run.status === 'READY'
          setToasts((t) => [...t, { id: w.id, companyId: w.companyId, ok, text: ok ? `${name} is ready` : `"${d.run.title}" stopped` }])
          if (!document.hasFocus() && !document.title.startsWith(MARK)) document.title = MARK + document.title
        } catch {
          // Deleted, or no longer reachable: stop watching it.
          write(read().filter((x) => x.id !== w.id))
        }
      }
    }
    const timer = setInterval(check, POLL_MS)
    return () => { stopped = true; clearInterval(timer) }
  }, [watched.length])

  useEffect(() => {
    const clear = () => { if (document.title.startsWith(MARK)) document.title = document.title.slice(MARK.length) }
    window.addEventListener('focus', clear)
    return () => window.removeEventListener('focus', clear)
  }, [])

  useEffect(() => {
    if (toasts.length === 0) return
    const t = setTimeout(() => setToasts((all) => all.slice(1)), TOAST_MS)
    return () => clearTimeout(t)
  }, [toasts])

  if (toasts.length === 0) return null
  return (
    <div className="fixed bottom-4 right-4 z-50 flex w-[min(22rem,calc(100vw-2rem))] flex-col gap-2" role="status" aria-live="polite">
      {toasts.map((t) => (
        <div key={t.id} className="lab-in flex items-center gap-3 rounded-xl border border-white/10 bg-ink/95 p-3 text-sm shadow-glass backdrop-blur">
          <span className={`grid h-7 w-7 shrink-0 place-items-center rounded-full ${t.ok ? 'bg-emerald-500/20 text-emerald-300' : 'bg-amber-500/20 text-amber-200'}`}>
            {t.ok ? '✓' : '!'}
          </span>
          <span className="min-w-0 flex-1 truncate text-gray-100">{t.text}</span>
          <Link to={`/avatar-lab?companyId=${t.companyId}&run=${t.id}`} className="text-brand-glow hover:text-white"
                onClick={() => setToasts((all) => all.filter((x) => x.id !== t.id))}>
            Open
          </Link>
          <button type="button" aria-label="Dismiss" className="text-gray-500 hover:text-white"
                  onClick={() => setToasts((all) => all.filter((x) => x.id !== t.id))}>×</button>
        </div>
      ))}
    </div>
  )
}
