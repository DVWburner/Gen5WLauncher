import { DatabaseSync } from 'node:sqlite'
import type { StudioPreview } from '../../studio/backend/app.ts'
import { snapshot } from '../../studio/backend/packs-files.ts'
import { zipSync } from 'fflate'
import { record, maxText } from '../../studio/backend/packs-archive.ts'
import { layoutFrom } from '../../studio/backend/packs-layout.ts'
import type { AndroidPreview, PreviewStatus } from '../../studio/shared/android-preview.ts'
import type { LayoutNode } from '../../studio/shared/model.ts'

export function emulatorSerial(list: string, selected?: string) {
  const available = list.split(/\r?\n/).flatMap((line) => {
    const match = /^(emulator-\d+)\s+device\b/.exec(line)
    return match ? [match[1]] : []
  })
  if (selected && !available.includes(selected))
    throw Error('Expected a running emulator (emulator-NNNN) for the argument or ANDROID_SERIAL.')
  if (!available.length) throw Error('Start an Android emulator (API 28+) and retry.')
  if (!selected && available.length > 1) throw Error('Set ANDROID_SERIAL to one of: ' + available.join(', '))
  return selected || available[0]
}

type Publish = (name: 'pack.zip' | 'state.json', bytes: Buffer) => Promise<void>

export type PreviewDevice = { serial: string; publish: Publish; stop: () => Promise<void> }
type Options = {
  launch: (signal: AbortSignal) => Promise<PreviewDevice>
  autoStart?: boolean
  packaged: boolean
  lockFile: string
}

export function previewSession({ launch, autoStart, packaged, lockFile }: Options): StudioPreview {
  return (api, workspace) => {
    let status: PreviewStatus = { phase: 'idle', packaged }
    let lock: DatabaseSync | undefined
    let controller: AbortController
    let device: PreviewDevice | undefined
    let transition: Promise<void> | undefined
    let currentAssets = ''
    let pending: AndroidPreview | undefined
    let running: Promise<void> | undefined

    function release(error?: unknown) {
      device = undefined
      lock?.close()
      lock = undefined
      status = error
        ? { phase: 'error', packaged, message: error instanceof Error ? error.message : String(error) }
        : { phase: 'idle', packaged }
    }

    async function start() {
      status = { phase: 'starting', packaged }
      controller = new AbortController()
      try {
        lock = new DatabaseSync(lockFile)
        try {
          lock.exec('BEGIN EXCLUSIVE')
        } catch (error) {
          if ((error as { errcode?: number }).errcode === 5)
            throw Error('Android preview is already in use. Stop it in the other Studio window first.')
          throw error
        }
        device = await launch(controller.signal)
        if (!controller.signal.aborted) status = { phase: 'running', serial: device.serial, packaged }
      } catch (error) {
        if (!controller.signal.aborted) release(error)
      }
    }

    async function stop(error?: unknown) {
      if (status.phase !== 'running' && status.phase !== 'starting') return
      status = { phase: 'stopping', packaged }
      controller.abort()
      pending = undefined
      currentAssets = ''
      try {
        await Promise.allSettled([transition, running])
        await device?.stop()
        release(error)
      } catch (failure) {
        release(error ?? failure)
      }
    }

    api.get('/api/settings/android', async () => status)
    api.put<{ Body: { enabled: boolean } }>('/api/settings/android', async (req) => {
      const enabled = req.body?.enabled
      if (typeof enabled !== 'boolean') throw Error('Expected an Android preview setting.')
      if (enabled && (status.phase === 'idle' || status.phase === 'error')) transition = start()
      if (!enabled && (status.phase === 'starting' || status.phase === 'running')) transition = stop()
      return status
    })
    api.addHook('onClose', async () => {
      if (status.phase === 'stopping') await transition
      else await stop()
    })
    if (autoStart) transition = start()

    async function drain(active: PreviewDevice) {
      const publish: Publish = async (name, bytes) => {
        try {
          await active.publish(name, bytes)
        } catch (error) {
          if (status.phase === 'stopping') return
          transition = stop(error)
          throw error
        }
      }
      try {
        while (pending) {
          const state = pending
          pending = undefined
          const assets = JSON.stringify([state.key, state.assetVersion])
          if (assets !== currentAssets) {
            const pack = snapshot(workspace, state.key)
            await publish('pack.zip', Buffer.from(zipSync(Object.fromEntries(pack.assets), { level: 0 })))
            if (status.phase !== 'running') return
            currentAssets = assets
          }
          if (pending) continue
          // Android pagers tag each child with its layout id, including button-only pages.
          const pages: Record<string, boolean> = Object.create(null)
          function visit(node: LayoutNode) {
            if (node.layout === 'pager') {
              const children = node.children ?? []
              const index = Math.max(0, Math.min(state.pages[node.id] ?? 0, children.length - 1))
              if (children.length) pages[children[index].id] = true
            }
            node.children?.forEach(visit)
          }
          visit(state.layout.root)
          const { layout, telemetry } = state
          await publish('state.json', Buffer.from(JSON.stringify({ assets, layout, telemetry, pages })))
        }
      } finally {
        running = undefined
      }
    }

    api.post<{ Body: AndroidPreview }>('/api/android-preview', { bodyLimit: maxText }, async (req, reply) => {
      if (status.phase !== 'running' || !device)
        return reply.code(409).send({ error: 'Android preview is not running.' })
      const body = req.body
      record(body)
      if (typeof body.key !== 'string' || typeof body.assetVersion !== 'string')
        throw Error('Missing preview theme or asset version.')
      if (
        !Object.values(record(body.pages)).every(Number.isSafeInteger) ||
        !Object.values(record(body.telemetry)).every((v) => typeof v === 'string')
      )
        throw Error('Invalid preview page or sensor value.')
      pending = { ...body, layout: layoutFrom(body.layout) }
      const active = device
      await (running ??= Promise.resolve().then(() => drain(active)))
      return { ok: true }
    })
  }
}
