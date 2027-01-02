import type { ReactNode } from 'react'

type Item = { text: string; children: Item[]; label: boolean }

/**
 * The light Markdown the Avatar Lab asks for: headings, bullets and **bold**. Everything else is plain text.
 * Bullets indented by two or more spaces (or a tab) nest under the bullet above. A bullet that is only a bold label
 * ending in ":" ("- **Preferred method:**") holds the bullets after it, up to the next label, heading or blank line.
 * With {@code collapsible}, each '#' heading folds its part away and gets an id ({@code idPrefix} + its number) to
 * scroll to.
 */
export function RichText({ text, collapsible = false, idPrefix }: { text: string; collapsible?: boolean; idPrefix?: string }) {
  const blocks: { heading?: string; nodes: ReactNode[] }[] = [{ nodes: [] }]
  let items: Item[] = []
  let label: Item | null = null
  const stack: { indent: number; item: Item }[] = []
  const current = () => blocks[blocks.length - 1].nodes

  const flush = () => {
    if (items.length > 0) current().push(<List key={`l${current().length}`} items={items} />)
    items = []
    label = null
    stack.length = 0
  }

  text.split('\n').forEach((raw) => {
    const expanded = raw.replace(/\t/g, '  ')
    const indent = expanded.length - expanded.trimStart().length
    const line = expanded.trim()
    const bullet = /^[-*•]\s+(.*)$/.exec(line)
    if (bullet) {
      const body = bullet[1]
      const item: Item = { text: body, children: [], label: /^\*\*[^*]+:\*\*$/.test(body.trim()) || /^\*\*[^*]+\*\*:$/.test(body.trim()) }
      while (stack.length > 0 && stack[stack.length - 1].indent >= indent) stack.pop()
      if (stack.length > 0) {
        stack[stack.length - 1].item.children.push(item)
      } else if (item.label) {
        items.push(item)
        label = item
      } else if (label && indent === 0) {
        label.children.push(item)
      } else {
        items.push(item)
      }
      stack.push({ indent, item })
      return
    }
    flush()
    const heading = /^#{1,6}\s+(.*)$/.exec(line)
    if (heading) {
      if (collapsible) blocks.push({ heading: heading[1], nodes: [] })
      else current().push(<h4 key={current().length} className="mb-1 mt-5 text-sm font-semibold text-white first:mt-0">{inline(heading[1])}</h4>)
    } else if (line) {
      current().push(<p key={current().length} className="my-2">{inline(line)}</p>)
    }
  })
  flush()

  return (
    <div className="break-words text-sm leading-relaxed text-gray-300">
      {blocks.map((b, i) =>
        b.heading === undefined ? (
          <div key={i}>{b.nodes}</div>
        ) : (
          <details key={i} open id={idPrefix ? `${idPrefix}${i}` : undefined} className="group mt-4 scroll-mt-4 first:mt-0">
            <summary className="flex cursor-pointer list-none items-center gap-2 text-sm font-semibold text-white [&::-webkit-details-marker]:hidden">
              <span className="text-[10px] text-gray-500 transition group-open:rotate-90">▶</span>
              {inline(b.heading)}
            </summary>
            <div className="pl-4">{b.nodes}</div>
          </details>
        ),
      )}
    </div>
  )
}

/** The '#' headings of {@code text}, in order, numbered the way {@link RichText} numbers its parts (from 1). */
export function headings(text: string): string[] {
  return text.split('\n').map((l) => /^#{1,6}\s+(.*)$/.exec(l.trim())?.[1]).filter((h): h is string => !!h)
}

function List({ items, nested = false }: { items: Item[]; nested?: boolean }) {
  return (
    <ul className={nested ? 'mt-1.5 space-y-1 pl-4' : 'my-2 space-y-1.5'}>
      {items.map((it, i) =>
        it.label ? (
          <li key={i} className={i > 0 ? 'pt-1.5' : ''}>
            <div className="text-xs font-semibold uppercase tracking-wide text-gray-400">{it.text.replace(/\*\*/g, '').replace(/:$/, '')}</div>
            {it.children.length > 0 && <List items={it.children} nested />}
          </li>
        ) : (
          <li key={i}>
            <div className="flex gap-2.5">
              <span className={`mt-2 shrink-0 rounded-full ${nested ? 'h-1 w-1 bg-gray-500' : 'h-1.5 w-1.5 bg-brand-glow'}`} />
              <span className="min-w-0">{inline(it.text)}</span>
            </div>
            {it.children.length > 0 && <List items={it.children} nested />}
          </li>
        ),
      )}
    </ul>
  )
}

function inline(s: string): ReactNode[] {
  return s.split(/(\*\*[^*]+\*\*)/g).map((part, i) =>
    part.startsWith('**') && part.endsWith('**') && part.length > 4
      ? <strong key={i} className="font-semibold text-gray-100">{part.slice(2, -2)}</strong>
      : part)
}
