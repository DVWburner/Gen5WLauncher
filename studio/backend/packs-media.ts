import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import { mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { extname, join } from 'node:path'
import sharp from 'sharp'
import { asset, decode, jsonBytes, PackError, maxTotal, type Files } from './packs-archive.ts'
import { slug } from './packs-layout.ts'

const run = promisify(execFile)
function number(raw: unknown, def: number, max: number) {
  const n = Number(raw ?? def)
  if (!Number.isInteger(n) || n < 1 || n > max)
    throw new PackError('Expected a number between 1 and ' + max + '.')
  return n
}

async function video(
  data: Buffer,
  ext: string,
  width: number,
  height: number,
  fps: number,
  quality: number,
  count: number,
) {
  const format = new Map([
    ['.mov', 'mov'],
    ['.mp4', 'mov'],
    ['.m4v', 'mov'],
    ['.webm', 'matroska'],
    ['.mkv', 'matroska'],
    ['.avi', 'avi'],
  ]).get(ext)
  if (!format) throw new PackError('Use GIF, MP4, MOV, WebM, MKV or AVI.')
  const dir = await mkdtemp(join(tmpdir(), 'studio-frames-'))
  try {
    const input = join(dir, 'input' + ext)
    await writeFile(input, data)
    const filter =
      'fps=' +
      fps +
      ',scale=' +
      width +
      ':' +
      height +
      ':force_original_aspect_ratio=increase,crop=' +
      width +
      ':' +
      height
    await run(
      'ffmpeg',
      [
        '-nostdin',
        '-v',
        'error',
        '-protocol_whitelist',
        'file',
        '-f',
        format,
        '-i',
        input,
        '-an',
        '-vf',
        filter,
        '-frames:v',
        String(count),
        '-q:v',
        String(Math.min(12, Math.floor((100 - quality) / 8) + 2)),
        join(dir, 'f_%04d.jpg'),
      ],
      { timeout: 120000 },
    )
    const frames = []
    let total = 0
    for (const name of (await readdir(dir)).filter((n) => /^f_\d+\.jpg$/.test(n)).sort()) {
      const frame = await readFile(join(dir, name))
      total += frame.length
      if (total > maxTotal) throw new PackError('Frame sequence is larger than 150 MiB.')
      frames.push(frame)
    }
    return frames
  } catch (error) {
    if (error instanceof PackError) throw error
    throw new PackError(
      (error as NodeJS.ErrnoException).code === 'ENOENT'
        ? 'Install FFmpeg on PATH to convert video.'
        : 'Video conversion failed. Check the video and FFmpeg installation.',
    )
  } finally {
    await rm(dir, { recursive: true, force: true })
  }
}
async function gif(data: Buffer, width: number, height: number, quality: number, count: number) {
  const { pages = 1 } = await sharp(data).metadata()
  const step = Math.max(1, Math.floor(pages / count))
  let total = 0
  const frames = []
  for (let page = 0; page < pages && frames.length < count; page += step) {
    const frame = await sharp(data, { page, limitInputPixels: 24_000_000 })
      .resize(width, height)
      .jpeg({ quality })
      .toBuffer()
    total += frame.length
    if (total > maxTotal) throw new PackError('Frame sequence is larger than 150 MiB.')
    frames.push(frame)
  }
  return frames
}

export async function convert(body: Record<string, unknown>) {
  const name = String(body.name ?? '')
  const ext = extname(name).toLowerCase()
  const base = slug(name.slice(0, -ext.length))
  const data = decode(body.data)
  const width = number(body.width, body.mode === 'frames' ? 960 : 1920, 4096)
  const height = number(body.height, body.mode === 'frames' ? 360 : 720, 2160)
  const quality = number(body.quality, body.mode === 'frames' ? 82 : 88, 100)
  const files: Files = new Map()
  let path: string
  if (body.mode === 'frames') {
    const fps = number(body.fps, 16, 60)
    const count = number(body.maxFrames, fps * 6, 2400)
    path = 'anim/' + base
    const images =
      ext === '.gif'
        ? await gif(data, width, height, quality, count)
        : await video(data, ext, width, height, fps, quality, count)
    if (!images.length) throw new PackError('No frames were decoded.')
    const frames = images.map((bytes, index) => {
      const file = 'f_' + String(index + 1).padStart(4, '0') + '.jpg'
      files.set(path + '/' + file, bytes)
      return file
    })
    files.set(path + '/frames.json', jsonBytes({ fps, loop: true, frames }))
  } else if (ext === '.svg' || ext === '.ttf' || ext === '.otf' || !body.mode || body.mode === 'raw') {
    path = (ext === '.svg' ? 'icons/' : /^[.]([ot]tf)$/.test(ext) ? 'fonts/' : 'img/') + base + ext
    files.set(path, asset(path, data))
  } else {
    const image = sharp(data, { limitInputPixels: 24_000_000 }).rotate()
    if (body.mode === 'wallpaper') {
      path = 'media/' + base + '.jpg'
      files.set(path, await image.resize(width, height).jpeg({ quality }).toBuffer())
    } else if (body.mode === 'image') {
      const png = /^\.(png|webp|gif|bmp)$/.test(ext)
      const max = number(body.width, 960, 4096)
      path = 'img/' + base + (png ? '.png' : '.jpg')
      const resized = image.resize(max, max, { fit: 'inside', withoutEnlargement: true })
      files.set(path, await (png ? resized.png() : resized.jpeg({ quality: 90 })).toBuffer())
    } else throw new PackError('Unsupported conversion.')
  }
  return { path, files }
}
