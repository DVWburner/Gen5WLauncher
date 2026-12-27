import assert from 'node:assert/strict'
import { mock } from 'node:test'
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, relative } from 'node:path'
import Fastify from 'fastify'
import { buildPack, importPack, registerPacks } from '../../studio/backend/packs.ts'
import { unzip, digest } from '../../studio/backend/packs-archive.ts'

const [desktopZip, input, output] = process.argv.slice(2)
if (!desktopZip || !input)
  throw new Error(
    'Usage: node --import tsx tests/studio/packs-compare.ts <desktop-output.zip> <original-theme.zip|--starter> [output.zip]',
  )
const original = await unzip(readFileSync(desktopZip))
const stamp = JSON.parse(original.get('layout.json')!.toString()).updatedAt
const root = mkdtempSync(join(tmpdir(), 'studio-compare-'))
const app = Fastify()
registerPacks(app, root)
try {
  const { key } =
    input === '--starter'
      ? (await app.inject({ method: 'POST', url: '/api/packs', payload: { starter: true } })).json()
      : await importPack(root, readFileSync(input))
  mock.timers.enable({ apis: ['Date'], now: new Date(stamp) })
  const { zip } = await buildPack(root, key, original.get('thumbnail.png'))
  const actual = await unzip(zip)
  const paths = [...original.keys()]
  assert.deepEqual([...actual.keys()], paths, 'ZIP entries or their order differ.')
  for (const path of paths)
    assert.equal(
      digest(actual.get(path)!),
      digest(original.get(path)!),
      path + ' differs from the desktop export',
    )
  const dir = process.env.DESKTOP_USB_THEME
  if (dir) {
    const response = await app.inject({
      method: 'POST',
      url: '/api/packs/usb',
      payload: { keys: [key], preview: true },
    })
    assert.equal(response.statusCode, 200)
    const files = await unzip(response.rawPayload)
    const desktop = readdirSync(dir, { recursive: true, withFileTypes: true }).filter((f) => f.isFile())
    assert.equal(files.size, desktop.length, 'Different USB file counts')
    for (const file of desktop) {
      const path = join(file.parentPath, file.name)
      const name: string = 'Gen5WLauncher/pack/' + relative(dir, path).replaceAll('\\', '/')
      assert.ok(files.has(name), name)
      assert.equal(digest(files.get(name)!), digest(readFileSync(path)), name)
    }
    console.log('Matched all ' + files.size + ' USB files.')
  }
  if (output) writeFileSync(output, zip, { flag: 'wx' })
  console.log(
    desktopZip +
      ': ' +
      paths.length +
      '/' +
      paths.length +
      ' entries match the desktop export with its thumbnail and timestamp.',
  )
} finally {
  mock.timers.reset()
  await app.close()
  rmSync(root, { recursive: true, force: true })
}
