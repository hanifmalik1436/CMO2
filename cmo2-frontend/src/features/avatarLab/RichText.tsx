import type { ReactNode } from 'react'

/** The light Markdown the Avatar Lab asks for: headings, bullets and **bold**. Everything else is plain text. */
export function RichText({ text }: { text: string }) {
  const out: ReactNode[] = []
  let bullets: string[] = []
  const flush = () => {
    if (bullets.length === 0) return
    out.push(
      <ul key={`l${out.length}`} className="my-2 space-y-1.5">
        {bullets.map((b, i) => (
          <li key={i} className="flex gap-2.5">
            <span className="mt-2 h-1.5 w-1.5 shrink-0 rounded-full bg-brand-glow" />
            <span className="min-w-0">{inline(b)}</span>
          </li>
        ))}
      </ul>,
    )
    bullets = []
  }
  text.split('\n').forEach((raw) => {
    const line = raw.trim()
    const bullet = /^[-*•]\s+(.*)$/.exec(line)
    if (bullet) {
      bullets.push(bullet[1])
      return
    }
    flush()
    const heading = /^#{1,6}\s+(.*)$/.exec(line)
    if (heading) out.push(<h4 key={out.length} className="mb-1 mt-5 text-sm font-semibold text-white first:mt-0">{inline(heading[1])}</h4>)
    else if (line) out.push(<p key={out.length} className="my-2">{inline(line)}</p>)
  })
  flush()
  return <div className="break-words text-sm leading-relaxed text-gray-300">{out}</div>
}

function inline(s: string): ReactNode[] {
  return s.split(/(\*\*[^*]+\*\*)/g).map((part, i) =>
    part.startsWith('**') && part.endsWith('**') && part.length > 4
      ? <strong key={i} className="font-semibold text-gray-100">{part.slice(2, -2)}</strong>
      : part)
}
