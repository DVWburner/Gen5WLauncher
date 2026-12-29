import { createHash, randomUUID } from 'node:crypto'
import { once } from 'node:events'
import { existsSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { Socket } from 'node:net'
import { join } from 'node:path'
import type { FastifyInstance } from 'fastify'

const routes = new Set([
  'GET /api/packs',
  'POST /api/packs',
  'GET /api/packs/:key',
  'PUT /api/packs/:key',
  'POST /api/packs/:key/asset',
  'POST /api/packs/import',
  'POST /api/packs/validate',
  'POST /api/packs/usb',
])

function socketPath(token: string) {
  const id = createHash('sha256').update(token).digest('hex')
  return process.platform === 'win32' ? '\\\\.\\pipe\\gen5w-' + id : '/tmp/gen5w-' + id + '.sock'
}

export function cliConnection(profile: string) {
  const token = readFileSync(join(profile, 'cli.token'), 'utf8')
  return { socketPath: socketPath(token), token }
}

export async function registerCli(
  studio: FastifyInstance,
  profile: string,
  sessionOnly = false,
  projectChanged?: (key: string) => void,
) {
  const preference = join(profile, 'cli.enabled')
  const file = join(profile, 'cli.token')
  const server = studio.server
  let token: string | undefined
  let changing = false
  let startupError: string | undefined

  studio.addHook('onRequest', async (req, reply) => {
    if (!(req.raw.socket instanceof Socket)) return
    if (
      !token ||
      req.headers['x-studio-token'] !== token ||
      !routes.has(req.method + ' ' + req.routeOptions.url)
    )
      return reply.code(403).send({ error: 'Forbidden' })
  })

  studio.addHook('preSerialization', async (req, reply, payload) => {
    if (req.raw.socket instanceof Socket && reply.statusCode === 200) {
      const route = req.method + ' ' + req.routeOptions.url
      if (route === 'PUT /api/packs/:key' || route === 'POST /api/packs/:key/asset')
        projectChanged?.((req.params as { key: string }).key)
    }
    return payload
  })

  function stop() {
    token = undefined
    if (server.listening) {
      server.close()
      server.closeAllConnections()
    }
    rmSync(file, { force: true })
  }

  async function start() {
    const next = randomUUID()
    server.listen(socketPath(next))
    await once(server, 'listening')
    writeFileSync(file, next, { mode: 0o600, flag: 'wx' })
    token = next
  }

  studio.addHook('onClose', async () => stop())
  const status = () => ({ enabled: !!token, error: startupError })
  studio.get('/api/settings/cli', async () => status())
  studio.put<{ Body: { enabled: boolean } }>('/api/settings/cli', async (req, reply) => {
    const enabled = req.body?.enabled
    if (typeof enabled !== 'boolean') throw Error('Expected a CLI access setting.')
    if (changing) return reply.code(409).send({ error: 'CLI access is changing. Try again.' })
    changing = true
    try {
      if (enabled) {
        if (!token) await start()
        if (!existsSync(preference)) writeFileSync(preference, '', { mode: 0o600, flag: 'wx' })
      } else {
        rmSync(preference, { force: true })
        stop()
      }
      startupError = undefined
      return status()
    } catch (error) {
      if (enabled) stop()
      throw error
    } finally {
      changing = false
    }
  })

  await studio.ready()
  try {
    rmSync(file, { force: true })
    if (sessionOnly || existsSync(preference)) await start()
  } catch (error) {
    if (server.listening) server.close()
    startupError = 'Could not start CLI access. ' + String(error)
  }
}
