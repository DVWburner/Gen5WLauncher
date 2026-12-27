import { randomUUID } from 'node:crypto'
import metadata from '../../package.json' with { type: 'json' }

import {
  existsSync,
  lstatSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { join, resolve, dirname, extname } from 'node:path'
import type { FastifyInstance, FastifyReply } from 'fastify'
import sharp from 'sharp'
import {
  archive,
  asset,
  checkSize,
  contentType,
  decode,
  digest,
  junk,
  maxFile,
  maxTotal,
  PackError,
  parseJson,
  record,
  safePath,
  unzip,
  type Files,
} from './packs-archive.ts'
import { blank, layoutBytes, layoutFrom, referenced, release, slug } from './packs-layout.ts'
import { convert } from './packs-media.ts'

const starter = resolve('android/app/assets/packs/default')
const workspaceKey = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/
const meta = 'layout.json'
function directory(root: string, key: string) {
  if (typeof key !== 'string' || !workspaceKey.test(key)) throw new PackError('Invalid theme key.')
  const dir = join(root, key)
  if (!lstatSync(dir, { throwIfNoEntry: false })?.isDirectory())
    throw new PackError('Theme no longer exists.', 404)
  return dir
}

function filePath(dir: string, name: string) {
  let path = dir
  for (const part of safePath(name).split('/')) {
    path = join(path, part)
    if (lstatSync(path, { throwIfNoEntry: false })?.isSymbolicLink())
      throw new PackError('Symbolic links are not supported.')
  }
  return path
}
function write(dir: string, name: string, data: Buffer) {
  const path = filePath(dir, name)
  mkdirSync(dirname(path), { recursive: true })
  const stage = join(dirname(path), '.' + randomUUID() + '.tmp')
  try {
    writeFileSync(stage, data, { flag: 'wx' })
    renameSync(stage, path)
  } finally {
    rmSync(stage, { force: true })
  }
}
function read(dir: string, name: string) {
  const path = filePath(dir, name)
  const stat = lstatSync(path)
  if (!stat.isFile() || stat.size > maxFile) throw new PackError('Invalid or oversized file: ' + name)
  return readFileSync(path)
}

function names(dir: string, prefix = ''): string[] {
  return readdirSync(join(dir, prefix), { withFileTypes: true }).flatMap((entry) => {
    if (entry.name.startsWith('.') || junk(entry.name)) return []
    const name = prefix + entry.name
    if (entry.isDirectory()) return names(dir, name + '/')
    if (!entry.isFile()) throw new PackError('Unexpected non-file: ' + name)
    safePath(name)
    return [name]
  })
}
function readFiles(dir: string) {
  const files: Files = new Map()
  let total = 0
  for (const name of names(dir)) {
    const bytes = read(dir, name)
    total += bytes.length
    if (total > maxTotal) throw new PackError('Theme exceeds 150 MiB.')
    files.set(name, bytes)
  }
  checkSize(files)
  return files
}
function checkWorkspaceSize(dir: string, updates: Files) {
  const pending = new Map<string, { length: number }>(updates)
  for (const path of names(dir)) {
    if (!pending.has(path)) pending.set(path, { length: lstatSync(filePath(dir, path)).size })
  }
  checkSize(pending)
}
function detail(root: string, key: string) {
  const dir = directory(root, key)
  const data = read(dir, meta)
  return {
    key,
    layout: layoutFrom(parseJson(data)),
    revision: digest(data),
    assets: names(dir)
      .filter((k) => k !== meta)
      .sort(),
  }
}
function snapshot(root: string, key: string, expected?: unknown) {
  const files = readFiles(directory(root, key))
  if (expected !== undefined && expected !== digest(files.get(meta)!))
    throw new PackError('The theme has changed. Reopen it before continuing.', 409)
  return { layout: layoutFrom(parseJson(files.get(meta)!)), assets: files }
}

function prepare(files: Files) {
  const original = files.get(meta)
  if (!original) throw new PackError('Missing layout.json in theme.')
  const layout = layoutFrom(parseJson(original))
  files.set(meta, layoutBytes(layout))
  const manifest = files.get('manifest.json')
  if (manifest) {
    record(parseJson(manifest))
    files.delete('manifest.json')
  }
  for (const [name, bytes] of files) if (name !== meta) files.set(name, asset(name, bytes))
  const known = new Set([...files.keys()].map((name) => name.toLowerCase()))
  for (const name of names(starter, 'icons/'))
    if (!known.has(name.toLowerCase())) files.set(name, read(starter, name))
  checkSize(files)
  return files
}
function create(root: string, groups: Files[]) {
  const staged = groups.map((files) => ({ files: prepare(files), key: randomUUID() }))
  try {
    for (const { files, key } of staged) {
      const dir = join(root, '.' + key)
      mkdirSync(dir)
      for (const [name, bytes] of files) write(dir, name, bytes)
    }
    for (const { key } of staged) renameSync(join(root, '.' + key), join(root, key))
    return detail(root, staged[0].key)
  } finally {
    for (const { key } of staged) rmSync(join(root, '.' + key), { recursive: true, force: true })
  }
}
export async function importPack(root: string, zip: Buffer) {
  return create(root, [await unzip(zip)])
}

function folderImport(input: unknown) {
  const files: Files = new Map()
  for (const [path, data] of Object.entries(record(input))) {
    if (!junk(path)) files.set(safePath(path), decode(data))
  }
  checkSize(files)
  const folders = [...files.keys()]
    .filter((name) => /(^|\/)layout\.json$/.test(name))
    .map((n) => n.slice(0, -meta.length))
  if (!folders.length || folders.length > 64)
    throw new PackError('Choose a folder containing between 1 and 64 themes.')
  const groups = new Map(folders.map((prefix) => [prefix, new Map<string, Buffer>()]))
  for (const [name, bytes] of files) {
    const prefix = folders.find((dir) => name.startsWith(dir))
    if (prefix === undefined) throw new PackError('Unexpected file outside theme: ' + name)
    groups.get(prefix)!.set(name.slice(prefix.length), bytes)
  }
  return [...groups.values()]
}

export async function buildPack(root: string, key: string, thumbnail?: Buffer, expected?: unknown) {
  const { layout, assets } = snapshot(root, key, expected)
  thumbnail ??= assets.get('thumbnail.png')
  if (!thumbnail) {
    const jpg = assets.get('thumbnail.jpg')
    if (!jpg) throw new PackError('Capture a theme thumbnail before exporting.')
    thumbnail = await sharp(jpg, { limitInputPixels: 24_000_000 }).png().toBuffer()
  }
  const { manifest, files } = release(layout, assets, thumbnail)
  return { zip: archive(files), manifest, thumbnail }
}
function installerFile() {
  if (process.env.GEN5W_INSTALLER) return readFileSync(process.env.GEN5W_INSTALLER)
  const name = `gen5w-launcher-${metadata.version}-nemesis.zip`
  const development = join('dist', 'development', name)
  const file = existsSync(development) ? development : join('dist', name)
  if (!existsSync(file))
    throw new PackError(
      'Choose a Gen5W Launcher USB ZIP or run npm run build:android in the source checkout.',
    )
  return readFileSync(file)
}
async function usbZip(body: Record<string, unknown>) {
  const { keys, installer, installerZip, preview } = body
  if (!Array.isArray(keys) || keys.length > 64 || (!keys.length && !installer && !installerZip))
    throw new PackError('Choose themes or a launcher installer.')
  if (preview && keys.length !== 1) throw new PackError('Preview export requires a single theme.')
  const output: Files = new Map()
  if (installer || installerZip) {
    const files = await unzip(installerZip ? decode(installerZip) : installerFile())
    const config = files.get('NEMESIS.data')?.toString() ?? ''
    const path = config.match(/^path\s*=\s*(.+)$/m)?.[1].trim()
    const pkg = path && files.get(path)
    if (
      !/^type=install\s*$/m.test(config) ||
      path !== 'packages/gen5w.launcher.zip' ||
      !pkg ||
      pkg.length < 1024
    )
      throw new PackError('Expected a Gen5W Launcher NEMESIS installer.')
    const inner = await unzip(pkg)
    if (!inner.has('app/Gen5WLauncher.apk') || !inner.has('NEMESIS.data'))
      throw new PackError('Installer does not contain the Gen5W Launcher application.')
    for (const name of ['NEMESIS.data', path, 'README.txt']) {
      const bytes = files.get(name)
      if (bytes) output.set(name, bytes)
    }
  }
  return output
}

function download(reply: FastifyReply, name: string, zip: Buffer) {
  return reply
    .type('application/zip')
    .header('Content-Disposition', 'attachment; filename="' + name + '"')
    .send(zip)
}

export function registerPacks(app: FastifyInstance, root: string) {
  mkdirSync(root, { recursive: true })
  type Params = { Params: { key: string } }
  type Post = Params & { Body: Record<string, unknown> }
  app.get('/api/packs', async () =>
    readdirSync(root, { withFileTypes: true })
      .filter((e) => e.isDirectory() && workspaceKey.test(e.name))
      .map(({ name: key }) => {
        const { name, id } = layoutFrom(parseJson(read(directory(root, key), meta)))
        return { key, name, id }
      })
      .sort((a, b) => a.name.localeCompare(b.name)),
  )
  app.post<{ Body: Record<string, unknown> }>('/api/packs', async (req) => {
    const { starter: useStarter, clone, layout, name, author } = record(req.body)
    const files =
      typeof clone === 'string'
        ? readFiles(directory(root, clone))
        : useStarter
          ? readFiles(starter)
          : new Map<string, Buffer>()
    const theme = layoutFrom(layout ?? (files.has(meta) ? parseJson(files.get(meta)!) : blank()))
    if (typeof name === 'string' && name.trim()) {
      theme.name = name.trim()
      theme.id = slug(theme.name)
    }
    if (typeof author === 'string' && author.trim()) theme.author = author.trim()
    files.set(meta, layoutBytes(theme))
    return create(root, [files])
  })
  app.post('/api/packs/validate', async (req) => ({ layout: layoutFrom(record(req.body).layout) }))
  app.post('/api/packs/import', async (req) => {
    const body = record(req.body)
    return body.zip ? importPack(root, decode(body.zip)) : create(root, folderImport(body.files))
  })
  app.get<Params>('/api/packs/:key', async (req) => detail(root, req.params.key))
  app.put<Post>('/api/packs/:key', async (req) => {
    const dir = directory(root, req.params.key)
    const { revision, layout } = record(req.body)
    if (revision !== undefined && revision !== digest(read(dir, meta)))
      throw new PackError('This theme changed in another window. Reopen the theme to continue.', 409)
    const bytes = layoutBytes(layoutFrom(layout))
    checkWorkspaceSize(dir, new Map([[meta, bytes]]))
    write(dir, meta, bytes)
    return { ok: true, revision: digest(bytes) }
  })
  app.delete<Params>('/api/packs/:key', async (req) => {
    const dir = directory(root, req.params.key)
    renameSync(dir, join(root, '.deleted-' + req.params.key))
    return { ok: true }
  })
  app.get<Params & { Querystring: { path: string } }>('/api/packs/:key/asset', async (req, reply) => {
    const path = req.query.path
    if (typeof path !== 'string') throw new PackError('Asset path required.')
    return reply
      .type(contentType(path))
      .header('Content-Security-Policy', "default-src 'none'; sandbox")
      .send(read(directory(root, req.params.key), path))
  })
  app.post<Post>('/api/packs/:key/asset', async (req) => {
    directory(root, req.params.key)
    const { path, files } = await convert(record(req.body))
    const dir = directory(root, req.params.key)
    const suffix = files.has(path) ? extname(path) : ''
    let next = path
    for (let i = 2; existsSync(filePath(dir, next)); i++)
      next = path.slice(0, path.length - suffix.length) + '_' + i + suffix
    const added: Files = new Map()
    for (const [name, bytes] of files) added.set(next + name.slice(path.length), bytes)
    checkWorkspaceSize(dir, added)
    if (added.size === 1) write(dir, next, added.get(next)!)
    else {
      const stage = join(dir, '.' + randomUUID())
      try {
        for (const [name, bytes] of added) write(stage, name.slice(next.length + 1), bytes)
        const target = filePath(dir, next)
        mkdirSync(dirname(target), { recursive: true })
        renameSync(stage, target)
      } finally {
        rmSync(stage, { recursive: true, force: true })
      }
    }
    return { path: next, assets: detail(root, req.params.key).assets }
  })
  app.post<Post>('/api/packs/:key/clean', async (req) => {
    const { layout, assets } = snapshot(root, req.params.key, req.body?.revision)
    const { files } = referenced(layout, assets)
    const keep = new Set([
      ...names(starter, 'icons/'),
      meta,
      'thumbnail.png',
      'thumbnail.jpg',
      ...files.keys(),
    ])
    const dir = directory(root, req.params.key)
    let deleted = 0,
      freedBytes = 0
    for (const [name, bytes] of assets)
      if (!keep.has(name)) {
        rmSync(filePath(dir, name))
        deleted++
        freedBytes += bytes.length
      }
    return { deleted, freedBytes, assets: detail(root, req.params.key).assets }
  })
  app.get<Params & { Querystring: { revision?: string } }>('/api/packs/:key/folder', async (req, reply) => {
    const { layout, assets } = snapshot(root, req.params.key, req.query.revision)
    return download(reply, slug(layout.id) + '-folder.zip', archive(assets))
  })
  app.post<Post>('/api/packs/:key/export', async (req, reply) => {
    const png = req.body?.thumbnail
    const {
      zip,
      manifest: { theme },
    } = await buildPack(root, req.params.key, png ? decode(png) : undefined, req.body?.revision)
    return download(
      reply,
      theme.id + '_v' + theme.version.replace(/[^a-zA-Z0-9._-]/g, '_') + '_r' + theme.revision + '.zip',
      zip,
    )
  })
  app.post('/api/packs/usb', async (req, reply) => {
    const body = record(req.body)
    const output = await usbZip(body)
    for (const key of body.keys as string[]) {
      const { layout, assets } = snapshot(root, key, body.active === key ? body.revision : undefined)
      const prefix = body.preview ? 'Gen5WLauncher/pack/' : 'Gen5WLauncher/packs/' + slug(layout.id) + '/'
      if (output.has(prefix + meta))
        throw new PackError('Multiple themes use ID ' + layout.id + '. Choose a unique ID for each.')
      const selected = referenced(layout, assets)
      output.set(prefix + meta, layoutBytes(selected.layout))
      const thumbnail = assets.has('thumbnail.png') ? 'thumbnail.png' : 'thumbnail.jpg'
      if (assets.has(thumbnail)) output.set(prefix + thumbnail, assets.get(thumbnail)!)
      for (const [name, data] of selected.files) output.set(prefix + name, data)
      checkSize(output)
    }
    return download(reply, 'Gen5WLauncher-USB.zip', archive(output))
  })
}
