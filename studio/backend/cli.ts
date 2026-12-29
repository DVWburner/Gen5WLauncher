import { createReadStream, readFileSync, statSync } from 'node:fs'
import { open, rm } from 'node:fs/promises'
import { request as send, type IncomingMessage } from 'node:http'
import { basename } from 'node:path'
import { isatty } from 'node:tty'
import { buffer } from 'node:stream/consumers'
import { cliConnection } from './cli-socket.ts'
import { workspaceKey, type LayoutNode, type Pack } from '../shared/model.ts'
import { maxFile, maxText, maxTotal, PackError, record } from './packs-archive.ts'

const commands = [
  'help',
  'list',
  'get KEY [--layer ID]',
  'layers KEY',
  'create NAME',
  'import THEME.zip',
  'asset KEY FILE',
  'patch KEY REVISION [--layer ID] < patch.json',
  'validate KEY',
  'validate < layout.json',
  'usb KEY OUTPUT.zip',
]

async function request(profile: string, path = '', method = 'GET', body?: object) {
  const response = await new Promise<IncomingMessage>((resolve, reject) => {
    const { socketPath, token } = cliConnection(profile)
    const req = send(
      {
        socketPath,
        method,
        path: '/api/packs' + path,
        headers: {
          host: 'localhost',
          'x-studio-token': token,
          ...(body && { 'content-type': 'application/json' }),
        },
      },
      resolve,
    )
    req.on('error', reject)
    req.end(JSON.stringify(body))
  }).catch(() => {
    throw Error('Cannot reach Studio. Open Studio and enable CLI access in Settings.')
  })
  const bytes = await buffer(response)
  if (response.statusCode === 204) throw Error('Folder selection cancelled.')
  if (response.statusCode !== 200)
    throw new PackError(JSON.parse(bytes.toString()).error || response.statusMessage, response.statusCode)
  return { json: () => JSON.parse(bytes.toString()), bytes, type: response.headers['content-type'] }
}

async function input() {
  if (isatty(0)) throw Error('Pipe a JSON object to stdin.')
  const chunks: Buffer[] = []
  let size = 0
  for await (const chunk of createReadStream('', { fd: 0, autoClose: false })) {
    size += chunk.length
    if (size > maxText) throw Error('JSON input exceeds 8 MiB.')
    chunks.push(chunk)
  }
  const source = new TextDecoder('utf-8', { fatal: true }).decode(Buffer.concat(chunks))
  const data = record(
    JSON.parse(source, (key, value) => {
      if (['__proto__', 'constructor', 'prototype'].includes(key)) throw Error('Unsafe JSON key: ' + key)
      if (typeof value === 'number' && !Number.isFinite(value)) throw Error('Expected a finite number.')
      return value
    }),
  )
  if (!Object.keys(data).length) throw Error('Expected a nonempty JSON object.')
  return data
}

function merge(target: unknown, patch: Record<string, unknown>) {
  const data = record(target)
  for (const [key, value] of Object.entries(patch)) {
    if (value === null) delete data[key]
    else if (typeof value === 'object' && !Array.isArray(value)) {
      data[key] ??= {}
      merge(data[key], record(value))
    } else data[key] = value
  }
}

function* layers(node: LayoutNode, parent?: string): Generator<{ node: LayoutNode; parent?: string }> {
  yield { node, parent }
  for (const child of node.children ?? []) yield* layers(child, node.id)
}

function upload(file: string, limit: number) {
  const stat = statSync(file)
  if (!stat.isFile() || stat.size > limit) throw Error('Invalid or oversized file: ' + file)
  return readFileSync(file, 'base64')
}

async function exportZip(output: string, bytes: Buffer) {
  const file = await open(output, 'wx')
  try {
    await file.writeFile(bytes).finally(() => file.close())
  } catch (error) {
    await rm(output, { force: true })
    throw error
  }
}

async function run([command = 'help', key, ...args]: string[], profile: string) {
  const usage = Error('Invalid arguments. Run npm run --silent studio -- help.')
  if (key === undefined) {
    if (command === 'help' || command === '--help')
      return {
        commands,
        usage:
          'Open Studio and enable CLI access in Settings. Choose an empty folder in Studio for create or import. Use the key from list and the latest revision string from get or layers.',
        patch:
          'Read one JSON object from stdin. Merge objects, replace arrays, and remove properties with null.',
      }
    if (command === 'list') return (await request(profile)).json()
    if (command === 'validate')
      return (await request(profile, '/validate', 'POST', { layout: await input() })).json()
    throw usage
  }
  if (command === 'create' || command === 'import') {
    if (!key.trim() || args.length) throw usage
    const response =
      command === 'create'
        ? await request(profile, '', 'POST', { starter: true, name: key })
        : await request(profile, '/import', 'POST', { zip: upload(key, maxTotal) })
    const pack: Pack = response.json()
    return { key: pack.key, revision: pack.revision, name: pack.layout.name, id: pack.layout.id }
  }
  if (!workspaceKey.test(key)) throw Error('Expected a theme key.')
  const path = '/' + key
  if (command === 'asset') {
    const [file] = args
    if (!file || args.length !== 1) throw usage
    const response = await request(profile, path + '/asset', 'POST', {
      name: basename(file),
      data: upload(file, maxFile),
    })
    return { key, path: response.json().path }
  }
  if (command === 'usb') {
    const [output] = args
    if (args.length !== 1 || !/\.zip$/i.test(output)) throw usage
    const { revision }: Pack = (await request(profile, path)).json()
    const result = await request(profile, '/usb', 'POST', { keys: [key], active: key, revision })
    if (result.type !== 'application/zip') throw Error('Expected a USB ZIP.')
    await exportZip(output, result.bytes)
    return { key, revision, output }
  }
  if (!['get', 'layers', 'validate', 'patch'].includes(command)) throw usage
  const revision = command === 'patch' ? args.shift() : undefined
  if (command === 'patch' && (!revision || revision === '--layer'))
    throw Error('Use the revision string from get or layers.')
  const [flag, id] = args
  if (
    args.length &&
    (args.length !== 2 || flag !== '--layer' || !id?.trim() || !['get', 'patch'].includes(command))
  )
    throw usage

  const pack: Pack = (await request(profile, path)).json()
  const { layout } = pack
  if (command === 'validate') return { key, revision: pack.revision, ok: true }
  if (command === 'layers') {
    const entries = Array.from(layers(layout.root), ({ node, parent }) => {
      const { id, kind, layout, title, pageTitle } = node
      return { id, parent, kind, layout, title, pageTitle }
    })
    return { key, revision: pack.revision, layers: entries }
  }
  if (command === 'patch' && revision !== pack.revision)
    throw new PackError('Theme changed. Get the current revision before patching.', 409)
  const layer = id ? Array.from(layers(layout.root)).find(({ node }) => node.id === id)?.node : undefined
  if (id && !layer) throw Error('Unknown layer: ' + id)
  if (command === 'get') return layer ? { key, revision: pack.revision, layer } : pack

  merge(layer ?? layout, await input())
  return (await request(profile, path, 'PUT', { revision, layout })).json()
}

export async function runCli(args: string[], profile: string) {
  try {
    const result = await run(args, profile)
    await print(process.stdout, result)
    return 0
  } catch (e) {
    const error = e instanceof Error ? e.message : String(e)
    const status = e instanceof PackError ? e.statusCode : undefined
    await print(process.stderr, { error, status })
    return 1
  }
}

function print(stream: NodeJS.WriteStream, data: unknown) {
  return new Promise<void>((resolve) => stream.write(JSON.stringify(data) + '\n', () => resolve()))
}
