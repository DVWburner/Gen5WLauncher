import type { LayoutNode, Theme } from '../../shared/model.ts'

export type Rect = { x: number; y: number; w: number; h: number }
export type Box = Rect & { node: LayoutNode; parent?: Box; inner: Rect; hidden: boolean; indicator?: boolean }
export const clamp = (n: number, min: number, max: number) => Math.max(min, Math.min(max, n))
export function inset(p?: number | number[]) {
  const [l = 0, t = l, r = l, b = t] = typeof p === 'number' ? [p] : (p ?? [])
  return [l, t, r, b]
}
export function stripHeight(n: LayoutNode) {
  const s = n.indicator
  return s?.mode === 'dots'
    ? Math.max(22, (s.dotHeightPx ?? 10) + 14)
    : Math.max(32, (s?.textSizePx ?? 13) * 1.45 + (s?.padYPx ?? 4) * 2 + 12)
}
function intrinsic(n: LayoutNode, row: boolean) {
  const kind = n.kind ?? ''
  if (row)
    return ({ clock: 210, telemetry_badge: 130, progress_bar: 220 } as Record<string, number>)[kind] ?? 180
  if (kind === 'page_indicator') return stripHeight(n)
  if (kind === 'divider') return 2
  if (kind === 'progress_bar') return 22
  return ['label', 'text', 'sensor'].includes(kind) ? 54 : 80
}
export function freeformBounds(box: Box) {
  const [l, t] = inset(box.node.marginPx)
  return [box.x - (box.parent?.inner.x ?? 0) - l, box.y - (box.parent?.inner.y ?? 0) - t, box.w, box.h]
}
export function adjustBounds(box: Box, dx: number, dy: number, resize: boolean) {
  const [x, y, w, h] = freeformBounds(box)
  const [l, t, r, b] = inset(box.node.marginPx)
  const inner = box.parent!.inner
  return (
    resize
      ? [x, y, Math.max(20, w + dx), Math.max(20, h + dy)]
      : [clamp(x + dx, 0, inner.w - w - l - r), clamp(y + dy, 0, inner.h - h - t - b), w, h]
  ).map(Math.round)
}
export function layout(
  theme: Theme,
  pages: Record<string, number>,
  isVisible: (node: LayoutNode) => boolean,
  selected: string,
) {
  const boxes: Box[] = []
  const path = new Set<LayoutNode>()
  function mark(n: LayoutNode): boolean {
    if (n.id !== selected && !n.children?.some(mark)) return false
    path.add(n)
    return true
  }
  if (selected) mark(theme.root)
  function place(node: LayoutNode, rect: Rect, parent?: Box) {
    const hidden = !!parent && (parent.hidden || !isVisible(node))
    if (hidden && !path.has(node)) return
    const [l, t, r, b] = inset(node.paddingPx ?? node.style?.paddingPx)
    const x = rect.x + l,
      y = rect.y + t,
      w = Math.max(1, rect.w - l - r),
      h = Math.max(1, rect.h - t - b)
    const box: Box = { node, parent, ...rect, inner: { x, y, w, h }, hidden }
    boxes.push(box)
    if (!node.children?.length) return
    const gap = node.gapPx ?? 16
    if (node.layout === 'pager') {
      const index = clamp(pages[node.id] || 0, 0, node.children.length - 1)
      const dots =
        node.showDots !== false &&
        !['none', 'hidden', 'off'].includes(node.indicator?.mode ?? '') &&
        node.children.filter((c) => c.swipeEnabled !== false).length > 1
      const height = dots ? stripHeight(node) : 0
      place(node.children[index] ?? node.children[0], { x, y, w, h: Math.max(1, h - height) }, box)
      if (dots) boxes.push({ ...box, x, y: y + h - height, w, h: height, indicator: true })
      return
    }
    if (node.layout === 'freeform') {
      let top = 20
      for (const child of node.children) {
        const [ml, mt] = inset(child.marginPx)
        const [cx = 40, cy = top, cw = child.width || Math.min(360, w - 40), ch = child.height || 140] =
          child.bounds ?? []
        if (!child.bounds) top += 160
        place(child, { x: x + cx + ml, y: y + cy + mt, w: Math.max(20, cw), h: Math.max(20, ch) }, box)
      }
      return
    }
    const items = node.children.filter((c) => c.hideMode !== 'collapse' || isVisible(c) || path.has(c))
    if (node.layout === 'grid') {
      const cols = clamp(node.columns ?? 3, 1, 256),
        rows = clamp(node.rows ?? 2, 1, 256)
      const cellW = Math.max(10, (w - gap * (cols - 1)) / cols),
        cellH = Math.max(10, (h - gap * (rows - 1)) / rows)
      const used = new Set<number>()
      let cursor = 0
      for (const child of items) {
        const cs = clamp(child.colSpan ?? 1, 1, cols),
          rs = clamp(child.rowSpan ?? 1, 1, rows)
        while (used.has(cursor)) cursor++
        let row = Math.min(rows - 1, Math.floor(cursor / cols)),
          col = cursor % cols
        if (col + cs > cols) {
          col = 0
          row = Math.min(rows - 1, row + 1)
        }
        for (let j = row; j < Math.min(rows, row + rs); j++)
          for (let i = col; i < col + cs; i++) used.add(j * cols + i)
        cursor = row * cols + col + cs
        const [ml, mt, mr, mb] = inset(child.marginPx)
        const width = Math.max(8, cellW * cs + gap * (cs - 1) - ml - mr),
          height = Math.max(8, cellH * rs + gap * (rs - 1) - mt - mb)
        place(
          child,
          {
            x: x + col * (cellW + gap) + ml,
            y: y + row * (cellH + gap) + mt,
            w: Math.min(width, child.width || width),
            h: Math.min(height, child.height || height),
          },
          box,
        )
      }
      return
    }
    const row = node.layout === 'flex_row'
    let remaining = (row ? w : h) - gap * (items.length - 1),
      total = 0,
      autoSize = 0
    const children = items.map((child) => {
      const [ml, mt, mr, mb] = inset(child.marginPx)
      const [before, after, start, end] = row ? [ml, mr, mt, mb] : [mt, mb, ml, mr]
      const main = row ? child.width : child.height,
        cross = row ? child.height : child.width
      const weight = Math.max(0, child.flexWeight ?? 0),
        size = main || intrinsic(child, row)
      const auto = !weight && !main
      if (auto) autoSize += size
      total += weight
      remaining -= before + after + (weight ? 0 : size)
      return { child, before, after, start, end, weight, size, cross, auto }
    })
    const shrink = autoSize > 0 ? clamp(1 + remaining / autoSize, 0, 1) : 1
    const horizontal = node.horizontalAlign ?? node.style?.textAlign
    const vertical = node.verticalAlign ?? node.style?.verticalAlign
    const mainAlign = row ? horizontal : vertical
    const spare = total > 0 ? 0 : Math.max(0, remaining)
    let pos =
      (row ? x : y) +
      (mainAlign === 'center' ? spare / 2 : mainAlign === (row ? 'right' : 'bottom') ? spare : 0)
    for (const { child, before, after, start, end, weight, size, cross, auto } of children) {
      const length = weight ? (Math.max(0, remaining) * weight) / total : size * (auto ? shrink : 1)
      const limit = row ? h : w,
        available = limit - start - end
      const width = Math.max(8, Math.min(available, cross || available))
      const align = cross && (row ? (child.verticalAlign ?? 'center') : (child.horizontalAlign ?? horizontal))
      const offset =
        align === 'center'
          ? start + (available - width) / 2
          : align === (row ? 'bottom' : 'right')
            ? limit - width - end
            : start
      const main = pos + before
      place(
        child,
        row
          ? { x: main, y: y + offset, w: Math.max(8, length), h: width }
          : { x: x + offset, y: main, w: width, h: Math.max(8, length) },
        box,
      )
      pos += before + length + after + gap
    }
  }
  place(theme.root, { x: 0, y: 0, w: theme.referenceWidth || 1920, h: theme.referenceHeight || 720 })
  return boxes
}
export function pageTarget(
  pagers: LayoutNode[],
  pages: Record<string, number>,
  cmd: string,
): [string, number] | undefined {
  const target = cmd.trim()
  if (!target || /^(next|prev)$/i.test(target)) {
    const pager = pagers[0]
    if (!pager?.children?.length) return
    const step = target.toLowerCase() === 'prev' ? -1 : 1
    const current = pages[pager.id] ?? 0,
      count = pager.children.length
    for (let i = 1; i <= count; i++) {
      const index = (current + i * step + count) % count
      if (pager.children[index]?.swipeEnabled !== false) return [pager.id, index]
    }
    return
  }
  for (const pager of pagers) {
    if (!pager.children?.length) continue
    const index = pager.children.findIndex((child) => child.id === target)
    if (index >= 0) return [pager.id, index]
    if (/^-?\d+$/.test(target)) return [pager.id, clamp(Number(target), 0, pager.children.length - 1)]
  }
}
