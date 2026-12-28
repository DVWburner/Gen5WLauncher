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
  const [status, setStatus] = useState<'loading' | 'ready' | 'failed'>('loading')
  useEffect(() => {
    const target = canvas.current!
    const path = 'packs/' + projectKey
    let disposed = false

    async function render() {
      const { layout: theme, assets } =
        activeTheme && activeAssets ? { layout: activeTheme, assets: activeAssets } : await api<Pack>(path)
      if (disposed) return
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
    <span className="project-preview" aria-hidden="true">
      <canvas ref={canvas} width={800} height={300} data-status={status} />
      {status === 'loading' && <span>Rendering preview…</span>}
      {status === 'failed' && <span>Preview unavailable</span>}
    </span>
  )
}
