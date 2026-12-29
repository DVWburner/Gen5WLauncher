import { useEffect, useMemo, useRef } from 'react'
import { produce } from 'immer'
import type { AndroidPreview } from '../../shared/android-preview.ts'
import { api } from '../api.ts'
import { setBounds } from '../tree.ts'
import type { Sensors } from './telemetry.ts'

type Props = Pick<AndroidPreview, 'pages'> & {
  packKey: string
  assets: readonly string[]
  theme: AndroidPreview['layout']
  draft: { id: string; bounds: number[] } | null
  sim: Sensors
  notify: (message: string) => void
}

// These readings arrive preformatted from the car. Leave other values in their native units.
export function androidTelemetry(sim: Sensors) {
  const values = { ...sim.values }
  for (const key of ['media.state', 'hev.average', 'hev.secondary']) values[key] = sim.read(key).display
  values['media.has_art'] = values['media.playing']
  for (const key of ['climate.driver_temp', 'climate.passenger_temp']) {
    const temp = sim.read(key).value
    if (Number.isFinite(temp))
      values[key] = String(values['climate.temp_unit'] === 'F' ? Math.round(temp) : Math.round(temp * 2) / 2)
  }
  return values
}

export function AndroidMirror({ packKey, assets, theme, draft, pages, sim, notify }: Props) {
  // Uploads replace the array even for same-name assets. Autosave retains it.
  const assetVersion = useMemo(() => crypto.randomUUID(), [assets])
  const next = useRef(0)
  useEffect(() => {
    const timer = setTimeout(
      () => {
        next.current = performance.now() + 120
        const snapshot: AndroidPreview = {
          key: packKey,
          assetVersion,
          layout: draft ? produce(theme, (t) => setBounds(t, draft.id, draft.bounds)) : theme,
          pages,
          telemetry: androidTelemetry(sim),
        }
        void api('android-preview', snapshot).catch((e) => notify('Android preview: ' + e.message))
      },
      Math.max(0, next.current - performance.now()),
    )
    return () => clearTimeout(timer)
  }, [packKey, assetVersion, theme, draft, sim, pages, notify])
  return null
}
