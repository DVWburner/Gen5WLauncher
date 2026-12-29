import { useEffect, useEffectEvent, useState } from 'react'
import { api, type Pack } from './api.ts'

export function useProjectUpdates(
  key: string | undefined,
  paused: boolean,
  update: (next: Pack) => void,
  fail: (message: string) => void,
) {
  const [pending, request] = useState<{ key: string }>()
  const apply = useEffectEvent(update)
  useEffect(() => {
    if (!key) return
    const source = new EventSource('/api/packs/' + key + '/events')
    source.onmessage = () => request({ key })
    return () => source.close()
  }, [key])

  useEffect(() => {
    if (!pending || key !== pending.key || paused) return
    let stale = false
    void api<Pack>('packs/' + key).then(
      (next) => {
        if (stale) return
        request((current) => (current === pending ? undefined : current))
        apply(next)
      },
      (error) => {
        if (stale) return
        request((current) => (current === pending ? undefined : current))
        fail('Could not refresh CLI changes. Reopen the project to retry. ' + error.message)
      },
    )
    return () => {
      stale = true
    }
  }, [pending, key, paused, fail])
  return !!pending && pending.key === key
}
