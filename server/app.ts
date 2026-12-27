import Fastify from 'fastify'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { registerPacks } from './packs.ts'
import { registerStore } from './store.ts'

export function createStudio(root = resolve(process.env.GEN5W_WORKSPACE || 'studio/workspaces')) {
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
    const status = e.statusCode ?? (e.code === 'ENOENT' ? 404 : 400)
    reply.code(status).send({ error: e.message })
  })
  app.get('/', async (_, reply) => reply.type('text/html').send(readFileSync('studio/dist/index.html')))
  registerPacks(app, root)
  registerStore(app, root)
  return app
}
