import { createHash } from 'node:crypto'
import { buffer } from 'node:stream/consumers'
import { crc32 } from 'node:zlib'
import { fromBufferPromise } from 'yauzl'
import { SaxesParser } from 'saxes'
import { zipSync } from 'fflate'

export type Files = Map<string, Buffer>
export const maxText = 8 * 1024 * 1024,
  maxFile = 25 * 1024 * 1024,
  maxTotal = 150 * 1024 * 1024,
  maxEntries = 2500

export class PackError extends Error {
  constructor(
    message: string,
    readonly statusCode = 400,
  ) {
    super(message)
  }
}
export const digest = (data: Buffer) => createHash('sha256').update(data).digest('hex')
export function decode(data: unknown) {
  if (typeof data !== 'string') throw new PackError('Missing file data.')
  const bytes = Buffer.from(data.replace(/^data:[^,]*;base64,/, ''), 'base64')
  if (!bytes.length || bytes.length > maxTotal)
    throw new PackError('Choose a file between 1 byte and 150 MiB.')
  return bytes
}
export function parseJson(data: Buffer): unknown {
  try {
    return JSON.parse(data.toString('utf8').replace(/^\uFEFF/, ''))
  } catch {
    throw new PackError('Invalid JSON document.')
  }
}
export function record(v: unknown): Record<string, unknown> {
  if (typeof v !== 'object' || v === null || Array.isArray(v)) throw new PackError('Expected a JSON object.')
  return v as Record<string, unknown>
}
export function jsonBytes(data: unknown) {
  const escaped = JSON.stringify(data, null, 2)
    .replace(/\\["\\]/g, (escaped) => (escaped === '\\"' ? '\\u0022' : escaped))
    .replace(
      /[&+<>'\x60\u007f-\uffff]/g,
      (c) => '\\u' + c.charCodeAt(0).toString(16).toUpperCase().padStart(4, '0'),
    )
  return Buffer.from(escaped + '\n')
}

export function safePath(name: string) {
  const parts = name.split('/')
  if (
    name.length > 512 ||
    parts.length > 32 ||
    name.includes('..') ||
    /[<>:"\\|?*\x00-\x1f]/.test(name) ||
    parts.some(
      (p) => !p || p.startsWith('.') || /[. ]$/.test(p) || /^(con|aux|prn|nul|com\d|lpt\d)(\.|$)/i.test(p),
    )
  )
    throw new PackError('Invalid archive path: ' + name)
  return name
}
export const junk = (name: string) => /(^|\/)(__MACOSX(\/|$)|\._[^/]+$|\.DS_Store$|Thumbs\.db$)/i.test(name)
export function checkSize(files: ReadonlyMap<string, { length: number }>) {
  let size = 0
  const seen = new Set<string>()
  if (files.size > maxEntries) throw new PackError('Archive exceeds 2500 entries.')
  for (const [name, bytes] of files) {
    const key = safePath(name).normalize().toLowerCase()
    if (/\.(svg|json)$/.test(key) && bytes.length > maxText)
      throw new PackError('Launcher text files cannot exceed 8 MiB: ' + name)
    if (seen.has(key)) throw new PackError('Duplicate file: ' + name)
    seen.add(key)
    size += bytes.length
    if (bytes.length > maxFile || size > maxTotal)
      throw new PackError('Limit is 25 MiB per file and 150 MiB total.')
  }
}
export async function unzip(data: Buffer): Promise<Files> {
  const files: Files = new Map()
  let size = 0
  try {
    const zip = await fromBufferPromise(data, { lazyEntries: true, strictFileNames: true })
    try {
      if (zip.entryCount > maxEntries) throw new PackError('Archive exceeds 2500 entries.')
      for await (const entry of zip.eachEntry()) {
        const name = entry.fileName
        if (junk(name) || name.endsWith('/')) continue
        safePath(name)
        if (files.has(name) || entry.externalFileAttributes >>> 28 === 10)
          throw new PackError('Duplicate file or symlink: ' + name)
        size += entry.uncompressedSize
        if (size > maxTotal || entry.uncompressedSize > maxFile)
          throw new PackError('Limit is 25 MiB per file and 150 MiB total.')
        const bytes = await buffer(await zip.openReadStreamPromise(entry))
        if (crc32(bytes) !== entry.crc32 || bytes.length !== entry.uncompressedSize)
          throw new PackError('Corrupt ZIP entry: ' + name)
        files.set(name, bytes)
      }
    } finally {
      zip.close()
    }
    checkSize(files)
    return files
  } catch (error) {
    if (error instanceof PackError) throw error
    throw new PackError('Cannot read the ZIP archive.')
  }
}
export function archive(files: Files) {
  checkSize(files)
  return Buffer.from(zipSync(Object.fromEntries(files), { level: 6 }))
}

const types: Record<string, string> = {
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  gif: 'image/gif',
  svg: 'image/svg+xml',
  webp: 'image/webp',
  otf: 'font/otf',
  ttf: 'font/ttf',
  json: 'application/json',
}
export function contentType(name: string) {
  safePath(name)
  const ext = name.slice(name.lastIndexOf('.') + 1).toLowerCase()
  if (
    !Object.hasOwn(types, ext) ||
    !(/^(img|media|anim|icons|fonts)\//i.test(name) || /^thumbnail\.(png|jpg)$/.test(name)) ||
    (ext === 'json' && !/^anim\/(?:.+\/)?frames\.json$/i.test(name)) ||
    /^fonts\//i.test(name) !== /^(ttf|otf)$/.test(ext)
  )
    throw new PackError('Unsupported asset path: ' + name)
  return types[ext]
}
function svg(data: Buffer) {
  const source = data.toString('utf8')
  if (/javascript:|data:text\/html|<!ENTITY/i.test(source)) throw new PackError('Unsafe SVG directive.')
  const clean = source.replace(/<!DOCTYPE\b[^>\[]*>/gi, '')
  const parser = new SaxesParser({ xmlns: true })
  let root = true
  parser.on('opentag', (tag) => {
    if (
      (root && tag.local.toLowerCase() !== 'svg') ||
      /^(script|foreignobject|iframe|object|embed)$/i.test(tag.local)
    )
      throw new PackError('Unsafe SVG element.')
    root = false
    for (const attr of Object.values(tag.attributes)) {
      if (/^on/i.test(attr.local) || /javascript:|data:text\/html/i.test(attr.value))
        throw new PackError('Unsafe SVG attribute.')
    }
  })
  parser.on('doctype', () => {
    throw new PackError('Unsafe SVG declaration.')
  })
  try {
    parser.write(clean).close()
  } catch {
    throw new PackError('Invalid or unsafe SVG.')
  }
  return clean === source ? data : Buffer.from(clean.trimStart())
}
export function asset(name: string, data: Buffer) {
  if (data.length > maxFile) throw new PackError('Asset exceeds 25 MiB.')
  switch (contentType(name)) {
    case 'application/json': {
      const frames = record(parseJson(data)).frames
      if (Array.isArray(frames) && frames.every((f) => typeof f === 'string' && safePath(f))) return data
      break
    }
    case 'image/svg+xml':
      return svg(data)
    case 'image/jpeg':
      if (data.subarray(0, 3).toString('hex') === 'ffd8ff') return data
      break
    case 'image/png':
      if (data.subarray(0, 8).toString('hex') === '89504e470d0a1a0a') return data
      break
    case 'image/webp':
      if (data.toString('ascii', 0, 4) === 'RIFF' && data.toString('ascii', 8, 12) === 'WEBP') return data
      break
    case 'image/gif':
      if (/^GIF8[79]a$/.test(data.toString('ascii', 0, 6))) return data
      break
    case 'font/ttf':
    case 'font/otf':
      if (/^(OTTO|true|typ1|\x00\x01\x00\x00)$/.test(data.toString('latin1', 0, 4))) return data
  }
  throw new PackError('Invalid file contents: ' + name)
}
