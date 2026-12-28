import { createHash } from 'node:crypto'
import type { FastifyInstance } from 'fastify'
import type { Workspace } from './workspace.ts'
import { buildPack, importPack } from './packs.ts'

const base = new URL('https://market.ioniqthemes.com/')
export function storeURL(path: string) {
  const uri = new URL(path, base)
  if (uri.origin !== base.origin || uri.username || uri.password)
    throw Error('Only Gen5W Theme Store links are allowed.')
  return uri
}
async function request(path: string, init: RequestInit = {}, limit = 8 * 1024 * 1024) {
  const res = await fetch(storeURL(path), { ...init, redirect: 'error', signal: AbortSignal.timeout(90_000) })
  const bytes: Buffer[] = []
  let size = 0
  if (res.body)
    for await (const chunk of res.body) {
      size += chunk.byteLength
      if (size > limit) throw Error('Store response exceeds size limit.')
      bytes.push(Buffer.from(chunk))
    }
  const body = Buffer.concat(bytes)
  if (!res.ok) {
    let message
    try {
      message = JSON.parse(body.toString()).error
    } catch {}
    throw Object.assign(Error(message || 'Theme Store returned ' + res.status), { statusCode: res.status })
  }
  return body
}
type CatalogItem = {
  id: string
  downloadUrl: string
  thumbnailUrl?: string
  sha256?: string
  fileSizeBytes?: number
}
export function registerStore(app: FastifyInstance, root: Workspace) {
  const auth = (token?: string): Record<string, string> => (token ? { authorization: token } : {})
  app.get<{ Querystring: { category?: string; q?: string } }>('/api/store', async (req) => {
    const query = new URLSearchParams({
      sort: 'newest',
      category: req.query.category || '',
      q: req.query.q || '',
    })
    const init = { headers: auth(req.headers.authorization) }
    const body = await request('/api/v1/themes?' + query, init).catch((e) => {
      if (e.statusCode === 404) return request('/?' + query, init)
      throw e
    })
    const raw = JSON.parse(body.toString())
    const themes: CatalogItem[] = Array.isArray(raw) ? raw : (raw.themes ?? raw.items ?? raw.data)
    if (!Array.isArray(themes)) throw Error('The store returned an invalid catalog.')
    return { categories: raw.categories || [], themes: themes.filter((t) => t?.id && t.downloadUrl) }
  })
  app.post<{ Params: { action: string }; Body: { username: string; password: string } }>(
    '/api/store/auth/:action',
    async (req) => {
      if (!['register', 'login'].includes(req.params.action)) throw Error('Unknown account action.')
      const { username, password } = req.body
      const body = await request('/api/v1/auth/' + req.params.action, {
        method: 'POST',
        body: JSON.stringify({ username, password }),
        headers: { 'content-type': 'application/json' },
      })
      return JSON.parse(body.toString())
    },
  )
  app.get<{ Querystring: { path: string } }>('/api/store/thumbnail', async (req, reply) => {
    const url = storeURL(req.query.path)
    if (!url.pathname.startsWith('/thumbnails/')) throw Error('Invalid thumbnail.')
    return reply.type('image/png').send(await request(url.href))
  })
  app.post<{ Body: CatalogItem }>('/api/store/download', async (req) => {
    const { downloadUrl, sha256, fileSizeBytes } = req.body
    const zip = await request(downloadUrl, {}, 150 * 1024 * 1024)
    if (
      (fileSizeBytes && fileSizeBytes !== zip.length) ||
      (sha256 && createHash('sha256').update(zip).digest('hex') !== sha256.toLowerCase())
    )
      throw Error('Download did not match the catalog.')
    return importPack(root, zip, 'download')
  })
  app.post<{ Body: { key: string; thumbnail: string; revision: string } }>(
    '/api/store/publish',
    async (req) => {
      if (!req.headers.authorization) throw Error('Sign in first.')
      const { zip, thumbnail, manifest } = await buildPack(
        root,
        req.body.key,
        Buffer.from(req.body.thumbnail.split(',').pop()!, 'base64'),
        req.body.revision,
      )
      const form = new FormData()
      form.append('package', new Blob([Uint8Array.from(zip)], { type: 'application/zip' }), 'theme.zip')
      form.append('thumbnail', new Blob([Uint8Array.from(thumbnail)], { type: 'image/png' }), 'thumbnail.png')
      form.append('metadata', JSON.stringify(manifest.theme))
      const result = await request('/api/v1/themes', {
        method: 'POST',
        headers: auth(req.headers.authorization),
        body: form,
      })
      return JSON.parse(result.toString())
    },
  )
  app.delete<{ Params: { id: string } }>('/api/store/:id', async (req) => {
    if (!req.headers.authorization || !/^[a-z0-9_-]+$/i.test(req.params.id))
      throw Error('Invalid theme or session.')
    await request('/api/v1/themes/' + req.params.id, {
      method: 'DELETE',
      headers: auth(req.headers.authorization),
    })
    return { ok: true }
  })
}
