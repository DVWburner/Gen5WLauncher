import { clamp } from './layout.ts'

export type Raster = HTMLImageElement | HTMLVideoElement | HTMLCanvasElement
type Sequence = {
  frames: string[]
  fps: number
  loop: boolean
  last?: HTMLImageElement
  buffer: Map<number, HTMLImageElement>
}
type GifDecoder = {
  decode: (o: { frameIndex: number }) => Promise<{ image: VideoFrame }>
  close: () => void
  tracks: { selectedTrack: { frameCount: number } }
}
const maxIconSize = 512
let serial = 0

function isFrameName(file: unknown): file is string {
  return typeof file === 'string' && /^[^/\\]+\.(jpe?g|png|webp)$/i.test(file)
}

export function animationFolders(assets: readonly string[]) {
  const folders = new Set<string>()
  for (const path of assets) {
    if (!path.startsWith('anim/')) continue
    const folder = path.slice(0, path.lastIndexOf('/'))
    const file = path.slice(folder.length + 1)
    if (file === 'frames.json' || isFrameName(file)) folders.add(folder)
  }
  return [...folders]
}

function previewSvg(svg: string) {
  if (!/<svg[^>]+xmlns\s*=/.test(svg)) svg = svg.replace('<svg', '<svg xmlns="http://www.w3.org/2000/svg"')
  const root = new DOMParser().parseFromString(svg, 'image/svg+xml').documentElement
  if (!(root instanceof SVGSVGElement) || (root.hasAttribute('width') && root.hasAttribute('height')))
    return svg

  // Firefox can rasterize a viewBox-only SVG into a 2:1 viewport before canvas tinting.
  const { width, height } = root.viewBox.baseVal
  if (!(width > 0 && height > 0)) return svg
  const scale = maxIconSize / Math.max(width, height)
  root.setAttribute('width', String(Math.max(1, Math.round(width * scale))))
  root.setAttribute('height', String(Math.max(1, Math.round(height * scale))))
  return new XMLSerializer().serializeToString(root)
}

export class Media {
  private images = new Map<string, HTMLImageElement>()
  private sequences = new Map<string, Sequence>()
  private videos = new Map<string, HTMLVideoElement>()
  private fonts = new Map<string, FontFace>()
  private tinted = new Map<string, HTMLCanvasElement>()
  private gifs = new Map<string, HTMLCanvasElement>()
  private abort = new AbortController()
  private waiting = false
  beginFrame() {
    this.waiting = false
  }
  get ready() {
    return !this.waiting
  }
  constructor(
    private readonly asset: (path: string) => string,
    private readonly assets: readonly string[],
    private readonly still = false,
  ) {}

  resetPlayback() {
    this.gifs.clear()
    for (const sequence of this.sequences.values()) sequence.last = undefined
    for (const video of this.videos.values()) {
      video.pause()
      video.removeAttribute('src')
      video.load()
    }
    this.videos.clear()
  }
  close() {
    this.abort.abort()
    this.resetPlayback()
    for (const face of this.fonts.values()) document.fonts.delete(face)
  }
  private async fetch(path: string) {
    const response = await fetch(this.asset(path), { signal: this.abort.signal })
    if (!response.ok) throw new Error('Missing asset')
    return response
  }
  private load(path: string) {
    const img = new Image()
    if (/\.svg$/i.test(path)) {
      this.fetch(path)
        .then((r) => r.text())
        .then((svg) => {
          img.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(previewSvg(svg))
        })
        .catch(() => {})
    } else img.src = this.asset(path)
    return img
  }
  frame(folder: string, t: number, fps?: number) {
    if (/\.gif$/i.test(folder)) return this.gif(folder)
    folder = folder.replace(/\/frames\.json$|\/$/i, '')
    let seq = this.sequences.get(folder)
    if (!seq) {
      const entry: Sequence = { frames: [], fps: 16, loop: true, buffer: new Map() }
      this.waiting = true
      this.sequences.set(folder, entry)
      const prefix = folder + '/'
      const manifest = prefix + 'frames.json'
      if (!this.assets.includes(manifest)) {
        entry.frames = this.assets
          .filter((path) => path.startsWith(prefix))
          .map((path) => path.slice(prefix.length))
          .filter(isFrameName)
          .sort((a, b) => {
            const left = a.toUpperCase()
            const right = b.toUpperCase()
            return left < right ? -1 : left > right ? 1 : 0
          })
        return
      }
      this.fetch(manifest)
        .then((r) => r.json())
        .then((data) => {
          if (Array.isArray(data.frames)) {
            entry.frames = data.frames.filter(isFrameName)
            entry.loop = data.loop !== false
            entry.fps = Number(data.fps) || 16
          }
        })
        .catch(() => {})
      return
    }
    const count = seq.frames.length
    if (!count) {
      this.waiting = true
      return
    }
    const tick = Math.floor(Math.max(0, t) * clamp(fps || seq.fps, 1, 60))
    const index = seq.loop ? tick % count : Math.min(count - 1, tick)
    for (const i of seq.buffer.keys()) {
      if ((i - index + count) % count > 4) seq.buffer.delete(i)
    }
    for (let n = 0; n < Math.min(count, this.still ? 1 : 5); n++) {
      const i = (index + n) % count
      if (!seq.buffer.has(i)) seq.buffer.set(i, this.load(folder + '/' + seq.frames[i]))
    }
    const img = seq.buffer.get(index)!
    if (img.complete && img.naturalWidth) seq.last = img
    if (!seq.last) this.waiting = true
    return seq.last
  }
  video(path: string, speed: number) {
    let video = this.videos.get(path)
    if (!video) {
      video = document.createElement('video')
      video.loop = true
      video.muted = true
      video.playsInline = true
      video.src = this.asset(path)
      if (!this.still) video.play().catch(() => {})
      this.videos.set(path, video)
    }
    video.playbackRate = clamp(speed, 0.25, 4)
    if (video.readyState >= 2) return video
    if (this.still) this.waiting = true
    return undefined
  }
  gif(path: string) {
    if (this.still) return this.image(path)
    const Decoder = (
      window as Window & { ImageDecoder?: new (o: { data: ArrayBuffer; type: string }) => GifDecoder }
    ).ImageDecoder
    if (!Decoder) return this.image(path)
    let canvas = this.gifs.get(path)
    if (!canvas) {
      canvas = document.createElement('canvas')
      this.gifs.set(path, canvas)
      const ctx = canvas.getContext('2d')!
      this.fetch(path)
        .then((r) => r.arrayBuffer())
        .then(async (data) => {
          const decoder = new Decoder({ data, type: 'image/gif' })
          let i = 0
          try {
            while (this.gifs.get(path) === canvas) {
              const { image } = await decoder.decode({ frameIndex: i })
              ctx.canvas.width = image.displayWidth
              ctx.canvas.height = image.displayHeight
              ctx.drawImage(image, 0, 0)
              const delay = clamp((image.duration || 100000) / 1000, 16, 5000)
              image.close()
              i = (i + 1) % decoder.tracks.selectedTrack.frameCount
              await new Promise((resolve) => setTimeout(resolve, delay))
            }
          } finally {
            decoder.close()
          }
        })
        .catch(() => {})
    }
    return canvas
  }
  image(path: string, tint?: string): Raster | undefined {
    let img = this.images.get(path)
    if (!img) {
      img = this.load(path)
      this.images.set(path, img)
    }
    if (!img.src || !img.complete) this.waiting = true
    if (!img.complete || !img.naturalWidth) return
    if (!tint || tint === '#00000000') return img
    const key = path + ':' + tint
    let canvas = this.tinted.get(key)
    if (!canvas) {
      canvas = document.createElement('canvas')
      const ratio = Math.min(1, maxIconSize / Math.max(img.naturalWidth, img.naturalHeight))
      canvas.width = Math.max(1, img.naturalWidth * ratio)
      canvas.height = Math.max(1, img.naturalHeight * ratio)
      const ctx = canvas.getContext('2d')!
      ctx.drawImage(img, 0, 0, canvas.width, canvas.height)
      ctx.globalCompositeOperation = 'source-in'
      ctx.fillStyle = tint
      ctx.fillRect(0, 0, canvas.width, canvas.height)
      if (this.tinted.size >= 96) this.tinted.clear()
      this.tinted.set(key, canvas)
    }
    return canvas
  }
  font(path?: string) {
    if (!path || !/\.(ttf|otf)$/i.test(path))
      return path === 'monospace'
        ? 'monospace'
        : path?.includes('condensed')
          ? '"Arial Narrow",sans-serif'
          : 'Arial,sans-serif'
    let face = this.fonts.get(path)
    if (!face) {
      face = new FontFace('ThemeFace' + serial++, 'url(' + JSON.stringify(this.asset(path)) + ')')
      this.fonts.set(path, face)
      document.fonts.add(face)
      face.load().catch(() => {})
    }
    if (face.status === 'loading') this.waiting = true
    return face.family + ',sans-serif'
  }
}
