import Fastify, { type FastifyInstance } from 'fastify'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { registerPacks } from './packs.ts'
import { registerStore } from './store.ts'
import { Workspace, Cancelled, type DesktopOptions } from './workspace.ts'
export type { DesktopOptions }
export type StudioPreview = (app: FastifyInstance, workspace: Workspace) => void

export function createStudio(
  root = resolve(process.env.GEN5W_WORKSPACE || 'studio/workspaces'),
  desktop?: DesktopOptions,
  preview?: StudioPreview,
) {
  const workspace = new Workspace(root, desktop)
  const app = Fastify({ bodyLimit: 220 * 1024 * 1024 })
  app.addHook('onRequest', async (req, reply) => {
    const origin = req.headers.origin
    if (
      !/^(localhost|127\.0\.0\.1)(:\d+)?$/.test(req.host) ||
      (origin && origin !== 'http://' + req.host) ||
      req.headers['sec-fetch-site'] === 'cross-site'
    )
      return reply.code(403).send({ error: 'Use the local Gen5W Studio address.' })
    reply
      .header('X-Content-Type-Options', 'nosniff')
      .header('Cache-Control', 'no-store')
      .header(
        'Content-Security-Policy',
        req.url.startsWith('/api/')
          ? "default-src 'none'; sandbox"
          : "default-src 'self' data: blob:; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; object-src 'none'",
      )
  })
  app.setErrorHandler((e: Error & { statusCode?: number; code?: string }, _, reply) => {
    if (e instanceof Cancelled) return reply.code(204).send()
    const status = e.statusCode ?? (e.code === 'ENOENT' ? 404 : 400)
    reply.code(status).send({ error: e.message })
  })
  if (!desktop)
    app.get('/', async (_, reply) => reply.type('text/html').send(readFileSync('studio/dist/index.html')))
  registerPacks(app, workspace)
  registerStore(app, workspace)
  preview?.(app, workspace)
  return app
}
