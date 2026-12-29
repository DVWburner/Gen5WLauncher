import { useEffect, useRef, useState } from 'react'
import { api, type Pack } from '../api.ts'
import type { Theme } from '../../shared/model.ts'
import { layout } from './layout.ts'
import { Media } from './media.ts'
import { paint } from './paint.ts'
import { sensors } from './telemetry.ts'

type Props = { projectKey: string; activeTheme?: Theme; activeAssets?: string[] }

export function ProjectPreview({ projectKey, activeTheme, activeAssets }: Props) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const [status, setStatus] = useState<'loading' | 'ready' | 'failed' | 'missing'>('loading')
  useEffect(() => {
    const target = canvas.current!
    const path = 'packs/' + projectKey
    let disposed = false

    async function render() {
      const pack =
        activeTheme && activeAssets
          ? { layout: activeTheme, assets: activeAssets }
          : await api<Pack>(path).catch(() => undefined)
      if (disposed) return
      if (activeTheme || !pack) {
        const { missing } = await api<{ missing: boolean }>(path + '/folder-status')
        if (disposed) return
        if (missing) return setStatus('missing')
      }
      if (!pack) return setStatus('failed')
      const { layout: theme, assets } = pack
      const sim = sensors(theme.tokens, {})
      const boxes = layout(theme, {}, sim.isVisible, '')
      const ctx = target.getContext('2d', { alpha: false })!
      const media = new Media(
        (file) => '/api/' + path + '/asset?path=' + encodeURIComponent(file),
        assets,
        true,
      )
      const deadline = performance.now() + 2500
      try {
        while (!disposed) {
          media.beginFrame()
          paint(ctx, media, theme, sim, boxes, {}, 2, '')
          if (media.ready || performance.now() >= deadline) {
            setStatus('ready')
            break
          }
          await new Promise((resolve) => setTimeout(resolve, 60))
        }
      } finally {
        media.close()
      }
    }

    const observer = new IntersectionObserver(([entry]) => {
      if (!entry.isIntersecting) return
      observer.disconnect()
      render().catch(() => {
        if (!disposed) setStatus('failed')
      })
    })
    observer.observe(target)
    return () => {
      disposed = true
      observer.disconnect()
    }
  }, [projectKey, activeTheme, activeAssets])
  return (
    <span className="project-preview" aria-hidden={status !== 'missing'}>
      <canvas ref={canvas} width={800} height={300} data-status={status} />
      {status === 'loading' && <span>Rendering preview…</span>}
      {status === 'missing' && (
        <span className="px-3 text-center text-red-300">Project folder was deleted or moved.</span>
      )}
      {status === 'failed' && <span>Preview unavailable</span>}
    </span>
  )
}
