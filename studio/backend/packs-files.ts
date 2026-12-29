import { randomUUID } from 'node:crypto'
import {
  type Stats,
  existsSync,
  lstatSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { join, dirname, extname } from 'node:path'
import {
  asset,
  checkSize,
  contentType,
  digest,
  junk,
  maxFile,
  maxTotal,
  PackError,
  parseJson,
  safePath,
  type Files,
} from './packs-archive.ts'
import { layoutFrom, layoutBytes } from './packs-layout.ts'
import type { Workspace } from './workspace.ts'

export const meta = 'layout.json'

function rejectLink(stat?: Stats) {
  if (stat?.isSymbolicLink()) throw new PackError('Symbolic links are not supported.')
}
function resolvePath(dir: string, name: string) {
  const parts = safePath(name).split('/')
  const file = parts.pop()!
  for (const part of parts) {
    dir = join(dir, part)
    rejectLink(lstatSync(dir, { throwIfNoEntry: false }))
  }
  return join(dir, file)
}
function existingFile(dir: string, name: string) {
  const path = resolvePath(dir, name)
  const stat = lstatSync(path)
  rejectLink(stat)
  return { path, stat }
}
function targetPath(dir: string, name: string) {
  const path = resolvePath(dir, name)
  rejectLink(lstatSync(path, { throwIfNoEntry: false }))
  return path
}
function write(dir: string, name: string, data: Buffer) {
  const path = targetPath(dir, name)
  mkdirSync(dirname(path), { recursive: true })
  const stage = join(dirname(path), '.' + randomUUID() + '.tmp')
  try {
    writeFileSync(stage, data, { flag: 'wx' })
    renameSync(stage, path)
  } finally {
    rmSync(stage, { force: true })
  }
}
export function read(dir: string, name: string) {
  const { path, stat } = existingFile(dir, name)
  if (!stat.isFile() || stat.size > maxFile) throw new PackError('Invalid or oversized file: ' + name)
  return readFileSync(path)
}

function names(dir: string, prefix = ''): string[] {
  return readdirSync(join(dir, prefix), { withFileTypes: true }).flatMap((entry) => {
    if (entry.name.startsWith('.') || junk(entry.name)) return []
    const name = prefix + entry.name
    if (entry.isDirectory()) {
      if (!prefix && !/^(img|media|anim|icons|fonts)$/i.test(name)) return []
      if (existsSync(join(dir, name, meta))) return []
      return names(dir, safePath(name) + '/')
    }
    if (!entry.isFile()) throw new PackError('Unexpected non-file: ' + name)
    if (name !== meta) {
      try {
        contentType(name)
      } catch {
        return []
      }
    }
    return [name]
  })
}
export function readFiles(dir: string, scan?: { paths: string[]; data: Buffer }) {
  const files: Files = new Map()
  let total = 0
  for (const name of scan?.paths ?? names(dir)) {
    const bytes = scan && name === meta ? scan.data : read(dir, name)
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
    if (!pending.has(path)) pending.set(path, { length: existingFile(dir, path).stat.size })
  }
  checkSize(pending)
}
function missingIcons(paths: Iterable<string>, starter: string) {
  const known = new Set(Array.from(paths, (name) => name.toLowerCase()))
  return names(starter, 'icons/').filter((name) => !known.has(name.toLowerCase()))
}
export function includeIcons(files: Files, starter: string) {
  for (const name of missingIcons(files.keys(), starter)) files.set(name, read(starter, name))
}
export function detail(dir: string, key: string, starter?: string, mode: 'inspect' | 'open' = 'inspect') {
  const paths = names(dir)
  const assets = paths.filter((name) => name !== meta)
  if (starter) assets.push(...missingIcons(paths, starter))
  const data = read(dir, meta)
  const layout = layoutFrom(parseJson(data))
  if (mode === 'open') {
    for (const [name, bytes] of readFiles(dir, { paths, data })) if (name !== meta) asset(name, bytes)
  }
  return { key, layout, revision: digest(data), assets: assets.sort() }
}
export function snapshot(root: Workspace, key: string, expected?: unknown) {
  const files = readFiles(root.directory(key))
  const data = files.get(meta)
  if (!data) throw new PackError('Missing layout.json in theme.')
  if (expected !== undefined && expected !== digest(data))
    throw new PackError('The theme has changed. Reopen it before continuing.', 409)
  includeIcons(files, root.starter)
  return { layout: layoutFrom(parseJson(data)), assets: files }
}

export function assetDirectory(dir: string, path: string, starter: string) {
  const builtin =
    path.startsWith('icons/') && !existsSync(targetPath(dir, path)) && names(starter, 'icons/').includes(path)

  return builtin ? starter : dir
}

export function saveLayout(dir: string, revision: unknown, layout: unknown) {
  if (revision !== undefined && revision !== digest(read(dir, meta)))
    throw new PackError('This theme changed in another window. Reopen the theme to continue.', 409)
  const bytes = layoutBytes(layoutFrom(layout))
  checkWorkspaceSize(dir, new Map([[meta, bytes]]))
  write(dir, meta, bytes)
  return { ok: true, revision: digest(bytes) }
}

export function saveAsset(dir: string, path: string, files: Files) {
  const suffix = files.has(path) ? extname(path) : ''
  let next = path
  for (let i = 2; existsSync(targetPath(dir, next)); i++)
    next = path.slice(0, path.length - suffix.length) + '_' + i + suffix
  const added: Files = new Map()
  for (const [name, bytes] of files) added.set(next + name.slice(path.length), bytes)
  checkWorkspaceSize(dir, added)
  if (added.size === 1) write(dir, next, added.get(next)!)
  else {
    const stage = join(dir, '.' + randomUUID())
    try {
      for (const [name, bytes] of added) write(stage, name.slice(next.length + 1), bytes)
      const target = targetPath(dir, next)
      mkdirSync(dirname(target), { recursive: true })
      renameSync(stage, target)
    } finally {
      rmSync(stage, { recursive: true, force: true })
    }
  }

  return next
}

export function cleanFiles(dir: string, assets: Files, files: Files, starter: string) {
  const keep = new Set([...names(starter, 'icons/'), meta, 'thumbnail.png', 'thumbnail.jpg', ...files.keys()])
  let deleted = 0,
    freedBytes = 0
  for (const [name, bytes] of assets)
    if (!keep.has(name)) {
      rmSync(targetPath(dir, name))
      deleted++
      freedBytes += bytes.length
    }

  return { deleted, freedBytes }
}
