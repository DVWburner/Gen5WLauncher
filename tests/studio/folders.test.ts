import assert from 'node:assert/strict'
import {
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  realpathSync,
  renameSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { test, type TestContext } from 'node:test'
import { zipSync, unzipSync } from 'fflate'
import { createStudio, type DesktopOptions } from '../../studio/backend/app.ts'
import { blank } from '../../studio/backend/packs-layout.ts'

function fixture(t: TestContext) {
  const base = mkdtempSync(join(tmpdir(), 'studio-folders-'))
  const folder = (name: string) => {
    const path = join(base, name)
    mkdirSync(path)
    return path
  }
  const state = folder('state')
  const choices: (string | undefined)[] = []
  const calls: string[] = []
  const options: DesktopOptions = {
    starter: resolve('android/app/assets/packs/default'),
    openFolder: async (path) => {
      calls.push(path)
    },
    chooseFolder: async (purpose) => {
      calls.push(purpose)
      return choices.shift()
    },
  }
  const app = createStudio(state, options)
  const post = (url: string, payload: Record<string, unknown> = {}) =>
    app.inject({ method: 'POST', url: '/api/' + url, payload })
  t.after(async () => {
    await app.close()
    rmSync(base, { recursive: true, force: true })
  })
  return { state, folder, app, post, choices, calls, options }
}

test('desktop saves directly into the chosen folder and reopens it by opaque key', async (t) => {
  const { state, folder, app, post, choices, calls, options } = fixture(t)
  const selected = folder('My theme')
  const other = folder('Other')
  assert.deepEqual((await app.inject('/api/packs')).json(), [])
  assert.deepEqual(calls, [])
  choices.push(selected, other)
  const created = await post('packs', { starter: true, path: other })
  assert.equal(created.statusCode, 200)
  const { key, layout, revision } = created.json()
  const file = join(selected, 'layout.json')
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).id, 'default')
  assert.ok(readdirSync(join(selected, 'icons')).length)
  const url = '/api/packs/' + key
  layout.name = 'Updated'
  assert.equal((await app.inject({ method: 'PUT', url, payload: { layout, revision } })).statusCode, 200)
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).name, 'Updated')
  const copy = await post('packs', { clone: key, name: 'Copy' })
  assert.equal(copy.statusCode, 200)
  assert.equal(JSON.parse(readFileSync(join(other, 'layout.json'), 'utf8')).name, 'Copy')
  assert.deepEqual(readdirSync(state), ['folders.json'])
  await app.close()
  const reopened = createStudio(state, options)
  t.after(() => reopened.close())
  assert.equal((await reopened.inject(url)).json().layout.name, 'Updated')
  assert.deepEqual(calls, ['create', 'duplicate'])
  assert.equal((await reopened.inject({ method: 'DELETE', url })).statusCode, 200)
  assert.equal((await reopened.inject(url)).statusCode, 404)
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).name, 'Updated')
})

test('the file manager opens only a registered project folder', async (t) => {
  const { app, post, folder, choices, calls } = fixture(t)
  const selected = folder('My theme')
  const other = folder('Other')
  choices.push(selected)
  const { key } = (await post('packs')).json()
  const url = 'packs/' + key + '/open-folder'
  const path = realpathSync.native(selected)
  assert.equal((await app.inject('/api/packs')).json()[0].folder, path)
  assert.equal((await post(url, { path: other })).statusCode, 200)
  const status = '/api/packs/' + key + '/folder-status'
  assert.deepEqual((await app.inject(status)).json(), { missing: false })
  renameSync(selected, selected + '-moved')
  assert.deepEqual((await app.inject(status)).json(), { missing: true })
  for (const result of [await app.inject('/api/packs/' + key), await post(url)]) {
    assert.equal(result.statusCode, 404)
    assert.match(result.json().error, /folder was deleted or moved/i)
  }
  assert.deepEqual(calls, ['create', path])
  assert.deepEqual((await app.inject('/api/packs')).json(), [])
  mkdirSync(selected)
  assert.deepEqual((await app.inject(status)).json(), { missing: false })
  const missingLayout = await app.inject('/api/packs/' + key)
  assert.equal(missingLayout.statusCode, 404)
  assert.doesNotMatch(missingLayout.json().error, /deleted or moved/i)
})

test('desktop cancellation, invalid paths and occupied folders never write a theme', async (t) => {
  const { state, folder, app, post, choices } = fixture(t)
  const occupied = folder('Occupied')
  writeFileSync(join(occupied, '.keep'), 'keep')
  choices.push(undefined, undefined, occupied)
  assert.equal((await post('packs', { path: occupied })).statusCode, 204)
  assert.equal((await post('packs/open', { folder: occupied })).statusCode, 204)
  assert.match((await post('packs')).json().error, /empty folder/)
  assert.equal((await post('packs', { clone: occupied })).statusCode, 400)
  assert.deepEqual(readdirSync(occupied), ['.keep'])
  assert.deepEqual(readdirSync(state), [])
  assert.deepEqual((await app.inject('/api/packs')).json(), [])
  assert.match(
    (await post('packs/usb', { keys: [], installer: true })).json().error,
    /Choose a Gen5W Launcher USB ZIP/,
  )
})

test('open edits in place, ignores unrelated files and rejects a redirected theme directory', async (t) => {
  const { folder, app, post, choices } = fixture(t)
  const existing = folder('Existing')
  const json = JSON.stringify(blank('Local'))
  writeFileSync(join(existing, 'layout.json'), json)
  writeFileSync(join(existing, 'notes.txt'), 'private')
  choices.push(existing, existing)
  const key = (await post('packs/open')).json().key
  assert.ok(key)
  assert.equal((await post('packs/open')).json().key, key)
  assert.equal(readFileSync(join(existing, 'layout.json'), 'utf8'), json)
  assert.equal((await post('packs/' + key + '/clean')).statusCode, 200)
  assert.equal(readFileSync(join(existing, 'notes.txt'), 'utf8'), 'private')
  renameSync(existing, existing + '-moved')
  symlinkSync(existing + '-moved', existing, 'junction')
  assert.equal((await app.inject('/api/packs/' + key + '/folder-status')).statusCode, 404)
  assert.equal((await app.inject('/api/packs/' + key)).statusCode, 404)
  assert.deepEqual((await app.inject('/api/packs')).json(), [])
  choices.push(existing)
  assert.equal((await post('packs/open')).statusCode, 404)
})

test('store downloads create unique theme folders and preserve existing files', async (t) => {
  const { folder, post, choices, calls } = fixture(t)
  const parent = folder('Themes')
  writeFileSync(join(parent, 'notes.txt'), 'keep')
  choices.push(parent, parent)
  const bytes = zipSync({ 'layout.json': Buffer.from(JSON.stringify(blank('Night Drive'))) })
  t.mock.method(globalThis, 'fetch', async () => new Response(Uint8Array.from(bytes)))
  const download = () => post('store/download', { downloadUrl: '/downloads/sample.zip' })
  assert.equal((await download()).statusCode, 200)
  const first = join(parent, 'Night Drive', 'layout.json')
  assert.equal(JSON.parse(readFileSync(first, 'utf8')).name, 'Night Drive')
  writeFileSync(first, JSON.stringify(blank('My edits')))
  assert.equal((await download()).statusCode, 200)
  assert.equal(JSON.parse(readFileSync(first, 'utf8')).name, 'My edits')
  assert.equal(
    JSON.parse(readFileSync(join(parent, 'Night Drive 2', 'layout.json'), 'utf8')).name,
    'Night Drive',
  )
  assert.equal(readFileSync(join(parent, 'notes.txt'), 'utf8'), 'keep')
  assert.deepEqual(readdirSync(parent).sort(), ['Night Drive', 'Night Drive 2', 'notes.txt'])
  assert.deepEqual(calls, ['download', 'download'])
})

test('ZIP imports use the chosen folder and grouped imports use unique safe folders', async (t) => {
  const { folder, post, choices, calls } = fixture(t)
  const imported = folder('Import')
  const group = folder('Group')
  choices.push(imported, group)
  const layout = Buffer.from(JSON.stringify(blank('../CON')))
  const zip = Buffer.from(zipSync({ 'layout.json': layout })).toString('base64')
  assert.equal((await post('packs/import', { zip })).statusCode, 200)
  assert.ok(readdirSync(imported).includes('layout.json'))
  const files = { 'a/layout.json': layout.toString('base64'), 'b/layout.json': layout.toString('base64') }
  assert.equal((await post('packs/import', { files })).statusCode, 200)
  assert.deepEqual(readdirSync(group).sort(), ['_CON', '_CON 2'])
  assert.deepEqual(calls, ['import', 'import'])
})

test('a registry write failure rolls back only the new files and leaves the chosen folder', async (t) => {
  const { choices, state, folder, post } = fixture(t)
  mkdirSync(join(state, 'folders.json'))
  const dir = folder('rollback')
  choices.push(dir)
  assert.equal((await post('packs', { name: 'Rollback' })).statusCode, 400)
  assert.deepEqual(readdirSync(dir), [])
  assert.deepEqual(readdirSync(state), ['folders.json'])
})

test('opening a minimal theme supplies bundled icons without writing them into the folder', async (t) => {
  const { folder, app, post, choices, options } = fixture(t)
  const path = folder('Minimal')
  const theme = blank()
  writeFileSync(join(path, 'layout.json'), JSON.stringify(theme))
  choices.push(path)
  const { key, assets } = (await post('packs/open')).json()
  assert.ok(assets.includes('icons/apps.svg'))
  const icon = readFileSync(join(options.starter, 'icons/apps.svg'))
  assert.deepEqual((await app.inject('/api/packs/' + key + '/asset?path=icons/apps.svg')).rawPayload, icon)
  theme.root.children = [{ id: 'tile', type: 'tile', icon: 'icons/apps.svg' }]
  const update = await app.inject({ method: 'PUT', url: '/api/packs/' + key, payload: { layout: theme } })
  assert.equal(update.statusCode, 200)
  const response = await post('packs/usb', { keys: [key], preview: true })
  assert.deepEqual(Buffer.from(unzipSync(response.rawPayload)['Gen5WLauncher/pack/icons/apps.svg']), icon)
  assert.deepEqual(readdirSync(path), ['layout.json'])
})

test('workspace export and cleanup leave nested theme folders alone', async (t) => {
  const { folder, app, post, choices } = fixture(t)
  const parent = folder('Parent')
  choices.push(parent)
  const { key } = (await post('packs')).json()
  const child = join(parent, 'img', 'backup')
  mkdirSync(child, { recursive: true })
  choices.push(child)
  assert.equal((await post('packs', { starter: true })).statusCode, 200)
  const car = join(child, 'icons/car.svg')
  const original = readFileSync(car)
  const workspace = await app.inject('/api/packs/' + key + '/folder')
  assert.ok(!Object.keys(unzipSync(workspace.rawPayload)).some((path) => path.startsWith('img/backup/')))
  assert.equal((await post('packs/' + key + '/clean')).statusCode, 200)
  assert.deepEqual(readFileSync(car), original)
})
