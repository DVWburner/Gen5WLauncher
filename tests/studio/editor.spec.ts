import { test, expect, type Page } from '@playwright/test'
import { unzipSync } from 'fflate'
import { readFileSync } from 'node:fs'
import sharp from 'sharp'
import pkg from '../../package.json' with { type: 'json' }

test('the version badge and AI context identify the Studio release', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('button', { name: 'v' + pkg.version, exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'AI context' }).click()
  expect(await page.getByLabel('Document').inputValue()).toContain('Studio v' + pkg.version + ')')
})

test('edit a layer, undo and redo, save, reload and export a theme for the launcher', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (err) => errors.push(err.message))
  await page.goto('/')
  const button = (name: string) => page.getByRole('button', { name, exact: true })
  await expect(page.locator('canvas')).toBeVisible()
  await button('New').click()
  await page.getByLabel('Theme name').fill('Ocean Glass')
  await button('Create theme').click()
  await expect(page.locator('canvas')).toHaveAttribute('aria-label', /Ocean Glass/)
  await button('Add').click()
  await button('text').click()
  await page.getByLabel('Title', { exact: true }).fill('Weather')
  await page.getByTitle('Undo', { exact: true }).click()
  await expect(page.getByLabel('Title', { exact: true })).toHaveValue('Text')
  await page.getByTitle('Redo', { exact: true }).click()
  await page.getByTitle('Save locally').click()
  await expect(page.getByRole('status')).toHaveText('Saved locally')
  await page.reload()
  await expect(
    page
      .getByTitle('canvas_root')
      .or(page.getByText('Weather', { exact: true }))
      .first(),
  ).toBeVisible()
  await button('Export').click()
  const get = async (name: string) => {
    const pending = page.waitForEvent('download')
    await button(name).click()
    return unzipSync(readFileSync(await (await pending).path()))
  }
  const files = await get('ThemePack ZIP')
  const layout = JSON.parse(new TextDecoder().decode(files['layout.json']))
  const manifest = JSON.parse(new TextDecoder().decode(files['manifest.json']))
  expect(manifest.theme.studioVersion).toBe(pkg.version)
  expect(manifest.theme.version).toBe(layout.version)
  expect(layout.name).toBe('Ocean Glass')
  expect(layout.root.children.at(-1).title).toBe('Weather')
  expect(await sharp(files['thumbnail.png']).metadata()).toMatchObject({ width: 960, height: 360 })
  await button('Export').click()
  const usb = await get('Download USB ZIP')
  expect(usb['Gen5WLauncher/packs/' + layout.id + '/layout.json']).toBeTruthy()
  expect(errors).toEqual([])
})
test('import a folder and update simulated sensor values', async ({ page }) => {
  await page.goto('/')
  await expect(page.locator('canvas')).toBeVisible()
  await page.getByText('Open', { exact: true }).click()
  await page.locator('[webkitdirectory]').setInputFiles('android/app/assets/packs/default')
  await expect(page.getByRole('dialog')).toBeHidden()
  await page.getByTitle('Simulate vehicle data').click()
  await page.getByPlaceholder('hv.soc', { exact: true }).fill('45')
  await page.getByLabel('Close', { exact: true }).click()
  await page.getByTitle('Full preview').click()
  await expect(page.locator('aside')).toHaveCount(0)
})
test('open a downloaded ThemePack and export it with the canvas thumbnail', async ({ page }, info) => {
  const zip = process.env.THEME_FIXTURE
  test.skip(!zip, 'Set THEME_FIXTURE to test a local ThemePack ZIP.')
  const errors: string[] = []
  page.on('pageerror', (e) => errors.push(e.message))
  await page.goto('/')
  await expect(page.locator('canvas')).toBeVisible()
  await page.getByText('Open', { exact: true }).click()
  await page.locator('input[accept=".zip"]').setInputFiles(zip!)
  await expect(page.getByRole('dialog')).toBeHidden()
  const original = unzipSync(readFileSync(zip!))
  const parse = (b: Uint8Array) => JSON.parse(new TextDecoder().decode(b))
  const layout = parse(original['layout.json'])
  await expect(page.locator('canvas')).toHaveAttribute('aria-label', 'Theme preview, ' + layout.name)
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({ path: info.outputPath('editor.png') })
  await page.getByText('Export', { exact: true }).click()
  const pending = page.waitForEvent('download')
  await page.getByText('ThemePack ZIP', { exact: true }).click()
  const dl = await pending
  await dl.saveAs(info.outputPath('release.zip'))
  const output = unzipSync(readFileSync(await dl.path()))
  expect(parse(output['layout.json']).root.id).toBe(layout.root.id)
  expect(parse(output['manifest.json']).theme.name).toBe(layout.name)
  expect(errors).toEqual([])
})
test('rename a nested widget without changing its parent, then break it into editable children', async ({
  page,
}) => {
  await page.goto('/')
  const root = page.getByLabel('Id', { exact: true })
  await expect(root).toBeVisible()
  const original = await root.inputValue()
  await page.getByRole('button', { name: 'Add', exact: true }).click()
  await page.getByRole('button', { name: 'tile', exact: true }).click()
  await root.fill('music')
  await root.press('End')
  await root.pressSequentially('_button')
  await expect(root).toHaveValue('music_button')
  await page.getByText('Organize layer').click()
  await page.getByRole('button', { name: 'Break apart' }).click()
  await page.getByTitle('Edit layout.json').click()
  const { root: tree } = JSON.parse(await page.getByLabel('Document').inputValue())
  expect(tree.id).toBe(original)
  expect(tree.children.at(-1)).toMatchObject({ id: 'music_button', type: 'panel' })
})

test('idle edits persist to the local library', async ({ page }) => {
  await page.goto('/')
  await expect(page.locator('canvas')).toBeVisible()
  await page.getByRole('button', { name: 'Theme', exact: true }).click()
  const name = page.getByLabel('Name', { exact: true })
  const saved = page.waitForResponse((r) => r.request().method() === 'PUT' && r.url().includes('/api/packs/'))
  await name.fill('Night drive')
  expect((await saved).status()).toBe(200)
  await page.reload()
  await expect(page.locator('canvas')).toHaveAttribute('aria-label', 'Theme preview, Night drive')
})

async function openPreview(page: Page, layout: { name: string }, assets: Record<string, string | Buffer>) {
  const files = Object.fromEntries(
    Object.entries({ 'layout.json': JSON.stringify(layout), ...assets }).map(([name, data]) => [
      name,
      Buffer.from(data).toString('base64'),
    ]),
  )
  const result = await page.request.post('/api/packs/import', { data: { files } })
  expect(result.ok()).toBeTruthy()
  const { key } = await result.json()
  await page.addInitScript((id) => localStorage.setItem('recent', id), key)
  await page.goto('/')
  const canvas = page.locator('canvas[data-preview]')
  await expect(canvas).toHaveAttribute('aria-label', 'Theme preview, ' + layout.name)
  return canvas
}

async function openShortcutLayer(page: Page) {
  const layout = {
    name: 'Shortcut controls',
    root: {
      id: 'root',
      layout: 'freeform',
      children: [{ id: 'caption', kind: 'text', title: 'EV', bounds: [20, 5, 300, 80] }],
    },
  }
  await openPreview(page, layout, {})
  await page.getByTitle('caption', { exact: true }).click()
}

test('browse, filter and dismiss action presets without editing the layer', async ({ page }) => {
  await page.setViewportSize({ width: 960, height: 640 })
  await openShortcutLayer(page)
  await page.getByText('Action', { exact: true }).click()
  const browse = page.getByRole('button', { name: 'Browse presets' })
  const dialog = page.getByRole('dialog', { name: 'Action presets' })
  const search = dialog.getByLabel('Search presets')
  const mode = dialog.getByRole('button', { name: 'Hyundai N Mode', exact: true })
  await browse.click()
  await expect(search).toBeFocused()
  await expect(mode).toBeVisible()
  await expect(dialog.getByRole('button', { name: '(Custom / None)', exact: true })).toBeVisible()
  await expect(dialog.getByRole('button', { name: 'Utility Mode OFF', exact: true })).toBeVisible()
  await dialog.getByRole('button', { name: /Radio, audio & media/i }).click()
  await expect(mode).toBeHidden()
  await search.fill('no_such_command')
  await dialog.getByRole('button', { name: 'Reset filters' }).click()
  await search.fill('N_MODE')
  await expect(mode).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(dialog).toBeHidden()
  await expect(browse).toBeFocused()
  await browse.click()
  await page.mouse.click(4, 4)
  await expect(dialog).toBeHidden()
  await expect(page.getByTitle('Undo', { exact: true })).toBeDisabled()
})

test('an action preset applies its defaults to the selected layer in one undo step', async ({ page }) => {
  await openShortcutLayer(page)
  await page.getByText('Action', { exact: true }).click()
  await page.getByRole('button', { name: 'Browse presets' }).click()
  const dialog = page.getByRole('dialog', { name: 'Action presets' })
  await dialog.getByLabel('Search presets').fill('media_play_pause')
  await page.keyboard.press('ArrowDown')
  await expect(dialog.getByRole('button', { name: 'Now Playing: Play / Pause', exact: true })).toBeFocused()
  await page.keyboard.press('Enter')
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('button', { name: 'Browse presets' })).toBeFocused()
  await page.getByTitle('Edit layout.json').click()
  const { root } = JSON.parse(await page.getByLabel('Document').inputValue())
  expect(root.children[0]).toMatchObject({
    id: 'caption',
    action: { type: 'preset', cmd: 'media_play_pause' },
    title: 'Play / Pause',
    subtitle: '{value}',
    telemetryKey: 'media.playing',
    icon: 'icons/play.svg',
  })
  await page.keyboard.press('Escape')
  await page.keyboard.press('ControlOrMeta+z')
  await expect(page.getByLabel('Title', { exact: true })).toHaveValue('EV')
  await expect(page.getByTitle('Undo', { exact: true })).toBeDisabled()
})

test('Inspector fields use the same undo and redo history as the toolbar', async ({ page }) => {
  await openShortcutLayer(page)
  const undo = page.getByTitle('Undo', { exact: true })
  const redo = page.getByTitle('Redo', { exact: true })
  const title = page.getByLabel('Title', { exact: true })
  await title.fill('Battery')
  await title.press('ControlOrMeta+z')
  await expect(title).toHaveValue('EV')
  await expect(undo).toBeDisabled()
  await redo.click()
  await expect(title).toHaveValue('Battery')

  const x = page.getByLabel('Bounds X')
  await x.press('ArrowUp')
  await expect(x).toHaveValue('21')
  await x.press('ControlOrMeta+z')
  await expect(x).toHaveValue('20')
  await redo.click()
  await expect(x).toHaveValue('21')

  await page.getByText('Appearance', { exact: true }).click()
  const picker = page.getByLabel('Pick Fill Color', { exact: true })
  const fill = page.getByLabel('Fill Color', { exact: true })
  await picker.fill('#44cc22')
  await picker.press('ControlOrMeta+z')
  await expect(fill).toHaveValue('')
  await picker.press('ControlOrMeta+y')
  await expect(fill).toHaveValue('#FF44cc22')
  await undo.click()
  await expect(fill).toHaveValue('')
})

test('keyboard save and layer commands match toolbar actions and respect focus', async ({ page }) => {
  await openShortcutLayer(page)
  const title = page.getByLabel('Title', { exact: true })
  await title.fill('Battery')
  await title.press('ControlOrMeta+s')
  await expect(page.getByRole('status')).toHaveText('Saved locally')
  const search = page.getByPlaceholder('Find a layer')
  await search.fill('Bat')
  await expect(page.getByTitle('caption', { exact: true })).toBeVisible()
  await search.press('ControlOrMeta+z')
  await expect(title).toHaveValue('Battery')
  await expect(search).toHaveValue('')
  const layer = page.getByTitle('caption', { exact: true })
  await layer.click()
  await page.keyboard.press('ControlOrMeta+d')
  const id = page.getByLabel('Id', { exact: true })
  const copyId = await id.inputValue()
  expect(copyId).not.toBe('caption')
  await expect(title).toHaveValue('Battery')
  await page.getByTitle('remove', { exact: true }).click()
  await page.keyboard.press('ControlOrMeta+z')
  await expect(id).toHaveValue(copyId)
  await page.keyboard.press('Delete')
  await expect(id).toHaveValue('root')
  await page.getByTitle('Undo', { exact: true }).click()
  await expect(id).toHaveValue(copyId)
})

test('preview modes block layer edits through both shortcuts and buttons', async ({ page }) => {
  await openShortcutLayer(page)
  const check = async () => {
    for (const key of ['ArrowRight', 'ControlOrMeta+d', 'Delete', 'Backspace']) await page.keyboard.press(key)
    await expect(page.getByTitle('Undo', { exact: true })).toBeDisabled()
  }
  await page.getByTitle('Full preview').click()
  await page.getByTitle('Exit preview').waitFor()
  await check()
  await page.getByTitle('Exit preview').click()
  await page.getByRole('button', { name: 'Simulate', exact: true }).click()
  await expect(page.getByTitle('remove', { exact: true })).toBeDisabled()
  await expect(page.getByTitle('duplicate', { exact: true })).toBeDisabled()
  await check()
  await page.getByRole('button', { name: 'Edit', exact: true }).click()
  await page.keyboard.press('Shift+ArrowRight')
  await expect(page.getByLabel('Bounds X')).toHaveValue('30')
})

test('undo and redo while an Inspector dropdown has focus', async ({ page }) => {
  const layout = { name: 'Dropdown history', root: { id: 'root', layout: 'freeform', children: [] } }
  await openPreview(page, layout, {})
  const dropdown = page.getByRole('combobox', { name: 'Layout', exact: true })
  await dropdown.focus()
  await dropdown.selectOption('grid')
  await expect(dropdown).toBeFocused()
  await page.keyboard.press('ControlOrMeta+z')
  await expect(dropdown).toHaveValue('freeform')
  await page.keyboard.press('ControlOrMeta+Shift+z')
  await expect(dropdown).toHaveValue('grid')
})

test('edit bounds and reset layer alignment without changing text styling', async ({ page }) => {
  await page.setViewportSize({ width: 1024, height: 768 })
  const layout = {
    name: 'Layout controls',
    root: {
      id: 'root',
      layout: 'freeform',
      children: [
        {
          id: 'title',
          kind: 'text',
          bounds: [100, 50, 1280, 80],
          style: { verticalAlign: 'top', paddingPx: [1, 2, 3, 4] },
        },
      ],
    },
  }
  await openPreview(page, layout, {})
  await page.getByTitle('title', { exact: true }).click()
  const button = (name: string) => page.getByRole('button', { name, exact: true })
  const bottom = button('Align bottom')
  await page.getByLabel('Bounds X', { exact: true }).fill('240')
  await button('Align right').click()
  await bottom.press('Space')
  await expect(bottom).toHaveAttribute('aria-pressed', 'true')
  await page.getByTitle('Undo', { exact: true }).click()
  await expect(bottom).toHaveAttribute('aria-pressed', 'false')
  await page.getByTitle('Redo', { exact: true }).click()
  await expect(bottom).toHaveAttribute('aria-pressed', 'true')
  await bottom.click()
  await page.getByText('Spacing', { exact: true }).click()
  await page.getByLabel('Padding (px) Left', { exact: true }).filter({ visible: true }).fill('16')
  await page.getByTitle('Edit layout.json').click()
  const { root } = JSON.parse(await page.getByLabel('Document').inputValue())
  expect(root.children[0]).toMatchObject({
    bounds: [240, 50, 1280, 80],
    horizontalAlign: 'right',
    paddingPx: [16, 0, 0, 0],
    style: { verticalAlign: 'top', paddingPx: [1, 2, 3, 4] },
  })
  expect(root.children[0]).not.toHaveProperty('verticalAlign')
})

function swatch(background: string) {
  return sharp({ create: { width: 16, height: 16, channels: 3, background } })
    .png()
    .toBuffer()
}

test('zero icon tint preserves source colors while opaque black still tints', async ({ page }) => {
  const layout = {
    name: 'Icon colors',
    tokens: { showSystemBar: false },
    background: { type: 'solid', primaryColor: '#FFFFFFFF' },
    root: {
      id: 'root',
      layout: 'freeform',
      style: { transparent: true },
      children: ['#00000000', '#FF000000'].map((iconTint, i) => ({
        id: 'icon_' + i,
        kind: 'icon',
        icon: 'icons/green.png',
        bounds: [i * 100, 0, 100, 100],
        style: { transparent: true, iconTint },
      })),
    },
  }
  const canvas = await openPreview(page, layout, { 'icons/green.png': await swatch('#00ff00') })
  await expect(canvas).toHaveAttribute('data-loading', 'false')
  const colors = await canvas.evaluate((c: HTMLCanvasElement) =>
    [50, 150].map((x) => Array.from(c.getContext('2d')!.getImageData(x, 50, 1, 1).data)),
  )
  expect(colors).toEqual([
    [0, 255, 0, 255],
    [0, 0, 0, 255],
  ])
})

test('animated backgrounds play numbered frames without a manifest', async ({ page }) => {
  await page.clock.install({ time: 0 })
  await page.clock.pauseAt(60000)
  const layout = {
    name: 'Numbered frames',
    background: { type: 'animated_frames', framesDir: 'anim/sky', fps: 1, dimColor: '#00000000' },
    root: { id: 'root', layout: 'freeform', style: { transparent: true }, children: [] },
  }
  const canvas = await openPreview(page, layout, {
    'anim/sky/F_0002.png': await swatch('#00ff00'),
    'anim/sky/f_0001.png': await swatch('#ff0000'),
  })
  const pixel = () =>
    canvas.evaluate((c: HTMLCanvasElement) =>
      Array.from(c.getContext('2d')!.getImageData(960, 360, 1, 1).data),
    )
  await expect
    .poll(async () => {
      await page.clock.runFor(64)
      return canvas.getAttribute('data-loading')
    })
    .toBe('false')
  expect(await pixel()).toEqual([255, 0, 0, 255])
  await page.clock.fastForward(1000)
  expect(await pixel()).toEqual([0, 255, 0, 255])
})

test('tinted SVG icons retain their viewBox aspect ratios in the canvas', async ({ page }) => {
  const layout = {
    id: 'icon-sizing',
    name: 'Icon sizing',
    tokens: { showSystemBar: false },
    background: { type: 'solid', primaryColor: '#FF000000' },
    root: {
      id: 'root',
      layout: 'freeform',
      style: { transparent: true },
      children: ['square', 'wide'].map((id, i) => ({
        id,
        kind: 'icon',
        icon: 'icons/' + id + '.svg',
        bounds: [i * 100, 0, 100, 100],
        style: { transparent: true, iconTint: '#FFFFFFFF' },
      })),
    },
  }
  const canvas = await openPreview(page, layout, {
    'icons/square.svg': '<svg viewBox="0 0 48 48"><rect width="48" height="48"/></svg>',
    'icons/wide.svg':
      '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 24"><rect width="48" height="24"/></svg>',
  })
  await expect(canvas).toHaveAttribute('data-loading', 'false')
  const sizes = await canvas.evaluate((c: HTMLCanvasElement) =>
    [0, 100].map((x) => {
      const pixels = c.getContext('2d')!.getImageData(x, 0, 100, 100).data
      let w = 0,
        h = 0
      for (let i = 0; i < 100; i++) {
        if (pixels[(50 * 100 + i) * 4] > 128) w++
        if (pixels[(i * 100 + 50) * 4] > 128) h++
      }
      return [w, h]
    }),
  )
  expect(sizes).toEqual([
    [100, 100],
    [100, 50],
  ])
})

test('USB export keeps theme selections separate from the single preview folder', async ({
  page,
  request,
}) => {
  const first = await request.post('/api/packs', { data: { name: 'Harbor' } })
  await request.post('/api/packs', { data: { name: 'Aurora' } })
  await page.addInitScript((key) => localStorage.setItem('recent', key), (await first.json()).key)
  await page.goto('/')
  const open = page.getByRole('button', { name: 'Export', exact: true })
  const dialog = page.getByRole('dialog')
  const folders = dialog.getByRole('radio', { name: /Theme folders/ })
  const preview = dialog.getByRole('radio', { name: /Preview folder/ })
  const download = dialog.getByRole('button', { name: 'Download USB ZIP' })
  const exportFiles = async () => {
    const pending = page.waitForEvent('download')
    await download.click()
    const files = unzipSync(readFileSync(await (await pending).path()))
    await expect(dialog).toBeHidden()
    return files
  }

  await open.click()
  await expect(folders).toBeChecked()
  await dialog.getByLabel('Harbor').uncheck()
  await expect(download).toBeDisabled()
  await dialog.getByLabel('Include NEMESIS launcher installer').check()
  await expect(download).toBeDisabled()
  await dialog.getByLabel('Gen5W Launcher USB ZIP').setInputFiles({
    name: 'installer.zip',
    mimeType: 'application/zip',
    buffer: Buffer.alloc(0),
  })
  await expect(download).toBeEnabled()
  await dialog.getByLabel('Include NEMESIS launcher installer').uncheck()
  await dialog.getByLabel('Harbor').check()
  await dialog.getByLabel('Aurora').check()
  await preview.check()
  await expect(dialog.getByRole('radio', { name: 'Harbor' })).toBeChecked()
  await dialog.getByRole('radio', { name: 'Aurora' }).check()
  await expect(dialog.getByRole('radio', { name: 'Harbor' })).not.toBeChecked()
  await folders.check()
  await expect(dialog.getByText('Themes · 2 selected')).toBeVisible()
  const multi = await exportFiles()
  expect(multi['Gen5WLauncher/packs/harbor/layout.json']).toBeTruthy()
  expect(multi['Gen5WLauncher/packs/aurora/layout.json']).toBeTruthy()

  await open.click()
  await preview.check()
  await dialog.getByRole('radio', { name: 'Aurora' }).check()
  const single = await exportFiles()
  expect(Object.keys(single).filter((name) => name.endsWith('layout.json'))).toEqual([
    'Gen5WLauncher/pack/layout.json',
  ])
  expect(JSON.parse(new TextDecoder().decode(single['Gen5WLauncher/pack/layout.json'])).name).toBe('Aurora')
})

test('pager tabs and canvas stay together after moving and removing pages', async ({ page }) => {
  const layout = {
    name: 'Page edits',
    root: {
      id: 'pager',
      layout: 'pager',
      children: ['Home', 'Power', 'Apps'].map((id, i) => ({
        id,
        layout: 'freeform',
        style: { bgColor: ['#FFFF0000', '#FF00FF00', '#FF0000FF'][i] },
      })),
    },
  }
  const canvas = await openPreview(page, layout, {})
  const tabs = page.locator('.tabs')
  const check = async (name: string, rgb: number[]) => {
    await expect(tabs.locator('.active')).toHaveText(name)
    await expect
      .poll(() =>
        canvas.evaluate((c: HTMLCanvasElement) =>
          Array.from(c.getContext('2d')!.getImageData(960, 360, 1, 1).data),
        ),
      )
      .toEqual([...rgb, 255])
  }
  await tabs.getByText('Power').click()
  await check('Power', [0, 255, 0])
  await page.getByTitle('up', { exact: true }).click()
  await check('Power', [0, 255, 0])
  await page.getByTitle('Undo', { exact: true }).click()
  await check('Power', [0, 255, 0])
  await tabs.getByText('Apps').click()
  await page.getByTitle('remove', { exact: true }).click()
  await check('Power', [0, 255, 0])
  await page.getByTitle('Undo', { exact: true }).click()
  await check('Apps', [0, 0, 255])
  await page.getByTitle('Redo', { exact: true }).click()
  await check('Power', [0, 255, 0])
})

test('Assets shows SVG icons and the first frame of each animation', async ({ page }) => {
  const layout = { name: 'Asset previews', root: { id: 'root', layout: 'freeform' } }
  const red = await swatch('#ff0000')
  const blue = await swatch('#0000ff')
  await openPreview(page, layout, {
    'icons/red.svg': '<svg viewBox="0 0 24 24"><rect width="24" height="24" fill="red"/></svg>',
    'anim/wave/frames.json': JSON.stringify({ frames: ['2.png', '1.png'] }),
    'anim/wave/1.png': blue,
    'anim/wave/2.png': red,
    'anim/sky/F_0002.png': blue,
    'anim/sky/f_0001.png': red,
  })
  await page.getByRole('button', { name: 'Assets', exact: true }).click()
  for (const path of ['icons/red.svg', 'anim/wave', 'anim/sky']) {
    const image = page.locator('article').filter({ hasText: path }).locator('img')
    await image.scrollIntoViewIfNeeded()
    await expect(image).toBeVisible()
    await expect
      .poll(
        () =>
          image.evaluate((img: HTMLImageElement) => {
            if (!img.naturalWidth) return
            const ctx = document.createElement('canvas').getContext('2d')!
            ctx.drawImage(img, 0, 0)
            return Array.from(ctx.getImageData(0, 0, 1, 1).data)
          }),
        { message: path },
      )
      .toEqual([255, 0, 0, 255])
  }
})

test('animation folders appear once in Assets and Inspector with or without frames.json', async ({
  page,
}) => {
  const layout = { name: 'Animation library', root: { id: 'root', layout: 'freeform' } }
  const frame = await swatch('#ff0000')
  await openPreview(page, layout, {
    'anim/f.png': frame,
    'anim/frames.json': JSON.stringify({ frames: ['f.png'] }),
    'anim/sky/f_0001.png': frame,
    'anim/sky/f_0002.PNG': frame,
    'anim/wave/f.png': frame,
    'anim/wave/frames.json': JSON.stringify({ frames: ['f.png'], fps: 8 }),
  })
  await page.getByRole('button', { name: 'Assets', exact: true }).click()
  const sky = page.locator('article').filter({ hasText: 'anim/sky' })
  await expect(sky).toHaveCount(1)
  await expect(page.getByText('anim', { exact: true })).toHaveCount(1)
  await expect(page.locator('article').filter({ hasText: 'anim/wave' })).toHaveCount(1)
  await sky.getByRole('button', { name: 'wallpaper' }).click()
  await page.getByRole('button', { name: 'Theme', exact: true }).click()
  const field = page.getByLabel('Frames Dir', { exact: true })
  await expect(field).toHaveValue('anim/sky')
  expect(
    await field.evaluate((input: HTMLInputElement) =>
      Array.from(input.list!.options, (option) => option.value).sort(),
    ),
  ).toEqual(['anim', 'anim/sky', 'anim/wave'])
})

test('switching preview modes keeps loaded icons and restarts frame playback', async ({ page }) => {
  await page.clock.install({ time: 0 })
  await page.clock.pauseAt(60000)
  const layout = {
    name: 'Preview modes',
    tokens: { showSystemBar: false },
    background: { type: 'animated_frames', framesDir: 'anim/sky', fps: 1, dimColor: '#00000000' },
    root: {
      id: 'root',
      layout: 'freeform',
      style: { transparent: true },
      children: [
        {
          id: 'icon',
          kind: 'icon',
          icon: 'icons/mode.svg',
          bounds: [0, 0, 100, 100],
          style: { transparent: true },
        },
      ],
    },
  }
  const requests: string[] = []
  page.on('request', (request) => {
    if (new URL(request.url()).searchParams.get('path') === 'icons/mode.svg') requests.push(request.url())
  })
  const canvas = await openPreview(page, layout, {
    'anim/sky/1.png': await swatch('#ff0000'),
    'anim/sky/2.png': await swatch('#00ff00'),
    'icons/mode.svg': '<svg viewBox="0 0 10 10"><rect width="10" height="10" fill="blue"/></svg>',
  })
  const checkFrame = async (color: number[]) => {
    await expect
      .poll(async () => {
        await page.clock.runFor(48)
        return canvas.evaluate((c: HTMLCanvasElement) =>
          [50, 960].map((x) => Array.from(c.getContext('2d')!.getImageData(x, 50, 1, 1).data)),
        )
      })
      .toEqual([
        [0, 0, 255, 255],
        [...color, 255],
      ])
  }
  await checkFrame([255, 0, 0])
  await page.clock.fastForward(1000)
  await checkFrame([0, 255, 0])
  await page.getByRole('button', { name: 'Simulate', exact: true }).click()
  await checkFrame([255, 0, 0])
  await page.getByRole('button', { name: 'Edit', exact: true }).click()
  await checkFrame([255, 0, 0])
  expect(requests).toHaveLength(1)
})
