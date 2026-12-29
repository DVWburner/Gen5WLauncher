// Run after the desktop build with node --import tsx tests/desktop/smoke.ts [ThemePack.zip ...]
// Set STUDIO_EXECUTABLE to test an unpacked build and STUDIO_EVIDENCE to keep screenshots and exports.
import assert from 'node:assert/strict'
import { studioCli } from './cli.ts'
import {
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  realpathSync,
  renameSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { tmpdir } from 'node:os'
import { basename, join, relative, resolve } from 'node:path'
import { expect as check } from '@playwright/test'
import { _electron, type ElectronApplication } from 'playwright'
import sharp from 'sharp'
import pkg from '../../package.json' with { type: 'json' }
import { archive, digest, junk, parseJson, unzip, type Files } from '../../studio/backend/packs-archive.ts'
import { blank, layoutFrom, referenced, slug } from '../../studio/backend/packs-layout.ts'

const expect = check.configure({ timeout: 20000 })
const temp = mkdtempSync(join(tmpdir(), 'studio-desktop-'))
const evidence = process.env.STUDIO_EVIDENCE
const executablePath = process.env.STUDIO_EXECUTABLE

function folder(name: string) {
  const dir = join(temp, name)
  mkdirSync(dir)
  return dir
}
const starter = resolve('android/app/assets/packs/default')
function bundledZip() {
  const files: Files = new Map()
  for (const entry of readdirSync(starter, { recursive: true, withFileTypes: true })) {
    const file = join(entry.parentPath, entry.name)
    const path = relative(starter, file).replaceAll('\\', '/')
    if (entry.isFile() && !junk(path)) files.set(path, readFileSync(file))
  }
  const zip = join(temp, 'default.zip')
  writeFileSync(zip, archive(files))
  return zip
}
async function verifyExport(path: string, original: Files) {
  const { layout, files } = referenced(layoutFrom(parseJson(original.get('layout.json')!)), original)
  const output = await unzip(readFileSync(path))
  const actual = JSON.parse(output.get('layout.json')!.toString())
  assert.ok(Number.isFinite(Date.parse(actual.updatedAt)))
  assert.deepEqual(actual, {
    ...layout,
    id: slug(layout.id),
    createdAt: layout.createdAt || actual.updatedAt,
    updatedAt: actual.updatedAt,
    minAppVersion: layout.minAppVersion || '0.4.0',
    compatibleVersions: layout.compatibleVersions?.length
      ? layout.compatibleVersions
      : [actual.minAppVersion + '+'],
  })
  assert.deepEqual(
    [...output.keys()].sort(),
    ['layout.json', 'manifest.json', 'thumbnail.png', ...files.keys()].sort(),
  )
  for (const [name, bytes] of files) assert.equal(digest(output.get(name)!), digest(bytes), name)
  const manifest = JSON.parse(output.get('manifest.json')!.toString())
  assert.equal(manifest.theme.studioVersion, pkg.version)
  assert.equal(manifest.theme.name, layout.name)
  output.delete('manifest.json')
  assert.deepEqual(
    manifest.files,
    [...output].map(([path, data]) => ({ path, size: data.length, sha256: digest(data) })),
  )
  const image = sharp(output.get('thumbnail.png')!)
  const { width, height, format } = await image.metadata()
  assert.deepEqual([width, height, format], [960, 360, 'png'])
  assert.ok(
    (await image.stats()).channels.some((c) => c.max > c.min),
    'Blank preview',
  )
  console.log(layout.name, 'passed,', files.size, 'referenced assets matched')
}

async function smoke(app: ElectronApplication) {
  const page = await app.firstWindow({ timeout: 30000 })
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  const button = (name: string) => page.getByRole('button', { name, exact: true })
  const dialog = page.getByRole('dialog')
  const canvas = page.locator('canvas[data-preview]')
  async function preview(name: string) {
    await expect(dialog).toBeHidden()
    await expect(page.locator('progress')).toHaveCount(0)
    await expect(canvas).toBeVisible()
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, ' + name)
    await expect(canvas).toHaveAttribute('data-loading', 'false')
    await expect(page.getByRole('alert')).toBeHidden()
  }
  const choose = (path: string | null) =>
    app.evaluateHandle(({ dialog }, path) => {
      const state = { calls: 0 }
      dialog.showOpenDialog = async () => {
        state.calls++
        return { canceled: path === null, filePaths: path ? [path] : [] }
      }
      return state
    }, path)
  const screenshot = async (name: string) => {
    if (evidence) await page.screenshot({ path: join(evidence, name + '.png') })
  }
  const backdrop = () =>
    dialog.evaluate((el) => {
      const style = getComputedStyle(el, '::backdrop')
      return { color: style.backgroundColor, filter: style.backdropFilter }
    })
  const original = folder('First theme')
  const copy = folder('Copy')
  const occupied = folder('Occupied')
  const layout = (dir: string) => JSON.parse(readFileSync(join(dir, 'layout.json'), 'utf8'))
  writeFileSync(join(occupied, 'keep.txt'), 'existing data')

  await expect(page.getByRole('heading', { name: 'Open project' })).toBeVisible()
  await expect(button('Open folder')).toBeVisible()
  await expect(page).toHaveURL(/^studio:\/\/app\//)
  assert.ok(await page.evaluate(() => window.isSecureContext))
  await screenshot('welcome')
  const useDefault = button('Start with template')
  for (const action of [button('Open folder'), useDefault]) {
    const cancellation = await choose(null)
    await action.click()
    await expect.poll(async () => (await cancellation.jsonValue()).calls).toBe(1)
    await expect(page.locator('progress')).toHaveCount(0)
    await expect(page.getByRole('alert')).toBeHidden()
    await expect(canvas).toHaveCount(0)
  }
  await choose(occupied)
  await useDefault.click()
  await expect(page.getByRole('alert')).toContainText(/empty/i)
  assert.deepEqual(readdirSync(occupied), ['keep.txt'])
  assert.equal(readFileSync(join(occupied, 'keep.txt'), 'utf8'), 'existing data')

  const ev = folder('Default EV')
  await choose(ev)
  await useDefault.click()
  await preview('Obsidian Circuit EV')
  assert.deepEqual(layout(ev), layoutFrom(layout(starter)))
  for (const path of ['icons/car.svg', 'anim/wave/frames.json', 'anim/wave/f_0001.jpg']) {
    assert.deepEqual(readFileSync(join(ev, path)), readFileSync(join(starter, path)))
  }
  await screenshot('default-ev')
  console.log('Passed default EV theme creation, preview and copied assets')

  const settings = await button('Settings').boundingBox()
  const exportButton = await button('Export').boundingBox()
  assert.ok(settings && exportButton)
  assert.ok(settings.x >= exportButton.x + exportButton.width, 'Expected Settings to the right of Export')
  await button('Settings').click()
  await dialog.getByRole('heading', { name: 'Settings' }).click()
  await expect(button('Start preview')).toBeEnabled()
  await dialog.getByText('Setup requirements').click()
  await expect(dialog.getByText(/Android SDK Platform-Tools/)).toBeVisible()
  await expect(dialog.getByText(executablePath ? /includes the preview APK/ : /Install JDK 17/)).toBeVisible()
  await expect(dialog).toBeVisible()
  await page.mouse.click(4, 4)
  await preview('Obsidian Circuit EV')

  await button('Theme').click()
  await page.getByLabel('Name', { exact: true }).fill('My EV')
  const undo = await page.getByTitle('Undo', { exact: true }).boundingBox()
  assert.ok(undo)
  await button('Open').click()
  await expect(dialog.getByRole('heading', { name: 'Open project' })).toBeVisible()
  await expect(dialog.getByRole('button', { name: 'Theme Store' })).toBeVisible()
  await expect(dialog.getByRole('heading', { name: 'Recent projects' })).toBeVisible()
  const localPreview = dialog.getByRole('listitem').locator('canvas')
  await expect(localPreview).toBeVisible()
  const pixels = await sharp(await localPreview.screenshot()).stats()
  assert.ok(
    pixels.channels.some((c) => c.max > c.min),
    'Expected a rendered EV preview without a thumbnail',
  )
  await expect.poll(() => layout(ev).name).toBe('My EV')
  const openBackdrop = await backdrop()
  assert.match(openBackdrop.filter, /blur\(/)
  await page.keyboard.press('ControlOrMeta+z')
  await expect(dialog).toBeVisible()
  await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, My EV')
  await screenshot('open')
  await page.mouse.click(undo.x + undo.width / 2, undo.y + undo.height / 2)
  await preview('My EV')
  await button('Open').click()
  await expect(dialog).toBeVisible()
  await page.keyboard.press('Escape')
  await preview('My EV')
  await expect(page.getByTitle('Undo', { exact: true })).toBeEnabled()
  await button('Open').click()
  await dialog.getByRole('button', { name: /My EV.*Current/ }).click()
  await preview('My EV')
  await expect(page.getByTitle('Undo', { exact: true })).toBeEnabled()
  await button('Open').click()
  await expect(dialog).toBeVisible()
  await dialog.getByRole('button', { name: 'Close' }).click()
  await preview('My EV')
  await page.getByLabel('Name', { exact: true }).fill('Saved EV')
  await button('Open').click()
  await choose(folder('Another EV'))
  await useDefault.click()
  await preview('Obsidian Circuit EV')
  assert.equal(layout(ev).name, 'Saved EV')
  await button('New').click()
  await expect(page.getByLabel('Theme name')).toBeVisible()
  assert.deepEqual(await backdrop(), openBackdrop)
  await screenshot('new')
  await button('Close').click()
  await preview('Obsidian Circuit EV')
  console.log('Passed Open, recent themes, cancel, template switch with pending edits and New')

  await button('Open').click()
  await button('New theme').click()
  await page.getByLabel('Theme name').fill('Morning')
  await choose(occupied)
  await button('Create theme').click()
  await expect(page.getByRole('alert')).toContainText(/empty/i)
  assert.deepEqual(readdirSync(occupied), ['keep.txt'])
  assert.equal(readFileSync(join(occupied, 'keep.txt'), 'utf8'), 'existing data')
  await choose(original)
  await button('Create theme').click()
  await preview('Morning')
  assert.equal(layout(original).name, 'Morning')
  await button('Theme').click()
  await page.getByLabel('Name', { exact: true }).fill('Midnight')
  await expect.poll(() => layout(original).name).toBe('Midnight')
  await page.getByTitle('Save as', { exact: true }).click()
  await page.getByLabel('Theme name').fill('Sunrise')
  await choose(copy)
  await button('Create theme').click()
  await preview('Sunrise')
  assert.equal(layout(copy).name, 'Sunrise')
  assert.deepEqual(layout(copy).root, layout(original).root)
  assert.deepEqual(readFileSync(join(copy, 'icons/car.svg')), readFileSync(join(original, 'icons/car.svg')))
  await button('Open').click()
  await choose(original)
  await button('Open folder').click()
  await preview('Midnight')
  console.log('Passed cancellation, occupied folder, creation, autosave, Save as and reopen')

  renameSync(copy, copy + '-moved')
  await button('Open').click()
  const moved = dialog.getByRole('listitem').filter({ hasText: 'Sunrise' })
  await expect(moved.getByText('Project folder was deleted or moved.')).toBeVisible()
  await moved.getByTitle('Sunrise', { exact: true }).click()
  await expect(dialog.getByRole('alert')).toContainText('Project folder was deleted or moved.')
  await page.keyboard.press('Escape')
  await preview('Midnight')
  renameSync(copy + '-moved', copy)

  for (const [i, zip] of [bundledZip(), ...process.argv.slice(2)].entries()) {
    const source = await unzip(readFileSync(zip))
    const name = layoutFrom(parseJson(source.get('layout.json')!)).name
    const id = i + '-' + basename(zip, '.zip')
    const destination = folder('import-' + i)
    await button('Open').click()
    await choose(destination)
    await page.locator('input[accept=".zip"]').setInputFiles(zip)
    await preview(name)
    assert.equal(layout(destination).name, name)
    await screenshot(id)
    const output = join(temp, id + '.zip')
    const download = await app.evaluateHandle(({ dialog, BrowserWindow }, filePath) => {
      dialog.showSaveDialogSync = () => filePath
      const status = { state: 'pending' }
      BrowserWindow.getAllWindows()[0].webContents.session.once('will-download', (_event, item) => {
        item.once('done', (_event, state) => {
          status.state = state
        })
      })
      return status
    }, output)
    await button('Export').click()
    await button('ThemePack ZIP').click()
    await expect(dialog).toBeHidden()
    await expect.poll(async () => (await download.jsonValue()).state).toBe('completed')
    if (evidence) copyFileSync(output, join(evidence, basename(output)))
    await verifyExport(output, source)
  }
  assert.deepEqual(errors, [])
}

const profile = folder('profile')
const launch = async () => {
  const app = await _electron.launch({
    executablePath,
    chromiumSandbox: !(process.platform === 'linux' && process.env.CI === 'true'),
    args: [...(executablePath ? [] : ['.']), '--user-data-dir=' + profile],
  })
  app.context().setDefaultTimeout(20000)
  return app
}

const cli = studioCli(profile)

async function toggleCli(app: ElectronApplication, enabled: boolean) {
  const page = await app.firstWindow()
  await page.getByRole('button', { name: 'Settings', exact: true }).click()
  const settings = page.getByRole('dialog', { name: 'Settings' })
  const toggle = settings.getByRole('switch', { name: 'CLI access' })
  await expect(toggle).toBeEnabled()
  await expect(toggle).toBeChecked({ checked: !enabled })
  await toggle.click()
  await expect(toggle).toBeChecked({ checked: enabled })
  if (evidence) await settings.screenshot({ path: join(evidence, enabled ? 'cli-on.png' : 'cli-off.png') })
  await settings.getByRole('button', { name: 'Close' }).click()
  await expect(settings).toBeHidden()
}

async function storeDownload(app: ElectronApplication) {
  const page = await app.firstWindow()
  await page.getByRole('button', { name: 'Theme Store', exact: true }).click()
  await page.getByRole('button', { name: 'Download and edit' }).click()
  await expect(page.locator('canvas[data-preview]')).toHaveAttribute(
    'aria-label',
    'Theme preview, Store sample',
  )
  assert.equal(
    JSON.parse(readFileSync(join(temp, 'Themes', 'Store sample', 'layout.json'), 'utf8')).name,
    'Store sample',
  )
}

let app: ElectronApplication | undefined
try {
  if (evidence) mkdirSync(evidence, { recursive: true })
  app = await launch()
  await app.firstWindow({ timeout: 30000 })
  assert.match(cli(['list'], '', 1).error, /Settings/)
  await toggleCli(app, true)
  assert.deepEqual(cli(['list']), [])
  console.log('Passed CLI access and empty library check')
  if (executablePath) {
    const resources = await app.evaluate(() => process.resourcesPath)
    assert.deepEqual(
      readFileSync(join(resources, 'Gen5WPreview.apk')),
      readFileSync('build/preview/Gen5WPreview.apk'),
      'Packaged Studio must include the shared preview APK',
    )
  }
  await smoke(app)
  if (!process.argv[2]) {
    const destination = folder('Themes')
    writeFileSync(join(destination, 'notes.txt'), 'keep')
    const theme = { name: 'Store sample', id: 'sample', downloadUrl: '/downloads/sample.zip' }
    const layout = blank(theme.name)
    layout.id = theme.id
    const pages = ['First', 'Second'].map((pageTitle) => ({
      id: pageTitle.toLowerCase(),
      type: 'panel',
      pageTitle,
      layout: 'freeform',
      children: [],
    }))
    layout.root.children = [
      { id: 'pager', type: 'panel', layout: 'pager', bounds: [0, 0, 400, 200], children: pages },
    ]
    layout.background = {
      ...layout.background,
      type: 'bitmap',
      bitmapAsset: 'img/background.png',
      dimColor: '#00000000',
    }
    const png = (background: string) =>
      sharp({ create: { width: 32, height: 12, channels: 3, background } })
        .png()
        .toBuffer()
    const zip = archive(
      new Map([
        ['layout.json', Buffer.from(JSON.stringify(layout))],
        ['img/background.png', await png('#123456')],
        ['thumbnail.png', await png('#ff0000')],
      ]),
    )
    await app.evaluate(
      ({ dialog }, { destination, theme, zip }) => {
        dialog.showOpenDialog = async () => ({ canceled: false, filePaths: [destination] })
        globalThis.fetch = async (input) =>
          String(input).endsWith(theme.downloadUrl)
            ? new Response(Uint8Array.from(Buffer.from(zip, 'base64')))
            : Response.json({ themes: [theme] })
      },
      { destination, theme, zip: zip.toString('base64') },
    )
    await storeDownload(app)
    await app.close()
    writeFileSync(join(destination, theme.name, 'img/background.png'), await png('#3468ac'))
    app = await launch()
    const page = await app.firstWindow()
    await expect(page.getByRole('heading', { name: 'Open project' })).toBeVisible()
    const recent = page.getByRole('listitem')
    await expect(recent.first()).toContainText('Store sample')
    const location = realpathSync.native(join(destination, theme.name))
    const folderLabel = recent.first().getByText(location, { exact: true })
    await expect(folderLabel).toBeVisible()
    await expect(recent.first().getByTitle(location, { exact: true })).toBeVisible()
    const opened = await app.evaluateHandle(({ shell }) => {
      const paths: string[] = []
      shell.openPath = async (path) => {
        paths.push(path)
        return ''
      }
      return paths
    })
    await recent.first().getByRole('button', { name: 'Open folder for Store sample' }).click()
    await expect.poll(() => opened.jsonValue()).toEqual([location])
    await expect(page.locator('progress')).toHaveCount(0)
    await expect(page.locator('canvas[data-preview]')).toHaveCount(0)
    const card = recent.first().locator('canvas')
    await expect(card).toBeVisible()
    const color = await card.evaluate((el: HTMLCanvasElement) =>
      Array.from(el.getContext('2d')!.getImageData(el.width / 2, el.height / 2, 1, 1).data),
    )
    assert.deepEqual(
      color,
      [0x34, 0x68, 0xac, 255],
      'Expected the edited local background, ignoring the bundled thumbnail',
    )
    if (evidence) await page.screenshot({ path: join(evidence, 'recent-projects.png') })
    const [store] = cli(['list']).filter((item: { name: string }) => item.name === 'Store sample')
    const {
      layout: { root },
    } = cli(['get', store.key])
    const { revision, layer } = cli(['get', store.key, '--layer', root.id])
    assert.equal(layer.id, root.id)
    await page.getByPlaceholder('Filter local themes').fill('store sample')
    await expect(recent).toHaveCount(1)
    await recent.getByRole('button', { name: /^Store sample/ }).click()
    const canvas = page.locator('canvas[data-preview]')
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, Store sample')
    await page.locator('.tabs').getByText('Second').click()
    const patch = { name: 'Store sample edited', background: { type: 'solid', primaryColor: '#FF12B681' } }
    const changed = cli(['patch', store.key, revision], JSON.stringify(patch))
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, Store sample edited')
    await expect
      .poll(() =>
        canvas.evaluate((el: HTMLCanvasElement) =>
          Array.from(el.getContext('2d')!.getImageData(el.width / 2, el.height / 2, 1, 1).data),
        ),
      )
      .toEqual([0x12, 0xb6, 0x81, 255])
    await expect(page.locator('.layer.chosen')).toHaveText('Second')
    await expect(page.getByTitle('Save locally')).toHaveText('Save')
    assert.equal(cli(['patch', store.key, revision], JSON.stringify({ name: 'Stale edit' }), 1).status, 409)
    cli(
      ['patch', store.key, changed.revision, '--layer', 'pager'],
      JSON.stringify({ children: [...pages].reverse() }),
    )
    const tabs = page.locator('.tabs button')
    await expect(tabs).toHaveText(['Second', 'First'])
    await expect(page.locator('.tabs .active')).toHaveText('Second')
    await expect(page.locator('.layer.chosen')).toHaveText('Second')
    await page.getByTitle('Undo').click()
    await expect(tabs).toHaveText(['First', 'Second'])
    await page.getByTitle('Undo').click()
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, Store sample')
    const project = join(location, 'layout.json')
    await expect.poll(() => JSON.parse(readFileSync(project, 'utf8')).name).toBe('Store sample')
    await page.getByTitle('Redo').click()
    await expect.poll(() => JSON.parse(readFileSync(project, 'utf8')).name).toBe('Store sample edited')
    await expect(page.getByRole('alert')).toHaveCount(0)
    const file = join(temp, 'live.png')
    writeFileSync(file, await png('#abcdef'))
    const asset = cli(['asset', store.key, file])
    await page.getByRole('button', { name: 'Assets', exact: true }).click()
    await expect(page.getByTitle(asset.path, { exact: true })).toBeVisible()
    await page.getByRole('button', { name: 'Close', exact: true }).click()
    const other = cli(['list']).find((entry: { key: string }) => entry.key !== store.key)
    const otherProject = cli(['get', other.key])
    cli(['patch', other.key, otherProject.revision], JSON.stringify({ name: 'Another theme' }))
    await page.getByTitle('Edit layout.json').click()
    const draft = page.getByLabel('Document', { exact: true })
    const local = JSON.parse(await draft.inputValue())
    assert.equal(local.name, 'Store sample edited')
    await draft.fill(JSON.stringify({ ...local, name: 'Local draft' }))
    const latest = cli(['get', store.key])
    cli(['patch', store.key, latest.revision], JSON.stringify({ name: 'CLI version' }))
    await page.getByRole('button', { name: 'Apply JSON' }).click()
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, Local draft')
    await expect(page.getByRole('alert')).toContainText('Autosave is paused')
    await expect(page.getByTitle('Save locally')).toBeDisabled()
    assert.equal(JSON.parse(readFileSync(project, 'utf8')).name, 'CLI version')
    await page.getByRole('button', { name: 'Load CLI changes', exact: true }).click()
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, CLI version')
    await page.getByTitle('Undo').click()
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, Local draft')
    await page.getByTitle('Redo').click()
    await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, CLI version')
    await expect(page.getByRole('alert')).toHaveCount(0)
    console.log('Passed live CLI canvas, selection, pages, undo, redo, asset upload and draft recovery')
    await page.locator('.tabs').getByText('Second').click()
    await page.getByText('Action', { exact: true }).click()
    await page.getByRole('button', { name: 'Browse presets' }).click()
    const presets = page.getByRole('dialog', { name: 'Action presets' })
    await expect(presets).toBeVisible()
    const current = cli(['get', store.key])
    cli(['patch', store.key, current.revision, '--layer', 'pager'], JSON.stringify({ children: [pages[0]] }))
    await expect(presets).toBeHidden()
    console.log('Passed dismissal when the CLI removes the preset target')
    await toggleCli(app, false)
    assert.match(cli(['list'], '', 1).error, /Settings/)
    await page.getByRole('button', { name: 'Open', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Open project' })).toBeVisible()
    await app.close()
    app = await launch()
    await expect((await app.firstWindow()).getByRole('heading', { name: 'Open project' })).toBeVisible()
    assert.match(cli(['list'], '', 1).error, /Settings/)
    console.log(
      'Passed Settings, CLI access across restarts, edits, store download and reopening a recent project',
    )
  }
} finally {
  await app?.close()
  rmSync(temp, { force: true, recursive: true, maxRetries: 10 })
}
