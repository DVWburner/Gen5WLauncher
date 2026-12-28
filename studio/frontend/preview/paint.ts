import type { Theme, LayoutNode } from '../../shared/model.ts'
import type { Media, Raster } from './media.ts'
import type { Sensors } from './telemetry.ts'
import { type Box, type Rect, clamp, inset } from './layout.ts'

type Context = CanvasRenderingContext2D
type Fill = string | CanvasGradient
type Line = { text: string; size: number; color: string; bold?: boolean }
const clockTime = new Intl.DateTimeFormat('en-US', { hour: 'numeric', minute: '2-digit' })
const clockDate = new Intl.DateTimeFormat('en-US', { weekday: 'short', month: 'short', day: 'numeric' })
export type PageButton = Rect & { pager: string; page: number }

export function color(hex?: string, fallback = '#00000000') {
  if (!hex) return fallback
  if (/^#[\da-f]{8}$/i.test(hex)) return '#' + hex.slice(3) + hex.slice(1, 3)
  if (/^#[\da-f]{6}$/i.test(hex)) return hex
  if (/^#[\da-f]{3,4}$/i.test(hex))
    return color(
      '#' +
        hex
          .slice(1)
          .split('')
          .map((c) => c + c)
          .join(''),
    )
  return fallback
}
function gradient(ctx: Context, r: Rect, start: string, end?: string, degrees = 135): Fill {
  if (!end) return start
  const a = (Math.round(degrees / 45) * Math.PI) / 4
  const dx = Math.round(Math.cos(a)),
    dy = -Math.round(Math.sin(a))
  const g = ctx.createLinearGradient(
    r.x + (r.w * (1 - dx)) / 2,
    r.y + (r.h * (1 - dy)) / 2,
    r.x + (r.w * (1 + dx)) / 2,
    r.y + (r.h * (1 + dy)) / 2,
  )
  g.addColorStop(0, start)
  g.addColorStop(1, end)
  return g
}
function card(ctx: Context, r: Rect, fill: Fill, radius = 0, border = '', thickness = 0) {
  ctx.beginPath()
  ctx.roundRect(r.x, r.y, r.w, r.h, Math.max(0, radius))
  ctx.fillStyle = fill
  ctx.fill()
  if (thickness > 0 && border) {
    ctx.lineWidth = thickness
    ctx.strokeStyle = border
    ctx.stroke()
  }
}
function draw(ctx: Context, img: Raster | undefined, r: Rect, cover = false) {
  if (!img) return
  const w =
    img instanceof HTMLVideoElement
      ? img.videoWidth
      : img instanceof HTMLImageElement
        ? img.naturalWidth
        : img.width
  const h =
    img instanceof HTMLVideoElement
      ? img.videoHeight
      : img instanceof HTMLImageElement
        ? img.naturalHeight
        : img.height
  if (!w || !h) return
  const scale = (cover ? Math.max : Math.min)(r.w / w, r.h / h)
  ctx.save()
  ctx.beginPath()
  ctx.rect(r.x, r.y, r.w, r.h)
  ctx.clip()
  ctx.drawImage(img, r.x + (r.w - w * scale) / 2, r.y + (r.h - h * scale) / 2, w * scale, h * scale)
  ctx.restore()
}
function backdrop(ctx: Context, theme: Theme, media: Media, t: number, r: Rect) {
  const bg = theme.background
  const phase = t * (bg.speed ?? 1)
  const primary = color(bg.primaryColor, '#060b12')
  card(
    ctx,
    r,
    bg.type === 'solid' ? primary : gradient(ctx, r, primary, color(bg.secondaryColor, '#0d1e34'), 315),
  )
  const { w, h } = r
  if (bg.type === 'bitmap' && bg.bitmapAsset) draw(ctx, media.image(bg.bitmapAsset), r, true)
  if (bg.type === 'animated_frames' && bg.framesDir) draw(ctx, media.frame(bg.framesDir, t, bg.fps), r, true)
  if (bg.type === 'video' && bg.videoAsset) draw(ctx, media.video(bg.videoAsset, bg.speed ?? 1), r, true)
  if (bg.type === 'animated_gif' && bg.gifAsset) draw(ctx, media.gif(bg.gifAsset), r, true)
  const a = color(bg.accentColor, '#195f91'),
    b = color(bg.secondaryAccentColor, '#0e5a68')
  if (bg.type === 'animated_aurora' || bg.type === 'animated_mesh') {
    function orb(x: number, y: number, radius: number, hue: string, alpha: string) {
      const g = ctx.createRadialGradient(w * x, h * y, 0, w * x, h * y, radius)
      g.addColorStop(0, hue.slice(0, 7) + alpha)
      g.addColorStop(1, hue.slice(0, 7) + '00')
      card(ctx, r, g)
    }
    orb(0.28 + 0.12 * Math.sin(phase), 0.35 + 0.1 * Math.cos(phase * 0.7), 540, a, '73')
    orb(0.75 + 0.1 * Math.cos(phase + 1.2), 0.68 + 0.12 * Math.sin(phase * 0.8), 460, b, '64')
    if (bg.type === 'animated_mesh')
      orb(0.5 + 0.2 * Math.sin(phase * 1.3), 0.25 + 0.18 * Math.cos(phase), 380, a, '55')
  }
  if (bg.type === 'animated_grid') {
    ctx.fillStyle = a.slice(0, 7) + '2D'
    const step = w / 24
    for (let i = -1; i < 26; i++) ctx.fillRect((i + ((phase / (2 * Math.PI)) % 1)) * step, 0, 1, h)
    for (let i = 0; i < 10; i++) ctx.fillRect(0, (i * h) / 9, w, 1)
  }
  if (bg.dimColor) card(ctx, r, color(bg.dimColor))
}

function typeface(media: Media, n: LayoutNode, size: number, bold: boolean) {
  const s = n.style
  return (
    (s?.fontItalic ? 'italic ' : '') +
    ({ light: 300, medium: 500, semibold: 600, bold: 700, black: 900, normal: 400 }[s?.fontWeight ?? ''] ??
      (bold ? 700 : 400)) +
    ' ' +
    clamp(size, 1, 1000) +
    'px ' +
    media.font(s?.fontFamily)
  )
}
function fitted(ctx: Context, text: string, width: number, wrap: boolean, limit: number) {
  if (ctx.measureText(text).width <= width && !text.includes('\n')) return [text]
  const result: string[] = []
  let pending = ''
  for (const part of wrap ? text.split(/(\n| +)/) : [text]) {
    if (part === '\n' || (wrap && pending && ctx.measureText(pending + part).width > width)) {
      result.push(pending.trimEnd())
      pending = ''
      if (result.length >= limit) break
    }
    if (part !== '\n') pending += part
  }
  if (result.length < limit) result.push(pending)
  return result.map((line) => {
    if (ctx.measureText(line).width <= width) return line
    let lo = 0,
      hi = line.length
    while (lo < hi) {
      const mid = Math.ceil((lo + hi) / 2)
      if (ctx.measureText(line.slice(0, mid) + '…').width > width) hi = mid - 1
      else lo = mid
    }
    return line.slice(0, lo) + '…'
  })
}
function labels(
  ctx: Context,
  media: Media,
  r: Rect,
  n: LayoutNode,
  lines: Line[],
  align = 'left',
  valign = 'center',
) {
  ctx.textAlign = align === 'center' ? 'center' : align === 'right' || align === 'end' ? 'right' : 'left'
  ctx.textBaseline = 'middle'
  const x = r.x + (ctx.textAlign === 'center' ? r.w / 2 : ctx.textAlign === 'right' ? r.w : 0)
  const lineSet = lines.flatMap((l) => {
    if (!l.text) return []
    const font = typeface(media, n, l.size, !!l.bold)
    ctx.font = font
    return fitted(
      ctx,
      l.text,
      r.w,
      !!n.wrapText,
      n.maxLines || Math.max(1, Math.floor(r.h / Math.max(1, l.size))),
    ).map((text) => ({ ...l, font, text }))
  })
  const height = lineSet.reduce((sum, l) => sum + l.size * 1.2, 0)
  let y = r.y + (valign === 'top' ? 0 : valign === 'bottom' ? r.h - height : (r.h - height) / 2)
  for (const l of lineSet) {
    ctx.font = l.font
    ctx.fillStyle = l.color
    ctx.fillText(l.text, x, y + l.size * 0.6)
    y += l.size * 1.2
  }
}
function indicators(
  ctx: Context,
  media: Media,
  box: Box,
  pager: LayoutNode,
  page: number,
  buttons: PageButton[],
) {
  const ind = box.node.indicator ?? {}
  if (['off', 'none', 'hidden'].includes(ind.mode ?? '')) return
  const size = ind.textSizePx || 13,
    gap = ind.gapPx ?? 10
  ctx.font = typeface(media, { ...box.node, style: { ...box.node.style, ...ind } }, size, true)
  const dots = ind.mode === 'dots'
  const items = (pager.children ?? [])
    .map((n, index) => ({ n, index }))
    .filter((p) => p.n.swipeEnabled !== false)
    .map(({ n, index }, i) => {
      const text = ind.mode === 'numbers' ? String(i + 1) : n.pageTitle || 'Page ' + (i + 1)
      const active = index === page
      return {
        text,
        index,
        active,
        w: dots
          ? (active && ind.activeDotWidthPx) || ind.dotWidthPx || 28
          : ctx.measureText(text).width + 2 * (ind.padXPx ?? 14),
      }
    })
  const total = items.reduce((sum, i) => sum + i.w + gap, -gap)
  const align = ind.align || box.node.style?.textAlign
  let x = box.x + (align === 'left' ? 0 : align === 'right' ? box.w - total : (box.w - total) / 2)
  const h = dots ? ind.dotHeightPx || 10 : size * 1.2 + 2 * (ind.padYPx ?? 4)
  const y = box.y + (box.h - h) / 2
  ctx.textAlign = 'center'
  ctx.textBaseline = 'middle'
  for (const { w, text, index, active } of items) {
    const border = active
      ? color(ind.activeBorderColor, color(box.node.style?.accentColor, '#38bdf8'))
      : color(ind.inactiveBorderColor, '#64748b5a')
    const fill = active
      ? color(ind.activeFillColor, dots ? border : border.slice(0, 7) + '64')
      : color(ind.inactiveFillColor, '#1e293b3c')
    card(ctx, { x, y, w, h }, fill, ind.cornerRadiusPx ?? 12, border, ind.borderWidthPx ?? 1)
    if (!dots) {
      ctx.fillStyle = active ? color(ind.activeTextColor, '#fff') : color(ind.inactiveTextColor, '#cbd5e1')
      ctx.fillText(text, x + w / 2, y + h / 2)
    }
    buttons.push({ x, y, w, h, pager: pager.id, page: index })
    x += w + gap
  }
}
function widget(ctx: Context, media: Media, box: Box, theme: Theme, sim: Sensors, t: number) {
  const { node: n, x, y, w, h } = box
  const kind = n.kind || 'tile',
    s = n.style ?? {}
  const accent = color(s.accentColor, color(theme.tokens.accentColor, '#38bdf8'))
  const fg = color(s.textColor, '#fff'),
    sub = color(s.subTextColor, '#94a3b8')
  const title = (text: string, size: number): Line => ({
    text,
    size: s.titleSizePx ?? size,
    color: fg,
    bold: true,
  })
  const subtitle = (text: string, size: number, c = sub): Line => ({
    text,
    size: s.subtitleSizePx ?? size,
    color: c,
  })
  const align = s.textAlign ?? 'left',
    vertical = s.verticalAlign ?? 'center'
  const drawLabel = (items: Line[], r: Rect = box, horizontal = 'center') =>
    labels(ctx, media, r, n, items, horizontal, vertical)
  const reading = (key: string) => sim.read(key).display
  const text = sim.format(n, n.title || (n.telemetryKey ? '{value}' : ''))
  const autoSubtitle = n.telemetryKey && n.title && !n.title.includes('{') ? '{value}' : ''
  const detail = sim.format(n, n.subtitle || autoSubtitle)
  const playing = +sim.values['media.playing'] > 0
  let ref = n.animIcon || n.bitmapAsset || n.icon
  if (
    (n.telemetryKey === 'media.playing' || n.action?.cmd === 'media_play_pause') &&
    ref?.includes('play') &&
    playing
  )
    ref = 'icons/pause.svg'
  const icon = (r: Rect) => {
    if (!ref) return
    const img =
      n.animIcon && !/\.(?:png|jpe?g|svg|webp)$/i.test(ref)
        ? media.frame(ref, t, s.bgAnimFps)
        : /\.gif$/i.test(ref)
          ? media.gif(ref)
          : media.image(ref, s.iconTint ? color(s.iconTint) : undefined)
    draw(ctx, img, r, n.scaleType === 'cover')
  }
  switch (kind) {
    case 'divider':
      card(ctx, box, color(s.borderColor, '#64748b3c'))
      return
    case 'page_indicator':
    case 'spacer':
      return
    case 'label':
    case 'text':
    case 'sensor': {
      const [l, top, r, b] = inset(s.paddingPx ?? (s.transparent ? [2] : [12, 6]))
      drawLabel(
        [title(text, 22), subtitle(sim.format(n, n.subtitle), 15)],
        { x: x + l, y: y + top, w: w - l - r, h: h - top - b },
        align,
      )
      return
    }
    case 'clock': {
      const now = new Date()
      drawLabel(
        [title(clockTime.format(now), 30), subtitle(clockDate.format(now).toUpperCase(), 15, accent)],
        { x: x + 6, y, w: w - 12, h },
        align,
      )
      return
    }
    case 'image':
    case 'album_art':
    case 'icon': {
      if ((kind === 'album_art' || n.telemetryKey === 'media.art') && playing) {
        const side = Math.min(w, h),
          cx = x + w / 2,
          cy = y + h / 2
        const art = { x: cx - side / 2, y: cy - side / 2, w: side, h: side }
        card(ctx, art, gradient(ctx, art, '#170c36', accent, 315), s.cornerRadiusPx ?? 16)
        for (let i = 1; i < 7; i++) {
          ctx.strokeStyle = '#ffffff44'
          ctx.lineWidth = side * 0.01
          ctx.beginPath()
          ctx.arc(cx, cy, side * i * 0.07, 0, Math.PI * 2)
          ctx.stroke()
        }
        drawLabel([{ text: '♫', size: side * 0.38, color: '#fff' }], art)
        return
      }
      ref ||= s.bgBitmapAsset
      if (!ref) {
        drawLabel([subtitle('[Image]', 14)])
        return
      }
      if (n.bounds || n.flexWeight || (n.width && n.height)) icon(box)
      else {
        const size = Math.min(w, h, s.iconSizePx ?? 64)
        icon({ x: x + (w - size) / 2, y: y + (h - size) / 2, w: size, h: size })
      }
      return
    }
    case 'progress_bar': {
      const { label, fraction } = sim.gauge(n)
      const vert = n.orientation === 'vertical',
        radius = s.cornerRadiusPx ?? Math.min(w, h) / 2
      card(
        ctx,
        box,
        s.transparent ? '#293b5255' : color(s.bgColor, '#293b5255'),
        radius,
        color(s.borderColor),
        s.borderWidthPx,
      )
      const fill = vert ? { x, y: y + h * (1 - fraction), w, h: h * fraction } : { x, y, w: w * fraction, h }
      if (fraction > 0)
        card(
          ctx,
          fill,
          gradient(ctx, fill, accent, s.bgEndColor ? color(s.bgEndColor) : undefined, vert ? 90 : 0),
          radius,
        )
      if (n.showText) drawLabel([title(text || label, 14)])
      return
    }
    case 'ring_gauge':
    case 'soc_ring':
    case 'telemetry_gauge': {
      const { label, fraction } = sim.gauge(n)
      const caption =
        n.title || n.subtitle
          ? (n.title ? 8 + (s.titleSizePx ?? 17) * 1.2 : 0) +
            (n.subtitle ? (s.subtitleSizePx ?? 13) * 1.2 : 0)
          : 0
      const side = Math.max(1, Math.min(s.iconSizePx ?? 144, w, h - caption)),
        cy = y + (h - caption) / 2
      const ring = (pct: number, c: string) => {
        ctx.lineWidth = Math.max(1, side * 0.075)
        ctx.lineCap = 'round'
        ctx.strokeStyle = c
        ctx.beginPath()
        ctx.arc(x + w / 2, cy, side * 0.45, -Math.PI / 2, 2 * Math.PI * pct - Math.PI / 2)
        ctx.stroke()
      }
      ring(1, s.transparent ? '#33415544' : color(s.borderColor, '#33415544'))
      if (fraction) ring(fraction, n.telemetryKey === 'hv.soc' && +sim.values.charging ? '#10b981' : accent)
      drawLabel([{ text: label, size: side * (label.length > 5 ? 0.145 : 0.21), color: fg, bold: true }], {
        x,
        y: cy - side / 2,
        w,
        h: side,
      })
      if (caption)
        drawLabel([title(sim.format(n, n.title), 17), subtitle(sim.format(n, n.subtitle), 13)], {
          x,
          y: cy + side / 2 + 4,
          w,
          h: caption,
        })
      return
    }
    case 'telemetry_badge':
      drawLabel([
        subtitle(n.title || n.telemetryKey || 'SENSOR', 13),
        title(sim.read(n.telemetryKey ?? '', n.unit).display, 22),
      ])
      return
    case 'switcher_status':
      drawLabel([title('DEFAULT HOME', 18), subtitle('5-Layer Failsafe Armed • v0.5.0', 13)])
      return
    case 'ev_hero': {
      const cy = y + h / 2,
        charge = +sim.values.charging > 0
      icon({ x: x + 28, y: cy - 125, w: 44, h: 44 })
      drawLabel(
        [
          title(text || 'IONIQ 5 TELEMETRY', 22),
          subtitle(charge ? 'CHARGING ACTIVE' : +sim.values['hv.ready'] ? 'EV READY' : 'STANDBY', 15, accent),
        ],
        { x: x + 86, y: cy - 125, w: w - 100, h: 48 },
        'left',
      )
      drawLabel(
        [{ text: reading('hv.soc'), size: 86, color: fg, bold: true }],
        { x: x + 28, y: cy - 65, w: w - 56, h: 100 },
        'left',
      )
      const track = { x: x + 28, y: cy + 45, w: w - 56, h: 22 }
      card(ctx, track, '#293b525a', 11)
      card(
        ctx,
        { ...track, w: track.w * clamp(+sim.values['hv.soc'] / 100, 0, 1) },
        charge ? '#10b981' : accent,
        11,
      )
      drawLabel(
        [
          subtitle(
            '12V AUX ' +
              reading('battery12v.soc') +
              '   •   EXT ' +
              reading('outside_temp') +
              '   •   ODO ' +
              reading('odometer'),
            17,
          ),
        ],
        { x: x + 28, y: cy + 82, w: w - 56, h: 26 },
        'left',
      )
      return
    }
    case 'action_pill': {
      const size = ref ? (s.iconSizePx ?? 32) : 0
      const lines = [title(text, 20), subtitle(detail, 13, accent)]
      const length = Math.min(
        w - size - 10,
        Math.max(
          ...lines.map((l) => {
            ctx.font = typeface(media, n, l.size, !!l.bold)
            return ctx.measureText(l.text).width + 2
          }),
        ),
      )
      const left = x + (w - size - length - (ref ? 10 : 0)) / 2
      icon({ x: left, y: y + (h - size) / 2, w: size, h: size })
      drawLabel(lines, { x: left + size + (ref ? 10 : 0), y, w: length, h }, 'left')
      return
    }
    default: {
      const [l, top, r, b] = inset(s.paddingPx ?? [24, 18])
      const size = ref ? (s.iconSizePx ?? 54) : 0,
        width = w - l - r
      const lines = [title(text || n.id, 26), subtitle(detail, 16)]
      const height =
        lines.reduce((sum, line) => sum + (line.text ? line.size * 1.2 : 0), 0) + (ref ? size + 14 : 0)
      const start =
        y +
        top +
        (vertical === 'top' ? 0 : vertical === 'bottom' ? h - top - b - height : (h - top - b - height) / 2)
      icon({
        x: x + l + (align === 'center' ? (width - size) / 2 : align === 'right' ? width - size : 0),
        y: start,
        w: size,
        h: size,
      })
      drawLabel(
        lines,
        { x: x + l, y: start + (ref ? size + 14 : 0), w: width, h: height - (ref ? size + 14 : 0) },
        align,
      )
      if (n.badgeText) {
        const badge = sim.format(n, n.badgeText)
        ctx.font = typeface(media, n, 12, true)
        const bw = ctx.measureText(badge).width + 20
        const rect = { x: x + w - bw - 14, y: y + 14, w: bw, h: 22 }
        card(ctx, rect, accent.slice(0, 7) + '34', 11, accent.slice(0, 7) + '8c', 1)
        drawLabel([{ text: badge, size: 12, color: accent, bold: true }], rect)
      }
    }
  }
}

function animate(ctx: Context, box: Box, t: number, pressed: boolean) {
  const a = box.node.animation
  if (!a && !pressed) return
  const cx = box.x + box.w / 2,
    cy = box.y + box.h / 2
  const amp = clamp(a?.idleIntensity ?? 1, 0, 4)
  const wave = -Math.cos((2 * Math.PI * t) / Math.max(0.7, 2.2 / Math.max(0.2, a?.idleSpeed ?? 1)))
  const effect = a?.idleEffect
  const scale = pressed
    ? clamp(a?.pressScale ?? 0.96, 0.5, 1)
    : effect === 'breathe'
      ? 1 + amp * (0.002 + 0.014 * wave)
      : 1
  ctx.translate(cx, cy)
  ctx.scale(scale, scale)
  ctx.translate(-cx, -cy)
  if (a?.enterDelayMs || a?.enterDurationMs) {
    const fade = clamp((t * 1000 - (a.enterDelayMs ?? 0)) / Math.max(120, a.enterDurationMs ?? 0), 0, 1)
    ctx.globalAlpha *= fade
    ctx.translate(0, 12 * (1 - fade))
  }
  if (effect === 'pulse') ctx.globalAlpha *= 1 - clamp(0.12 * amp * (1 - wave), 0, 0.55)
  if (effect === 'float') ctx.translate(0, 4 * wave * amp)
  if (effect === 'glow' || effect === 'border_glow' || effect === 'ev_reactive') {
    ctx.shadowColor = color(box.node.style?.accentColor, '#38bdf8')
    ctx.shadowBlur = (1 + wave) * amp * 9
  }
}
function paintBox(
  ctx: Context,
  media: Media,
  box: Box,
  theme: Theme,
  sim: Sensors,
  t: number,
  pressed: boolean,
) {
  const { node: n } = box
  const style = n.style ?? {},
    radius = style.cornerRadiusPx ?? (n.kind === 'action_pill' ? 999 : (theme.tokens.cornerRadiusPx ?? 20))
  const panel = !!(n.type === 'panel' || n.layout || n.children)
  ctx.beginPath()
  ctx.roundRect(
    box.x,
    box.y,
    box.w,
    box.h,
    style.transparent && !style.cornerRadiusPx ? 0 : Math.max(radius, 0),
  )
  ctx.clip()
  if (!style.transparent && !['progress_bar', 'spacer', 'divider'].includes(n.kind || '')) {
    const start = color((pressed && style.pressedColor) || style.bgColor, '#121a26d0')
    card(
      ctx,
      box,
      gradient(ctx, box, start, style.bgEndColor ? color(style.bgEndColor) : undefined, style.gradientAngle),
      radius,
      color(style.borderColor, '#568bb546'),
      2 * (style.borderWidthPx ?? 2),
    )
  }
  if (style.bgBitmapAsset || style.bgAnimAsset) {
    const img = style.bgAnimAsset
      ? media.frame(style.bgAnimAsset, t, style.bgAnimFps)
      : media.image(style.bgBitmapAsset!)
    if (img) {
      draw(ctx, img, box, true)
      card(ctx, box, 'rgba(6,11,18,' + clamp((style.bgDimAlpha ?? 95) / 255, 0, 1) + ')')
    }
  }
  if (!panel) widget(ctx, media, box, theme, sim, t)
}

export function paint(
  ctx: Context,
  media: Media,
  theme: Theme,
  sim: Sensors,
  boxes: Box[],
  pages: Record<string, number>,
  t: number,
  pressed: string,
) {
  ctx.setTransform(ctx.canvas.width / 1920, 0, 0, ctx.canvas.height / 720, 0, 0)
  ctx.fillStyle = '#05070b'
  ctx.fillRect(0, 0, 1920, 720)
  const bar = theme.tokens.showSystemBar ? 90 : 0
  if (bar) {
    ctx.fillStyle = '#dce4f0'
    ctx.font = '30px sans-serif'
    ctx.fillText('‹          ⌂          ≡', 48, 56)
    ctx.fillText('3:51 PM     Tue, Nov. 17', 920, 56)
    ctx.font = '18px sans-serif'
    ctx.fillText('OEM BAR (90px)   •   BT ▂▄▆', 1640, 53)
  }
  ctx.save()
  ctx.translate(0, bar)
  const width = theme.referenceWidth || 1920,
    height = theme.referenceHeight || 720
  ctx.scale(1920 / width, (720 - bar) / height)
  ctx.beginPath()
  ctx.rect(0, 0, width, height)
  ctx.clip()
  backdrop(ctx, theme, media, t, { x: 0, y: 0, w: width, h: height })
  const buttons: PageButton[] = []
  const firstPager = boxes.find((box) => box.node.layout === 'pager')?.node
  for (const box of boxes) {
    const n = box.node
    ctx.save()
    ctx.globalAlpha = clamp(n.style?.opacity ?? 1, 0, 1) * (box.hidden ? 0.32 : 1)
    animate(ctx, box, t, pressed === n.id)
    if (!box.indicator) paintBox(ctx, media, box, theme, sim, t, pressed === n.id)
    const pager = box.indicator ? n : n.kind === 'page_indicator' ? firstPager : undefined
    if (pager) indicators(ctx, media, box, pager, pages[pager.id] ?? 0, buttons)
    ctx.restore()
  }
  ctx.restore()
  return buttons
}
