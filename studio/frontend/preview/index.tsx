import { useEffect, useLayoutEffect, useMemo, useRef, useState, type PointerEvent } from 'react'
import type { Theme } from '../../shared/model.ts'
import { type Box, type Rect, adjustBounds, layout } from './layout.ts'
import { Media } from './media.ts'
import { type PageButton, paint } from './paint.ts'
import { sensors } from './telemetry.ts'
import { AndroidMirror } from './android.tsx'

type Props = {
  packKey?: string
  notify: (message: string) => void
  theme: Theme
  assets: readonly string[]
  asset: (path: string) => string
  selected: string
  onSelect: (id: string) => void
  onBounds: (id: string, bounds: number[]) => void
  simulate: boolean
  telemetry: Record<string, string>
  pages: Record<string, number>
  onPage: (pager: string, page: number) => void
  onAction: (action: Record<string, unknown>) => void
}
type Drag = { start: Box; x: number; y: number; resize: boolean; button?: PageButton }

export async function captureThumbnail(element: HTMLElement): Promise<Blob> {
  const source = element.matches('[data-preview]') ? element : element.querySelector('[data-preview]')
  if (!(source instanceof HTMLCanvasElement)) throw new Error('Preview unavailable')
  const start = performance.now()
  while (source.dataset.loading === 'true' && performance.now() - start < 2000)
    await new Promise((resolve) => setTimeout(resolve, 40))
  const canvas = document.createElement('canvas')
  canvas.width = 960
  canvas.height = 360
  const ctx = canvas.getContext('2d')!
  ctx.imageSmoothingQuality = 'high'
  ctx.drawImage(source, 0, 0, 960, 360)
  return new Promise((resolve, reject) =>
    canvas.toBlob(
      (blob) => (blob ? resolve(blob) : reject(new Error('Could not capture preview'))),
      'image/png',
    ),
  )
}
function contains(r: Rect, x: number, y: number) {
  return x >= r.x && x < r.x + r.w && y >= r.y && y < r.y + r.h
}
function hitHandle(r: Rect, x: number, y: number) {
  return Math.abs(x - r.x - r.w) < 17 && Math.abs(y - r.y - r.h) < 17
}
function ancestor(box: Box | undefined, match: (b: Box) => boolean): Box | undefined {
  while (box && !match(box)) box = box.parent
  return box
}
export function Preview({
  packKey,
  notify,
  theme,
  assets,
  asset,
  selected,
  onSelect,
  onBounds,
  simulate,
  telemetry,
  pages,
  onPage,
  onAction,
}: Props) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const drag = useRef<Drag | null>(null)
  const [draft, setDraft] = useState<{ id: string; bounds: number[] } | null>(null)
  const buttons = useRef<PageButton[]>([])
  const selection = simulate ? '' : selected
  const sim = useMemo(() => sensors(theme.tokens, telemetry), [theme.tokens, telemetry])
  const boxes = useMemo(() => {
    const items = layout(theme, pages, sim.isVisible, selection)
    if (draft) {
      const current = items.find((b) => b.node.id === draft.id)
      if (current) {
        const [x, y, w, h] = draft.bounds
        const [ml = 0, mt = ml] = current.node.marginPx ?? []
        const dx = x + (current.parent?.inner.x ?? 0) + ml - current.x,
          dy = y + (current.parent?.inner.y ?? 0) + mt - current.y
        for (const item of items)
          if (ancestor(item, (b) => b === current)) {
            item.x += dx
            item.y += dy
          }
        current.w = w
        current.h = h
      }
    }
    return items
  }, [theme, pages, sim, selection, draft])
  const chosen = boxes.find((b) => b.node.id === selection && !b.indicator)
  const mediaKey = asset('layout.json')
  useLayoutEffect(() => {
    if (drag.current) cancel()
  }, [theme.root])
  const scene = useRef({ theme, boxes, pages, sim, asset, simulate })
  useLayoutEffect(() => {
    scene.current = { theme, boxes, pages, sim, asset, simulate }
  })
  useEffect(() => {
    const ctx = canvas.current!.getContext('2d', { alpha: false })!
    const media = new Media(scene.current.asset, assets)
    let mode = scene.current.simulate
    let start = performance.now()
    let last = -Infinity,
      handle = 0
    function frame(now: number) {
      const { simulate } = scene.current
      if (simulate !== mode) {
        media.resetPlayback()
        mode = simulate
        start = now
        last = -Infinity
      }
      if (now - last >= 1000 / 31) {
        const { theme, boxes, pages, sim } = scene.current
        const pressed =
          simulate && drag.current
            ? (ancestor(drag.current.start, (b) => !!b.node.action)?.node.id ?? '')
            : ''
        media.beginFrame()
        buttons.current = paint(ctx, media, theme, sim, boxes, pages, (now - start) / 1000, pressed)
        const loading = String(!media.ready)
        if (ctx.canvas.dataset.loading !== loading) ctx.canvas.dataset.loading = loading
        last = now
      }
      handle = requestAnimationFrame(frame)
    }
    frame(start)
    return () => {
      cancelAnimationFrame(handle)
      media.close()
    }
  }, [mediaKey, assets])
  const width = theme.referenceWidth || 1920,
    height = theme.referenceHeight || 720
  const bar = theme.tokens.showSystemBar ? 90 : 0
  function position(e: PointerEvent<HTMLCanvasElement>) {
    const r = e.currentTarget.getBoundingClientRect()
    return {
      x: ((e.clientX - r.left) * width) / r.width,
      y: ((((e.clientY - r.top) * 720) / r.height - bar) * height) / (720 - bar),
    }
  }
  function down(e: PointerEvent<HTMLCanvasElement>) {
    if (!e.isPrimary || e.button !== 0) return
    const { x, y } = position(e)
    const resize = !!chosen && chosen.parent?.node.layout === 'freeform' && hitHandle(chosen, x, y)
    const hit = resize ? chosen : boxes.findLast((b) => contains(b, x, y))
    if (!hit) return
    const button = buttons.current.findLast((b) => contains(b, x, y))
    e.currentTarget.setPointerCapture(e.pointerId)
    drag.current = { start: hit, x, y, resize, button }
    if (!simulate) onSelect(hit.node.id)
  }
  function move(e: PointerEvent<HTMLCanvasElement>) {
    const { x, y } = position(e)
    const d = drag.current
    if (!d) {
      const handle = chosen?.parent?.node.layout === 'freeform' && hitHandle(chosen, x, y)
      const hit = boxes.findLast((b) => contains(b, x, y))
      e.currentTarget.style.cursor = handle
        ? 'nwse-resize'
        : !simulate && hit?.parent?.node.layout === 'freeform'
          ? 'move'
          : 'pointer'
    } else if (!simulate && d.start.parent?.node.layout === 'freeform' && e.isPrimary) {
      setDraft({ id: d.start.node.id, bounds: adjustBounds(d.start, x - d.x, y - d.y, d.resize) })
    }
  }
  function cancel() {
    drag.current = null
    setDraft(null)
  }
  function up(e: PointerEvent<HTMLCanvasElement>) {
    const d = drag.current
    if (!d || !e.isPrimary) return
    cancel()
    const p = position(e),
      dx = p.x - d.x,
      dy = p.y - d.y
    if (Math.hypot(dx, dy) > 5) {
      if (!simulate && d.start.parent?.node.layout === 'freeform') {
        onBounds(d.start.node.id, adjustBounds(d.start, dx, dy, d.resize))
        return
      }
      const pager = ancestor(d.start, (b) => b.node.layout === 'pager')?.node
      if (!pager?.children || Math.abs(dx) < Math.max(50, Math.abs(dy))) return
      const direction = dx > 0 ? -1 : 1
      let index = (pages[pager.id] || 0) + direction
      while (pager.children[index]?.swipeEnabled === false) index += direction
      if (pager.children[index]) onPage(pager.id, index)
    } else if (d.button) onPage(d.button.pager, d.button.page)
    else if (simulate) {
      const action = ancestor(d.start, (b) => !!b.node.action && b.node.action.type !== 'none')?.node.action
      if (action) onAction(action)
    }
  }
  const rowHeight = ((720 - bar) / 720) * 100
  return (
    <div style={{ position: 'relative', width: '100%', aspectRatio: '1920 / 720', overflow: 'hidden' }}>
      {packKey && (
        <AndroidMirror
          packKey={packKey}
          assets={assets}
          theme={theme}
          draft={draft}
          pages={pages}
          sim={sim}
          notify={notify}
        />
      )}
      <canvas
        ref={canvas}
        width={1920}
        height={720}
        data-preview=""
        aria-label={'Theme preview, ' + theme.name}
        onPointerDown={down}
        onPointerMove={move}
        onPointerUp={up}
        onPointerCancel={cancel}
        onLostPointerCapture={cancel}
        style={{ display: 'block', width: '100%', height: '100%', touchAction: 'none', userSelect: 'none' }}
      />
      {chosen && (
        <div
          style={{
            position: 'absolute',
            pointerEvents: 'none',
            left: (chosen.x / width) * 100 + '%',
            top: (bar / 720) * 100 + (chosen.y / height) * rowHeight + '%',
            width: (chosen.w / width) * 100 + '%',
            height: (chosen.h / height) * rowHeight + '%',
            outline: '2px solid ' + (chosen.hidden ? '#f59e0b' : '#38bdf8'),
            outlineOffset: -2,
          }}
        >
          {chosen.parent?.node.layout === 'freeform' && (
            <span
              style={{
                position: 'absolute',
                bottom: -4,
                right: -4,
                width: 10,
                height: 10,
                background: '#38bdf8',
                border: '1px solid white',
              }}
            />
          )}
        </div>
      )}
    </div>
  )
}
