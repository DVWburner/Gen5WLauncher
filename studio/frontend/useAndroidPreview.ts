import { useEffect, useState } from 'react'
import type { PreviewStatus } from '../shared/android-preview.ts'
import { api } from './api.ts'

export function useAndroidPreview(desktop: boolean, notify: (message: string) => void) {
  const [android, setAndroid] = useState<PreviewStatus>()
  useEffect(() => {
    if (!desktop || android?.phase === 'idle' || android?.phase === 'error') return
    let closed = false
    let retrying = false
    let timer: ReturnType<typeof setTimeout>
    async function refresh() {
      try {
        const next = await api<PreviewStatus>('settings/android')
        if (closed) return
        retrying = false
        if (next.phase !== android?.phase) setAndroid(next)
        else timer = setTimeout(refresh, next.phase === 'running' ? 3000 : 350)
      } catch (error) {
        if (closed) return
        if (!retrying) notify(String(error))
        retrying = true
        timer = setTimeout(refresh, 3000)
      }
    }
    timer = setTimeout(refresh, android ? 350 : 0)
    return () => {
      closed = true
      clearTimeout(timer)
    }
  }, [desktop, android, notify])

  async function toggleAndroid() {
    const enabled = android?.phase === 'idle' || android?.phase === 'error'
    setAndroid(await api<PreviewStatus>('settings/android', { enabled }, 'PUT'))
  }
  return { android, toggleAndroid }
}
